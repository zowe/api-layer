/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.discovery.registry;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.zowe.apiml.exception.MetadataValidationException;
import org.zowe.apiml.registry.RegistrationKind;
import org.zowe.apiml.registry.RegistrationRejectedException;
import org.zowe.apiml.registry.ServiceRegistry;
import org.zowe.apiml.registry.codec.RegistryCodec;
import org.zowe.apiml.registry.codec.WireFormat;
import org.zowe.apiml.registry.model.Application;
import org.zowe.apiml.registry.model.Applications;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.ServiceInstance;
import org.zowe.apiml.registry.replication.ReplicationAction;
import org.zowe.apiml.registry.replication.ReplicationBatch;
import org.zowe.apiml.registry.replication.ReplicationItem;
import org.zowe.apiml.registry.replication.ReplicationResponse;
import org.zowe.apiml.registry.spi.RegistryCaller;

import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The {@code /eureka} surface, expressed without any web framework.
 * <p>
 * The standalone Discovery Service is a servlet application and the modulith is reactive, so the surface has to be
 * served twice. Having the logic here and only thin adapters on top is a direct response to how the Eureka
 * version went wrong: {@code EurekaRestController} existed solely to marshal a {@code ServerWebExchange} into a
 * JAX-RS {@code UriInfo} so Netflix's servlet-shaped resources could be called reactively, and every status code
 * and header decision was duplicated there. Two adapters over one implementation cannot drift.
 * <p>
 * Every status code and representation rule below is pinned by
 * {@code apiml-registry/src/test/resources/wire-contract/http-contract.json}, captured from the running
 * Eureka-based service.
 */
@RequiredArgsConstructor
@Slf4j
public class RegistryEndpoints {

    /**
     * An HTTP response, reduced to what the registry actually decides.
     *
     * @param status      the status code
     * @param contentType the content type, or null - which is meaningful: a 404 carries no Content-Type at all
     * @param body        the body, or null for an empty response
     */
    public record Result(int status, String contentType, String body) {

        static Result ok(String body, WireFormat format) {
            return new Result(200, format.syntax() == WireFormat.Syntax.JSON
                ? "application/json"
                : "application/xml", body);
        }

        static Result json(String body) {
            return new Result(200, "application/json", body);
        }

        /** 404 with no body and no Content-Type. Enablers detect "must re-register" from exactly this. */
        static Result notFound() {
            return new Result(404, null, null);
        }

        static Result noContent() {
            return new Result(204, null, null);
        }

        static Result empty(int status) {
            return new Result(status, null, null);
        }
    }

    private static final JsonFactory JSON = new JsonFactory();

    private final ServiceRegistry registry;
    private final RegistryCodec codec;

    /** One WARN, not one per replicated item, when a peer reports an implausible version. */
    private final AtomicBoolean implausibleVersionLogged = new AtomicBoolean();

    // ---------------------------------------------------------------------------------------------------------
    // Reads
    // ---------------------------------------------------------------------------------------------------------

    public Result applications(String accept, String eurekaAccept) {
        WireFormat format = RegistryRepresentation.resolve(accept, eurekaAccept);
        return Result.ok(codec.encode(registry.applications(), format), format);
    }

    public Result delta(String accept, String eurekaAccept) {
        WireFormat format = RegistryRepresentation.resolve(accept, eurekaAccept);
        return Result.ok(codec.encode(registry.delta(), format), format);
    }

    public Result application(String appId, String accept, String eurekaAccept) {
        WireFormat format = RegistryRepresentation.resolve(accept, eurekaAccept);
        return registry.application(appId)
            .map(application -> Result.ok(codec.encode(application, format), format))
            .orElseGet(Result::notFound);
    }

    public Result instance(String appId, String instanceId, String accept, String eurekaAccept) {
        WireFormat format = RegistryRepresentation.resolve(accept, eurekaAccept);
        return registry.instance(appId, instanceId)
            .map(found -> Result.ok(codec.encode(found, format), format))
            .orElseGet(Result::notFound);
    }

    public Result instanceById(String instanceId, String accept, String eurekaAccept) {
        WireFormat format = RegistryRepresentation.resolve(accept, eurekaAccept);
        return registry.applications().applications().stream()
            .flatMap(application -> application.instances().stream())
            .filter(candidate -> instanceId.equals(candidate.instanceId()))
            .findFirst()
            .map(found -> Result.ok(codec.encode(found, format), format))
            .orElseGet(Result::notFound);
    }

    public Result vip(String vipAddress, String accept, String eurekaAccept) {
        return vipResult(registry.byVipAddress(vipAddress), accept, eurekaAccept);
    }

    public Result secureVip(String svipAddress, String accept, String eurekaAccept) {
        return vipResult(registry.bySecureVipAddress(svipAddress), accept, eurekaAccept);
    }

    /** A VIP lookup answers with the registry envelope, filtered to the matching instances. */
    private Result vipResult(List<ServiceInstance> instances, String accept, String eurekaAccept) {
        WireFormat format = RegistryRepresentation.resolve(accept, eurekaAccept);
        Map<String, List<ServiceInstance>> grouped = new LinkedHashMap<>();
        for (ServiceInstance instance : instances) {
            grouped.computeIfAbsent(instance.appName(), name -> new ArrayList<>()).add(instance);
        }
        List<Application> applications = new ArrayList<>();
        grouped.forEach((name, list) -> applications.add(new Application(name, list)));

        Applications snapshot = registry.applications();
        Applications filtered = new Applications(applications, snapshot.version(), snapshot.appsHashCode());
        return Result.ok(codec.encode(filtered, format), format);
    }

    // ---------------------------------------------------------------------------------------------------------
    // Writes
    // ---------------------------------------------------------------------------------------------------------

    /**
     * Registers an instance, validating the path against the body first.
     * <p>
     * Eureka compared the application name in the path with the one in the body and answered 400 when they
     * disagreed, and it answered 400 for a body missing instanceId, hostName, ipAddr, appName or dataCenterInfo.
     * The field checks live in the registry ({@code InMemoryServiceRegistry.validateRegistration}) so that
     * every write path - standalone, modulith and peer replication - refuses the same junk; both failure
     * modes raise {@link IllegalArgumentException}, which the adapters map to 400.
     */
    public Result register(String appId, String payload, RegistryCaller caller) {
        ServiceInstance instance = codec.decodeInstance(payload);
        if (appId != null && instance.appName() != null && !appId.equalsIgnoreCase(instance.appName())) {
            throw new IllegalArgumentException(
                "Application name in the path (" + appId + ") does not match the appName in the body ("
                    + instance.appName() + ")");
        }
        // Always DYNAMIC: the replication marker header is honoured only on the peer replication endpoint, so a
        // client-facing write cannot claim the semantics of a peer-sourced one (no onward replication, the
        // replicated status/lease rules). Peer registrations arrive through replicate() below.
        registry.register(instance, RegistrationKind.DYNAMIC, caller);
        // 204, matching Eureka: register returns no content and a client treats a body here as unexpected.
        return Result.noContent();
    }

    public Result renew(String appId, String instanceId, RegistryCaller caller) {
        return registry.renew(appId, instanceId, false, caller) ? Result.empty(200) : Result.notFound();
    }

    public Result cancel(String appId, String instanceId, RegistryCaller caller) {
        return registry.cancel(appId, instanceId, false, caller) ? Result.empty(200) : Result.notFound();
    }

    public Result overrideStatus(String appId, String instanceId, String value, Long lastDirtyTimestamp,
                                 RegistryCaller caller) {
        return registry.overrideStatus(appId, instanceId, InstanceStatus.fromWire(value), lastDirtyTimestamp, false,
                caller)
            ? Result.empty(200)
            : Result.notFound();
    }

    public Result clearStatusOverride(String appId, String instanceId, String value, RegistryCaller caller) {
        InstanceStatus revertTo = value == null ? null : InstanceStatus.fromWire(value);
        return registry.clearStatusOverride(appId, instanceId, revertTo, false, caller)
            ? Result.empty(200)
            : Result.notFound();
    }

    /**
     * Applies a metadata update, and answers 500 when the allow list refuses it.
     * <p>
     * 500 rather than the 400 the registration path uses, because this endpoint is not part of the public API and
     * the registration tests pin the status:
     * {@code DiscoverableClientIntegrationTest.whenUpdateMetadataWithUrlNotInAllowList_thenReject} expects
     * {@code SC_INTERNAL_SERVER_ERROR}, with the comment "Not public API, 500 is fine". Eureka answered 500 here
     * for the same reason - the rejection surfaced out of the metadata resource rather than through the
     * exception mapper that shaped the registration response. What matters, and what was missing, is that the
     * write is <em>refused</em>: before this, a disallowed URL was accepted and stored.
     * <p>
     * The exception is caught here rather than left to {@link RegistryExceptionHandler} so that the two paths can
     * keep answering differently, which is the behaviour being preserved.
     */
    public Result updateMetadata(String appId, String instanceId, Map<String, String> metadata,
                                 RegistryCaller caller) {
        try {
            return registry.updateMetadata(appId, instanceId, metadata, caller) ? Result.empty(200) : Result.notFound();
        } catch (MetadataValidationException | RegistrationRejectedException e) {
            // Both types, because they come from different places in the chain: the allow list raises the
            // metadata validation exception, and an interceptor that refuses outright raises the other.
            log.debug("Metadata update for {}:{} was refused by the registry: {}",
                appId, instanceId, e.getMessage());
            return Result.empty(500);
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Status
    // ---------------------------------------------------------------------------------------------------------

    /**
     * Registry status as JSON, replacing Eureka's Freemarker dashboard (decision D4).
     * <p>
     * {@code /eureka/status} and {@code /eureka/lastn} are the only two paths that are deliberately <em>not</em>
     * part of the frozen contract, so changing the representation from HTML to JSON is sanctioned. The data is
     * what the old page showed and what an operator triaging a registration problem actually needs: which
     * instances are known, their effective status, how long since each last renewed, and whether eviction is
     * currently suspended by self-preservation. The API Catalog UI renders it.
     * <p>
     * Worth knowing: on a locally-run Discovery Service the page this replaces returned HTTP 500 - a
     * NullPointerException out of the Freemarker view - so this is not a like-for-like regression risk.
     */
    public Result status(long now) {
        var snapshot = registry.applications();
        try {
            var out = new StringWriter(256);
            try (JsonGenerator json = JSON.createGenerator(out)) {
                json.writeStartObject();
                json.writeNumberField("registrySize", registry.size());
                json.writeBooleanField("evictionAllowed", registry.evictionAllowed());
                json.writeStringField("appsHashCode", snapshot.appsHashCode());
                json.writeNumberField("version", snapshot.version());
                json.writeArrayFieldStart("applications");
                for (Application application : snapshot.applications()) {
                    json.writeStartObject();
                    json.writeStringField("name", application.name());
                    json.writeArrayFieldStart("instances");
                    for (ServiceInstance instance : application.instances()) {
                        var lease = instance.lease();
                        json.writeStartObject();
                        json.writeStringField("instanceId", instance.instanceId());
                        json.writeStringField("status", instance.effectiveStatus().name());
                        json.writeStringField("reportedStatus", String.valueOf(instance.status()));
                        json.writeBooleanField("permanentLease", lease != null && lease.permanent());
                        json.writeNumberField("secondsSinceRenewal",
                            lease == null ? -1 : Math.max(0, (now - lease.lastRenewalTimestamp()) / 1000));
                        json.writeEndObject();
                    }
                    json.writeEndArray();
                    json.writeEndObject();
                }
                json.writeEndArray();
                json.writeEndObject();
            }
            return Result.json(out.toString());
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to encode the registry status", e);
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Peer replication
    // ---------------------------------------------------------------------------------------------------------

    /**
     * Applies a replication batch sent by another Discovery Service node.
     * <p>
     * The items carry the peer semantics and skip the per-service ownership check, so the batch is authorised as
     * a whole first: when the ownership policy enforces a mapping, only a caller configured as a peer gets past
     * this line, and a refused batch applies none of its items.
     */
    public Result replicate(String payload, RegistryCaller caller) {
        registry.authorizeReplication(caller);
        ReplicationBatch batch = codec.decodeReplicationBatch(payload);
        List<ReplicationResponse.Item> results = new ArrayList<>(batch.size());
        for (ReplicationItem item : batch.items()) {
            results.add(applySafely(item));
        }
        return Result.json(codec.encode(new ReplicationResponse(results)));
    }

    /**
     * Applies one item in isolation so a refusal on it cannot reject the rest of the batch.
     * <p>
     * An interceptor on this peer can refuse an item the sender accepted locally - typically a peer with a
     * different domain allow list. Without this, the exception escaped the loop: the items before it were
     * applied, the ones after it were not, the whole batch came back as one HTTP 400, and the sender requeued
     * and resubmitted it until its retry budget was gone, then dropped all of it. The verdict is per item, as
     * Eureka's {@code ReplicationListResponse} was. A heartbeat can request a registration (404) or return
     * the newer copy (409). A refusal is a 400 for that item alone.
     */
    private ReplicationResponse.Item applySafely(ReplicationItem item) {
        try {
            ReplicationResponse.Item result = apply(item);
            if (result.success() && item.version() != null && !registry.adoptVersion(item.version())) {
                if (implausibleVersionLogged.compareAndSet(false, true)) {
                    log.warn("Ignoring a replicated version {} for {}/{}: further ahead of the local version {} "
                            + "than the accepted window",
                        item.version(), sanitize(item.appName()), sanitize(item.id()), registry.version());
                }
            }
            return result;
        } catch (RuntimeException e) {
            log.warn("Refused replicated {} for {}/{}: {}", item.action(), item.appName(), item.id(),
                e.getMessage());
            return new ReplicationResponse.Item(400, null);
        }
    }

    /** Strips line breaks from a caller-supplied identifier before it reaches a log line (CWE-117). */
    private static String sanitize(String value) {
        return value == null ? "" : value.replace('\r', '_').replace('\n', '_');
    }

    /**
     * Applies one replicated change.
     * <p>
     * The 404 on an unknown heartbeat is the load-bearing case: it tells the sender "I have never seen that
     * instance, send me the full registration". Answering 200 instead leaves the instance permanently absent from
     * this node after a partition heals.
     */
    private ReplicationResponse.Item apply(ReplicationItem item) {
        ReplicationAction action = item.action();
        if (action == null) {
            return new ReplicationResponse.Item(400, null);
        }
        boolean applied;
        switch (action) {
            case REGISTER -> {
                if (item.instance() == null) {
                    applied = false;
                } else {
                    registry.register(item.instance(), RegistrationKind.REPLICATED);
                    applied = true;
                }
            }
            case HEARTBEAT -> {
                return renewFromPeer(item);
            }
            case CANCEL -> applied = registry.cancel(item.appName(), item.id(), true);
            case STATUS_UPDATE -> applied = isStale(item) || registry.overrideStatus(
                item.appName(), item.id(), InstanceStatus.fromWire(item.status()), item.lastDirtyTimestamp(), true);
            case DELETE_STATUS_OVERRIDE -> applied = isStale(item) || registry.clearStatusOverride(
                item.appName(), item.id(), item.status() == null ? null : InstanceStatus.fromWire(item.status()), true);
            default -> applied = false;
        }
        return new ReplicationResponse.Item(applied ? 200 : 404, null);
    }

    /** A 404 requests the sender's full registration. A 409 returns our newer copy to the sender. */
    private ReplicationResponse.Item renewFromPeer(ReplicationItem item) {
        ServiceInstance stored = registry.instance(item.appName(), item.id()).orElse(null);
        if (stored == null || !registry.renew(item.appName(), item.id(), true)) {
            return new ReplicationResponse.Item(404, null);
        }
        Long dirty = item.lastDirtyTimestamp();
        if (dirty != null && dirty < stored.lastDirtyTimestamp()) {
            return new ReplicationResponse.Item(409, stored);
        }
        // Some registrants omit the timestamp or send two different states in the same millisecond.
        boolean healthChanged = item.status() != null && InstanceStatus.fromWire(item.status()) != stored.status()
            && stored.overriddenStatus() == InstanceStatus.fromWire(item.overriddenStatus());
        boolean needsRegistration = (dirty != null && dirty > stored.lastDirtyTimestamp()) || healthChanged;
        return new ReplicationResponse.Item(needsRegistration ? 404 : 200, null);
    }

    /**
     * Whether a replicated status change is older than the copy this node holds.
     * <p>
     * The same lastDirtyTimestamp guard registration applies: a delayed status message from a peer must not
     * overwrite a newer view of the instance. Acknowledged with 200 so the sender does not treat it as a failure
     * or promote it into a full registration.
     */
    private boolean isStale(ReplicationItem item) {
        if (item.lastDirtyTimestamp() == null) {
            return false;
        }
        return registry.instance(item.appName(), item.id())
            .map(stored -> stored.lastDirtyTimestamp() > item.lastDirtyTimestamp())
            .orElse(false);
    }

}
