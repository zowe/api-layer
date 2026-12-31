/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.registry;

import lombok.extern.slf4j.Slf4j;
import org.zowe.apiml.registry.internal.MeasuredRate;
import org.zowe.apiml.registry.model.ActionType;
import org.zowe.apiml.registry.model.Application;
import org.zowe.apiml.registry.model.Applications;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.ServiceInstance;
import org.zowe.apiml.registry.policy.MetadataUpdatePolicy;
import org.zowe.apiml.registry.policy.SelfPreservation;
import org.zowe.apiml.registry.policy.StatusOverridePolicy;
import org.zowe.apiml.registry.spi.RegistrationInterceptor;
import org.zowe.apiml.registry.spi.RegistryCaller;
import org.zowe.apiml.registry.spi.RegistryOperation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * In-memory service registry.
 * <p>
 * Everything the Eureka-based implementation achieved with reflection, subclass overrides and a ThreadLocal
 * counter correction is a first-class property here. Specifically:
 * <ul>
 *     <li>Static registrations get a {@link Lease.Kind#PERMANENT} lease instead of an anonymous Lease subclass
 *         whose {@code isExpired()} was hardcoded to false.</li>
 *     <li>Static registrations are excluded from the renew-threshold count by
 *         {@link RegistrationKind#countsTowardsRenewThreshold()}, replacing the {@code RENEW_CORRECTION}
 *         ThreadLocal that nudged Eureka's private counter on the way past.</li>
 *     <li>APIML's own instances are counted honestly rather than by adding a constant 2 to the renewal count.</li>
 *     <li>The delta queue, response invalidation and status overrides are ordinary fields rather than private
 *         Eureka state reached through {@code Field.setAccessible(true)}.</li>
 * </ul>
 * Thread safety: the instance map is concurrent and the mutating operations synchronise on {@link #lock} where
 * they touch more than one field, which is what keeps the renew-threshold accounting consistent with the map.
 */
@Slf4j
public class InMemoryServiceRegistry implements ServiceRegistry {

    private static final long RENEWAL_WINDOW_MS = 60_000L;

    /**
     * How far ahead of this node's clock an incoming {@code lastDirtyTimestamp} may be before it is capped.
     * <p>
     * The timestamp is the registrant's own wall clock, so some skew between hosts is normal and accepted. A
     * value further ahead would beat every later registration, and one of {@code Long.MAX_VALUE} would beat
     * them forever - the attacker's copy of an instance would stay in the registry after the owner
     * re-registered, and the owner's heartbeats would keep renewing it.
     */
    static final long MAX_CLOCK_SKEW_MS = 60_000L;

    /**
     * The highest version a peer may stamp before it is refused.
     * <p>
     * The registry version is a Lamport clock that every node converges on through {@link #adoptVersion}. A node
     * that restarts at version 1 must be able to catch up with a peer that has been up for weeks, so the bound is
     * absolute, not relative to the local counter. It still keeps a hostile value such as {@code Long.MAX_VALUE}
     * from pinning the shared version or wrapping it negative on the next local change: reaching this ceiling by
     * local writes would take ~4.6 * 10^18 changes.
     */
    static final long MAX_ADOPTABLE_VERSION = Long.MAX_VALUE >> 1;

    private final RegistrySettings config;
    private final StatusOverridePolicy statusPolicy;
    private final SelfPreservation selfPreservation;
    private final List<RegistrationInterceptor> interceptors;
    private final List<RegistryListener> listeners = new CopyOnWriteArrayList<>();
    private final LongSupplier clock;

    /** appName (upper case) -> instanceId -> entry. */
    private final Map<String, Map<String, Entry>> registry = new ConcurrentHashMap<>();

    /**
     * Operator-set status overrides, keyed by application and instance id, surviving re-registration by design.
     * <p>
     * The instance id alone is not an identity: anything can register under any application, and two
     * applications can carry the same instance id. Keying on the id alone let a client register a throwaway
     * application with a core instance's id, override it, and have the override apply to the core entry.
     */
    private final Map<OverrideKey, InstanceStatus> statusOverrides = new ConcurrentHashMap<>();

    /**
     * Recent changes for the delta view, keyed by application and instance id.
     * <p>
     * The {@link LinkedHashMap} is both indexes at once: the key makes a re-change of the same instance replace
     * its entry in O(1) without scanning the queue (the queue was scanned under the registry's global
     * {@link #lock} on every write, which made registering n instances quadratic), and insertion order makes the
     * oldest change the head, so expiring what has left the retention window only walks the entries that are
     * leaving instead of the whole queue. Removing before putting moves a repeated change to the tail, which is
     * the order the delta response has always reported.
     */
    private final LinkedHashMap<ChangeKey, Change> recentChanges = new LinkedHashMap<>();
    private final AtomicLong version = new AtomicLong(1);
    private final AtomicBoolean versionRefusalLogged = new AtomicBoolean();
    private final MeasuredRate renewals;

    private final Object lock = new Object();
    private volatile int expectedClientsSendingRenews;
    private volatile boolean openForTraffic;

    private record Entry(ServiceInstance instance, Lease lease, RegistrationKind kind) {
    }

    private record Change(long at, String appName, String instanceId) {
    }

    /** Identity of a change in the delta queue: the same instance id under another application is another change. */
    private record ChangeKey(String appName, String instanceId) {
    }

    /** Identity of an operator status override: one application's instance id says nothing about another's. */
    private record OverrideKey(String appName, String instanceId) {
    }

    public InMemoryServiceRegistry(RegistrySettings config) {
        this(config, List.of(), System::currentTimeMillis);
    }

    public InMemoryServiceRegistry(
        RegistrySettings config,
        List<RegistrationInterceptor> interceptors,
        LongSupplier clock
    ) {
        this.config = config;
        this.statusPolicy = new StatusOverridePolicy();
        this.selfPreservation = new SelfPreservation(config);
        this.interceptors = interceptors.stream()
            .sorted(Comparator.comparingInt(RegistrationInterceptor::order))
            .toList();
        this.clock = clock;
        this.renewals = new MeasuredRate(RENEWAL_WINDOW_MS, clock.getAsLong());
    }

    // ---------------------------------------------------------------------------------------------------------
    // Mutation
    // ---------------------------------------------------------------------------------------------------------

    /**
     * Rejects a registration that cannot be stored or reported on the wire.
     * <p>
     * Checked before the interceptors and before any map is touched: Eureka answered 400 for a registration
     * missing instanceId, hostName, ipAddr, appName or dataCenterInfo, and this registry must not create an
     * empty application map for junk it is about to refuse (or store an entry keyed on a null instance id).
     *
     * @throws IllegalArgumentException with the missing field named, mapped to HTTP 400 by the adapters
     */
    private static ServiceInstance validateRegistration(ServiceInstance instance) {
        if (instance == null) {
            throw new IllegalArgumentException("Registration body is empty");
        }
        requireField(instance.instanceId(), "instanceId");
        requireField(instance.appName(), "appName");
        requireField(instance.hostName(), "hostName");
        requireField(instance.ipAddr(), "ipAddr");
        if (instance.dataCenterInfo() == null) {
            throw new IllegalArgumentException("Registration is missing dataCenterInfo");
        }
        return instance;
    }

    private static void requireField(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Registration is missing " + name);
        }
    }

    @Override
    public void register(ServiceInstance instance, RegistrationKind kind) {
        register(instance, kind, RegistryCaller.UNIDENTIFIED);
    }

    @Override
    public void register(ServiceInstance instance, RegistrationKind kind, RegistryCaller caller) {
        ServiceInstance validated = validateRegistration(instance);
        // Only a client registration is subject to the per-caller ownership policy: static definitions, the
        // node's own core/self entries and peer replication are not client writes.
        if (kind == RegistrationKind.DYNAMIC) {
            authorizeClientWrite(RegistryOperation.REGISTER, validated.appName(), validated.instanceId(), caller);
        }
        ServiceInstance intercepted = applyInterceptors(validated, kind);

        long now = clock.getAsLong();
        ServiceInstance incoming = withClampedDirtyTimestamp(intercepted, now);
        String appName = key(incoming.appName());

        synchronized (lock) {
            // Inside the lock: a concurrent cancel of the last instance removes the application map, and a map
            // computed outside the lock would then be orphaned - the instance stored into it would vanish.
            Map<String, Entry> instances = registry.get(appName);
            Entry existing = instances == null ? null : instances.get(incoming.instanceId());

            // A core, static or self entry carries a permanent lease: it is this node's own definition and does
            // not expire. Neither a client (DYNAMIC) nor a peer (REPLICATED, RECONCILED) may replace it -
            // otherwise any trusted certificate takes over a core service or a static definition and keeps the
            // takeover, because the owner's heartbeats go on renewing the entry the attacker registered.
            // Only a permanent writer - the static definition reload and the node's own core/self registration -
            // replaces a permanent entry.
            if (existing != null && existing.kind().permanentLease() && !kind.permanentLease()) {
                // A client is told 204, so make the ignored write visible without DEBUG; a peer's copy is routine.
                if (kind == RegistrationKind.DYNAMIC) {
                    log.info("Ignoring a client registration of '{}' instance '{}': the existing entry is a core, static"
                        + " or self definition with a permanent lease", sanitize(appName), sanitize(incoming.instanceId()));
                } else {
                    log.debug("Ignoring a {} registration of an instance whose existing entry has a permanent lease",
                        kind);
                }
                return;
            }

            // A 409 response may arrive after cancellation or another successful registration.
            if (kind == RegistrationKind.RECONCILED && (existing == null
                || existing.instance().lastDirtyTimestamp() >= incoming.lastDirtyTimestamp())) {
                return;
            }
            // Eureka's stale-registration guard. A registrant whose lastDirtyTimestamp is older than the copy we
            // already hold is a delayed or retried message, not a newer state; letting it overwrite the newer
            // copy puts a dead endpoint set or a stale status back into rotation after a partition heals. The
            // fresh copy is kept and the arrival still counts as a sign of life, so its lease is renewed.
            //
            // A permanent definition takes ownership over any non-permanent entry of the same id regardless of
            // the timestamps. Static definitions - and core registrations - carry lastDirtyTimestamp 0, so a
            // dynamic registration of the same id (a squatter, or an older peer that replicated the definition
            // before this node loaded its own YAML) would otherwise beat the definition through this guard and
            // keep the id for as long as it renews. Its status is not inherited either: the definition's owner
            // decides what the instance is, not the entry it replaces.
            boolean takingOwnership = kind.permanentLease()
                && existing != null && !existing.kind().permanentLease();
            if (existing != null && !takingOwnership
                && existing.instance().lastDirtyTimestamp() > incoming.lastDirtyTimestamp()) {
                keepFresherCopy(instances, existing, appName, kind, now);
                return;
            }

            // R-7: the registry never stores more than the configured number of instances per application or
            // metadata entries per instance. Checked under the lock and before any state moves, so a refused
            // registration leaves the registry, the renewal counters and the delta exactly as they were.
            // Static, core and self definitions are the operator's own and are not limited; a client or a peer
            // (a compromised one could flood the registry) is.
            if (!kind.permanentLease()) {
                requireWithinLimits(appName, instances, existing, incoming, "registration");
            }

            // The per-application map is created only after the limit check accepts the registration, so a
            // refused registration of a new application leaves no empty application entry behind in the registry.
            if (instances == null) {
                instances = new ConcurrentHashMap<>();
                registry.put(appName, instances);
            }

            expectedClientsSendingRenews += expectedRenewalsDelta(existing, kind);
            InstanceStatus effectiveOverride = effectiveStatusOverride(appName, incoming, kind);

            InstanceStatus resolved = statusPolicy.resolve(
                incoming,
                existing == null || takingOwnership ? null : existing.instance(),
                kind.fromPeer(),
                effectiveOverride == null ? Map.of() : Map.of(incoming.instanceId(), effectiveOverride)
            );

            Lease lease = kind.permanentLease()
                ? Lease.permanent(now)
                : leaseFor(incoming, now, existing, kind);

            ServiceInstance stored = incoming.toBuilder()
                .status(resolved)
                .overriddenStatus(effectiveOverride == null ? InstanceStatus.UNKNOWN : effectiveOverride)
                .lease(lease)
                .actionType(ActionType.ADDED)
                .lastUpdatedTimestamp(now)
                .build();

            instances.put(stored.instanceId(), new Entry(stored, lease, kind));
            recordChange(now, appName, stored.instanceId(), !kind.fromPeer());
            publish(new RegistryEvent.InstanceRegistered(stored, kind, kind.fromPeer()));
        }
    }

    private ServiceInstance applyInterceptors(ServiceInstance instance, RegistrationKind kind) {
        ServiceInstance result = instance;
        if (kind.subjectToInterceptors()) {
            for (RegistrationInterceptor interceptor : interceptors) {
                result = interceptor.intercept(result);
            }
        }
        return result;
    }

    /**
     * Runs the ownership hook of every interceptor before a client write is applied.
     * <p>
     * An interceptor refuses by throwing - {@link RegistryAccessDeniedException} for an ownership refusal - and
     * the exception propagates before anything in the registry has been touched, so a refused write leaves the
     * stored state exactly as it was.
     */
    private void authorizeClientWrite(RegistryOperation operation, String appName, String instanceId,
                                      RegistryCaller caller) {
        RegistryCaller effectiveCaller = caller == null ? RegistryCaller.UNIDENTIFIED : caller;
        for (RegistrationInterceptor interceptor : interceptors) {
            interceptor.authorize(operation, appName, instanceId, effectiveCaller);
        }
    }

    /**
     * Runs the replication hook of every interceptor before a peer-replication batch is applied.
     * <p>
     * A batch carries the peer semantics and skips the per-service ownership check, so the ownership policy
     * stands on this hook to keep the replication endpoint to configured peers when it is enforcing.
     */
    @Override
    public void authorizeReplication(RegistryCaller caller) {
        RegistryCaller effectiveCaller = caller == null ? RegistryCaller.UNIDENTIFIED : caller;
        for (RegistrationInterceptor interceptor : interceptors) {
            interceptor.authorizeReplication(effectiveCaller);
        }
    }

    /**
     * Handles a stale registration: the copy already held is kept, and only its lease is renewed. Caller holds
     * {@code lock}.
     */
    private void keepFresherCopy(Map<String, Entry> instances, Entry existing, String appName,
                                 RegistrationKind kind, long now) {
        Lease lease = existing.kind().permanentLease()
            ? Lease.permanent(now)
            : leaseFor(existing.instance(), now, existing, existing.kind());
        ServiceInstance kept = existing.instance().toBuilder().lease(lease).build();
        instances.put(kept.instanceId(), new Entry(kept, lease, existing.kind()));
        renewals.increment(now);
        publish(new RegistryEvent.InstanceRenewed(appName, kept.instanceId(), kind.fromPeer(), existing.kind()));
    }

    /**
     * A brand-new dynamic or replicated instance raises the expected renewal rate. A static one must not, or its
     * silence would drag the observed rate below the threshold and suspend eviction for everyone. An existing id
     * whose registration kind changes has to move the counter with it, or a STATIC -> DYNAMIC change leaves an
     * expected renewal nobody sends and a DYNAMIC -> STATIC one removes one that is still being sent - inflating
     * or disabling eviction for everyone. Caller holds {@code lock} and applies the returned delta.
     */
    private int expectedRenewalsDelta(Entry existing, RegistrationKind kind) {
        if (existing == null) {
            return kind.countsTowardsRenewThreshold() ? 1 : 0;
        }
        boolean counted = existing.kind().countsTowardsRenewThreshold();
        boolean willCount = kind.countsTowardsRenewThreshold();
        // A permanent entry cannot be replaced by a renewable writer (see register), so an existing id either
        // stays counted or becomes permanent and stops being counted.
        return counted && !willCount ? -1 : 0;
    }

    /**
     * Caps an incoming {@code lastDirtyTimestamp} at this node's clock plus {@link #MAX_CLOCK_SKEW_MS}.
     * <p>
     * Every comparison against a stored timestamp uses the clamped value, and the clamped value is what gets
     * stored - capping only the comparison would leave {@code Long.MAX_VALUE} in the entry and keep it sticky
     * against every later registration.
     */
    static long clampDirtyTimestamp(long incoming, long now) {
        long ceiling = now > Long.MAX_VALUE - MAX_CLOCK_SKEW_MS ? Long.MAX_VALUE : now + MAX_CLOCK_SKEW_MS;
        return Math.min(incoming, ceiling);
    }

    private static ServiceInstance withClampedDirtyTimestamp(ServiceInstance incoming, long now) {
        long clamped = clampDirtyTimestamp(incoming.lastDirtyTimestamp(), now);
        return clamped == incoming.lastDirtyTimestamp()
            ? incoming
            : incoming.toBuilder().lastDirtyTimestamp(clamped).build();
    }

    /**
     * An override carried in on the registration seeds the map, but never displaces one already set - an
     * operator's decision outlives a service restart.
     * <p>
     * A permanent entry's status belongs to its owner, so an override never applies to one: a carried one is
     * not seeded, and any override left under this application and instance id by a dynamic registration of
     * the same id is dropped, so a squatter cannot pin a static or core definition out of service.
     *
     * @return the override in effect for the instance after seeding, or null when there is none
     */
    private InstanceStatus effectiveStatusOverride(String app, ServiceInstance incoming, RegistrationKind kind) {
        OverrideKey key = new OverrideKey(app, incoming.instanceId());
        if (kind.permanentLease()) {
            statusOverrides.remove(key);
            return null;
        }
        InstanceStatus carried = incoming.overriddenStatus();
        if (carried != null && carried != InstanceStatus.UNKNOWN) {
            statusOverrides.putIfAbsent(key, carried);
        }
        return statusOverrides.get(key);
    }

    /**
     * A peer holds a core service on a renewable lease. Only its owner has a permanent lease.
     * Preserve the original service start time when refreshing an existing registration.
     * <p>
     * R-8: the duration and the renewal interval are the client's own request - the registry never verifies a
     * heartbeat against them - so both are clamped to a multiple of the deployed default (ten, see
     * {@link RegistrySettings#MAX_LEASE_DURATION_MULTIPLIER}) rather than trusted. A client asking for
     * {@link Lease#PERMANENT_DURATION_SECS} or any other number of years would otherwise keep a dead endpoint in
     * rotation for that long; the clamp leaves it a lease of ten times the default instead of refusing the
     * registration, so a client with a misconfigured lease still comes up.
     */
    private Lease leaseFor(ServiceInstance incoming, long now, Entry existing, RegistrationKind kind) {
        Lease requested = incoming.lease();
        boolean permanentRequest = requested != null
            && (requested.permanent() || requested.durationSecs() >= Lease.PERMANENT_DURATION_SECS);
        boolean defaults = requested == null || (kind.fromPeer() && permanentRequest);
        int duration = defaults ? config.defaultLeaseDurationSecs() : requested.durationSecs();
        int interval = defaults ? config.defaultRenewalIntervalSecs() : requested.renewalIntervalSecs();
        duration = duration <= 0 ? config.defaultLeaseDurationSecs() : duration;
        interval = interval <= 0 ? config.defaultRenewalIntervalSecs() : interval;
        int cappedDuration = Math.min(duration, config.maxLeaseDurationSecs());
        int cappedInterval = Math.min(interval, config.maxRenewalIntervalSecs());
        if (cappedDuration != duration || cappedInterval != interval) {
            log.debug("Clamped a client-requested lease from {}s/{}s to {}s/{}s (duration/renewal interval)",
                duration, interval, cappedDuration, cappedInterval);
        }
        long serviceUp = existing != null ? existing.lease().serviceUpTimestamp() : now;

        return Lease.builder()
            .kind(Lease.Kind.RENEWABLE)
            .durationSecs(cappedDuration)
            .renewalIntervalSecs(cappedInterval)
            .registrationTimestamp(now)
            .lastRenewalTimestamp(now)
            .serviceUpTimestamp(serviceUp)
            .build();
    }

    @Override
    public boolean renew(String appName, String instanceId, boolean fromPeer) {
        return renew(appName, instanceId, fromPeer, RegistryCaller.UNIDENTIFIED);
    }

    @Override
    public boolean renew(String appName, String instanceId, boolean fromPeer, RegistryCaller caller) {
        if (!fromPeer) {
            authorizeClientWrite(RegistryOperation.RENEW, appName, instanceId, caller);
        }
        long now = clock.getAsLong();
        String app = key(appName);
        synchronized (lock) {
            // Looked up and written under the same lock: a lookup-then-put races a concurrent cancel of the last
            // instance, which removes the application map and would leave the put either throwing or
            // resurrecting the entry in a detached map.
            Map<String, Entry> instances = registry.get(app);
            Entry entry = instances == null ? null : instances.get(instanceId);
            if (entry == null) {
                return false;
            }

            // Clearing an override without a replacement status requires a fresh health report.
            if (entry.instance().status() == InstanceStatus.UNKNOWN) {
                return false;
            }
            Lease renewed = entry.lease().renewedAt(now);
            // A renewal is also the moment an override applied while the instance was away takes effect. A
            // permanent entry's status is its owner's: an override never applies to it, so a stray one can
            // neither be attached by a renewal nor stay on the entry.
            InstanceStatus override = entry.kind().permanentLease()
                ? null
                : statusOverrides.get(new OverrideKey(app, instanceId));
            ServiceInstance updated = entry.instance().toBuilder()
                .lease(renewed)
                .overriddenStatus(override == null ? InstanceStatus.UNKNOWN : override)
                .build();

            instances.put(instanceId, new Entry(updated, renewed, entry.kind()));
            renewals.increment(now);
            publish(new RegistryEvent.InstanceRenewed(app, instanceId, fromPeer, entry.kind()));
            return true;
        }
    }

    @Override
    public boolean cancel(String appName, String instanceId, boolean fromPeer) {
        return cancel(appName, instanceId, fromPeer, RegistryCaller.UNIDENTIFIED);
    }

    @Override
    public boolean cancel(String appName, String instanceId, boolean fromPeer, RegistryCaller caller) {
        if (!fromPeer) {
            authorizeClientWrite(RegistryOperation.CANCEL, appName, instanceId, caller);
        }
        return internalCancel(appName, instanceId, fromPeer, null, false);
    }

    @Override
    public boolean removeOwned(String appName, String instanceId) {
        return internalCancel(appName, instanceId, false, null, true);
    }

    private boolean internalCancel(String appName, String instanceId, boolean fromPeer, Entry evictionCandidate,
                                   boolean owner) {
        long now = clock.getAsLong();
        String app = key(appName);
        synchronized (lock) {
            Map<String, Entry> instances = registry.get(app);
            Entry existing = instances == null ? null : instances.get(instanceId);
            // Entries are immutable. A renewal or re-registration since the sweep replaces the entry.
            if (existing == null || (evictionCandidate != null && existing != evictionCandidate)) {
                return false;
            }
            if (!owner && existing.kind().permanentLease()) {
                // A core, static or self entry is this node's own definition, not a client's registration: a
                // cancel from a client or from a peer is acknowledged and ignored. Only the owner of the
                // definition - the static definition service reloading its YAML - removes it (removeOwned).
                // Evictions never get here for such an entry: a permanent lease never expires.
                log.debug("Ignoring a cancel of an instance whose existing entry has a permanent lease");
                return true;
            }
            Entry removed = instances.remove(instanceId);
            if (removed.kind().countsTowardsRenewThreshold() && expectedClientsSendingRenews > 0) {
                expectedClientsSendingRenews--;
            }
            // The override is intentionally retained: an operator's OUT_OF_SERVICE must still apply if the
            // instance comes back. Eureka behaves the same way.
            if (instances.isEmpty()) {
                registry.remove(app, instances);
            }
            recordChange(now, app, instanceId, !fromPeer);
            publish(new RegistryEvent.InstanceCancelled(
                app, instanceId, fromPeer, evictionCandidate != null, removed.kind()));
            return true;
        }
    }

    @Override
    public boolean overrideStatus(String appName, String instanceId, InstanceStatus status, Long lastDirtyTimestamp,
                                  boolean fromPeer) {
        return overrideStatus(appName, instanceId, status, lastDirtyTimestamp, fromPeer, RegistryCaller.UNIDENTIFIED);
    }

    @Override
    public boolean overrideStatus(String appName, String instanceId, InstanceStatus status, Long lastDirtyTimestamp,
                                  boolean fromPeer, RegistryCaller caller) {
        if (!fromPeer) {
            authorizeClientWrite(RegistryOperation.OVERRIDE_STATUS, appName, instanceId, caller);
        }
        long now = clock.getAsLong();
        String app = key(appName);
        synchronized (lock) {
            Map<String, Entry> instances = registry.get(app);
            Entry entry = instances == null ? null : instances.get(instanceId);
            if (entry == null) {
                return false;
            }
            if (entry.kind().permanentLease()) {
                // A core, static or self entry's status is decided by its owner; a status write from a client or
                // a peer is acknowledged and ignored, so no trusted certificate can pull a core service out of
                // rotation (or push an operator's decision back to UP).
                log.debug("Ignoring a status override of an instance whose existing entry has a permanent lease");
                return true;
            }
            statusOverrides.put(new OverrideKey(app, instanceId), status);

            // Eureka's statusUpdate renews the lease: an operator's decision is also a sign of life, and the
            // instance must not be evicted out from under an override just because its own heartbeats lagged.
            Lease lease = entry.lease() == null ? null : entry.lease().renewedAt(now);
            // A supplied timestamp advances the stored one when it is newer, exactly as Eureka did; it never
            // moves it backwards, so a delayed status message cannot loosen the stale-registration guard. It is
            // capped like a registration's timestamp, or a status update with Long.MAX_VALUE pins the entry.
            long storedDirty = entry.instance().lastDirtyTimestamp();
            long dirty = lastDirtyTimestamp == null
                ? storedDirty
                : Math.max(storedDirty, clampDirtyTimestamp(lastDirtyTimestamp, now));

            ServiceInstance updated = entry.instance().toBuilder()
                .overriddenStatus(status)
                .status(status)
                .lease(lease)
                .lastDirtyTimestamp(dirty)
                .lastUpdatedTimestamp(now)
                .actionType(ActionType.MODIFIED)
                .build();
            instances.put(instanceId, new Entry(updated, lease, entry.kind()));
            recordChange(now, app, instanceId, !fromPeer);
            publish(new RegistryEvent.StatusChanged(app, instanceId, status, fromPeer, entry.kind()));
            return true;
        }
    }

    @Override
    public boolean clearStatusOverride(String appName, String instanceId, InstanceStatus revertTo, boolean fromPeer) {
        return clearStatusOverride(appName, instanceId, revertTo, fromPeer, RegistryCaller.UNIDENTIFIED);
    }

    @Override
    public boolean clearStatusOverride(String appName, String instanceId, InstanceStatus revertTo, boolean fromPeer,
                                       RegistryCaller caller) {
        if (!fromPeer) {
            authorizeClientWrite(RegistryOperation.CLEAR_STATUS_OVERRIDE, appName, instanceId, caller);
        }
        long now = clock.getAsLong();
        String app = key(appName);
        synchronized (lock) {
            Map<String, Entry> instances = registry.get(app);
            Entry entry = instances == null ? null : instances.get(instanceId);
            if (entry == null) {
                return false;
            }
            if (entry.kind().permanentLease()) {
                log.debug("Ignoring a status override clear of an instance whose existing entry has a permanent lease");
                return true;
            }
            if (statusOverrides.remove(new OverrideKey(app, instanceId)) == null) {
                return true;
            }

            InstanceStatus restored = revertTo == null ? InstanceStatus.UNKNOWN : revertTo;
            ServiceInstance updated = entry.instance().toBuilder()
                .overriddenStatus(InstanceStatus.UNKNOWN)
                .status(restored)
                .lastUpdatedTimestamp(now)
                .actionType(ActionType.MODIFIED)
                .build();
            instances.put(instanceId, new Entry(updated, entry.lease(), entry.kind()));
            recordChange(now, app, instanceId, !fromPeer);
            // Its own event, not StatusChanged: a peer must remove the override it holds rather than store the
            // restored status as a new override (which would mask its own later DOWN/OUT_OF_SERVICE reports).
            publish(new RegistryEvent.StatusOverrideCleared(app, instanceId, restored, fromPeer, entry.kind()));
            return true;
        }
    }

    @Override
    public boolean updateMetadata(String appName, String instanceId, Map<String, String> metadata) {
        return updateMetadata(appName, instanceId, metadata, RegistryCaller.UNIDENTIFIED);
    }

    @Override
    public boolean updateMetadata(String appName, String instanceId, Map<String, String> metadata,
                                  RegistryCaller caller) {
        authorizeClientWrite(RegistryOperation.UPDATE_METADATA, appName, instanceId, caller);
        long now = clock.getAsLong();
        String app = key(appName);
        synchronized (lock) {
            Map<String, Entry> instances = registry.get(app);
            Entry entry = instances == null ? null : instances.get(instanceId);
            if (entry == null) {
                return false;
            }
            if (entry.kind().permanentLease()) {
                // A core, static or self entry's metadata is its owner's definition - a static YAML sets it, and
                // a client PUT is not allowed to rewrite routing or security keys on it. Acknowledged, ignored.
                log.info("Ignoring a metadata update of '{}' instance '{}': the existing entry has a permanent lease",
                    sanitize(app), sanitize(instanceId));
                return true;
            }
            // The metadata update policy (R-2 / D6): a client may update what its service advertises, but not the
            // keys that decide where the Gateway routes it, how callers authenticate to it and which CORS
            // origins it accepts. Those are declared at registration; changing them after the fact through this
            // endpoint would let any authenticated registry client rewrite another service's routing and auth.
            // Checked before the merge, so a refused update leaves the registry exactly as it was.
            MetadataUpdatePolicy.check(entry.instance().metadata(), metadata);

            Map<String, String> merged = new TreeMap<>(entry.instance().metadata());
            merged.putAll(metadata);

            // The interceptor chain runs here too. It used to run only on registration, which left this the one
            // write path that could put an address into the registry without the domain allow list ever seeing it:
            // a client that registered a conformant instance could then PUT any URL into its own metadata. Eureka's
            // own metadata resource validated through this chain because it updated the instance and re-registered
            // it, and dropping that is what turned DiscoverableClientIntegrationTest's allow-list case from a
            // rejection into a 200.
            //
            // Interceptors may transform the instance as well as refuse it, so the result - not the candidate - is
            // what gets stored, exactly as in register().
            ServiceInstance candidate = entry.instance().toBuilder()
                .metadata(merged)
                .lastUpdatedTimestamp(now)
                .actionType(ActionType.MODIFIED)
                .build();
            ServiceInstance accepted = candidate;
            for (RegistrationInterceptor interceptor : interceptors) {
                accepted = interceptor.intercept(accepted);
            }
            requireMetadataWithinLimit("metadata update", app, accepted);

            instances.put(instanceId, new Entry(accepted, entry.lease(), entry.kind()));
            recordChange(now, app, instanceId, true);
            // Published so the change is replicated to peers and surfaced to listeners; without it a metadata
            // update (gatewayUrl, serviceUrl) stayed node-local while the client believed it was applied.
            publish(new RegistryEvent.MetadataChanged(app, instanceId, false, entry.kind()));
            return true;
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Eviction
    // ---------------------------------------------------------------------------------------------------------

    @Override
    public boolean evictionAllowed() {
        return selfPreservation.evictionAllowed(expectedClientsSendingRenews, renewals.lastCount(clock.getAsLong()));
    }

    @Override
    public int evict(long additionalLeaseMs) {
        if (!evictionAllowed()) {
            return 0;
        }
        long now = clock.getAsLong();

        List<Entry> expired = new ArrayList<>();
        for (Map<String, Entry> instances : registry.values()) {
            for (Entry entry : instances.values()) {
                if (entry.lease().expired(now, additionalLeaseMs)) {
                    expired.add(entry);
                }
            }
        }
        if (expired.isEmpty()) {
            return 0;
        }

        int limit = selfPreservation.evictionLimit(size());
        int toEvict = Math.min(expired.size(), limit);
        if (toEvict <= 0) {
            return 0;
        }

        // Evict in random order. Iterating the map in order would empty one application entirely before touching
        // the next, so a partial eviction would take out a whole service rather than thinning several - this
        // spreads the damage while the eviction limit holds the rest back.
        Random random = new Random(now);
        int evicted = 0;
        for (int i = 0; i < toEvict; i++) {
            int next = i + random.nextInt(expired.size() - i);
            Entry chosen = expired.get(next);
            expired.set(next, expired.get(i));
            expired.set(i, chosen);
            if (internalCancel(chosen.instance().appName(), chosen.instance().instanceId(), false, chosen, false)) {
                evicted++;
            }
        }
        return evicted;
    }

    // ---------------------------------------------------------------------------------------------------------
    // Reads
    // ---------------------------------------------------------------------------------------------------------

    @Override
    public long version() {
        return version.get();
    }

    @Override
    public boolean adoptVersion(long incoming) {
        // A peer's version is a Lamport timestamp: take the max, never move backwards, so re-delivered or
        // out-of-order replication items cannot duplicate or roll back the counter.
        long local = version.get();
        if (incoming <= local) {
            return true;
        }
        if (incoming > MAX_ADOPTABLE_VERSION) {
            // DEBUG, not WARN: the replication endpoint reports the refusal once with the identifiers of the
            // item it came from, and one refused version must produce one WARN line in the process, not two.
            if (versionRefusalLogged.compareAndSet(false, true)) {
                log.debug("Ignoring a replicated registry version {}: above the ceiling {} (local version {})",
                    incoming, MAX_ADOPTABLE_VERSION, local);
            }
            return false;
        }
        version.accumulateAndGet(incoming, Math::max);
        return true;
    }

    @Override
    public Applications applications() {
        List<Application> apps = new ArrayList<>();
        // Sorted so that repeated reads of an unchanged registry produce identical bytes, which is what makes
        // apps__hashcode and client-side caching behave predictably.
        Map<String, Map<String, Entry>> sorted = new TreeMap<>(registry);
        for (Map.Entry<String, Map<String, Entry>> app : sorted.entrySet()) {
            List<ServiceInstance> instances = new ArrayList<>();
            new TreeMap<>(app.getValue()).values().forEach(entry -> instances.add(entry.instance()));
            if (!instances.isEmpty()) {
                apps.add(new Application(app.getKey(), instances));
            }
        }
        return new Applications(apps, version.get(), Applications.computeHashCode(apps));
    }

    @Override
    public Applications delta() {
        long now = clock.getAsLong();
        Map<String, List<ServiceInstance>> byApp = new LinkedHashMap<>();

        synchronized (recentChanges) {
            pruneExpiredChanges(now);
            for (Change change : recentChanges.values()) {
                if (now - change.at() > config.deltaRetentionMs()) {
                    // Reachable only when the wall clock stepped backwards between two writes: insertion order
                    // is then no longer time order and the head-first expiry stopped at a change that is still
                    // live. Skipping it here keeps the delta window exact until the head expiry reaches it.
                    continue;
                }
                Entry entry = lookup(change.appName(), change.instanceId());
                ServiceInstance instance = entry != null
                    ? entry.instance()
                    // Gone from the registry, so the change was a removal: report it as DELETED so clients drop it
                    // rather than silently keeping a stale entry until their next full fetch.
                    : ServiceInstance.builder()
                        .instanceId(change.instanceId())
                        .appName(change.appName())
                        .actionType(ActionType.DELETED)
                        .status(InstanceStatus.DOWN)
                        .lastUpdatedTimestamp(change.at())
                        .build();
                byApp.computeIfAbsent(change.appName(), name -> new ArrayList<>()).add(instance);
            }
        }

        List<Application> apps = new ArrayList<>();
        byApp.forEach((name, instances) -> apps.add(new Application(name, instances)));
        // The hashcode describes the whole registry, not the delta - it is how a client checks whether applying
        // the delta left it consistent, so it must be computed from the full set.
        return new Applications(apps, version.get(), applications().appsHashCode());
    }

    @Override
    public Optional<Application> application(String appName) {
        Map<String, Entry> instances = registry.get(key(appName));
        if (instances == null || instances.isEmpty()) {
            return Optional.empty();
        }
        List<ServiceInstance> list = new ArrayList<>();
        new TreeMap<>(instances).values().forEach(entry -> list.add(entry.instance()));
        return Optional.of(new Application(key(appName), list));
    }

    @Override
    public Optional<ServiceInstance> instance(String appName, String instanceId) {
        return Optional.ofNullable(lookup(appName, instanceId)).map(Entry::instance);
    }

    @Override
    public List<ServiceInstance> byVipAddress(String vipAddress) {
        return matching(vipAddress, ServiceInstance::vipAddress);
    }

    @Override
    public List<ServiceInstance> bySecureVipAddress(String secureVipAddress) {
        return matching(secureVipAddress, ServiceInstance::secureVipAddress);
    }

    private List<ServiceInstance> matching(String address, java.util.function.Function<ServiceInstance, String> get) {
        if (address == null) {
            return List.of();
        }
        List<ServiceInstance> found = new ArrayList<>();
        for (Application application : applications().applications()) {
            for (ServiceInstance instance : application.instances()) {
                if (address.equalsIgnoreCase(get.apply(instance))) {
                    found.add(instance);
                }
            }
        }
        return found;
    }

    @Override
    public int size() {
        int total = 0;
        for (Map<String, Entry> instances : registry.values()) {
            total += instances.size();
        }
        return total;
    }

    // ---------------------------------------------------------------------------------------------------------
    // Lifecycle
    // ---------------------------------------------------------------------------------------------------------

    @Override
    public void openForTraffic(int expectedClients) {
        synchronized (lock) {
            // Registrations may already have arrived before ApplicationReadyEvent.
            this.expectedClientsSendingRenews = Math.max(expectedClientsSendingRenews, expectedClients);
            this.openForTraffic = true;
        }
        publish(new RegistryEvent.RegistryAvailable());
    }

    public boolean isOpenForTraffic() {
        return openForTraffic;
    }

    /** Exposed for the health endpoint and for the self-preservation tests. */
    public int expectedClientsSendingRenews() {
        return expectedClientsSendingRenews;
    }

    public long renewalsInLastMinute() {
        return renewals.lastCount(clock.getAsLong());
    }

    public int renewalThresholdPerMinute() {
        return selfPreservation.renewalThresholdPerMinute(expectedClientsSendingRenews);
    }

    @Override
    public void addListener(RegistryListener listener) {
        listeners.add(listener);
    }

    // ---------------------------------------------------------------------------------------------------------
    // Internals
    // ---------------------------------------------------------------------------------------------------------

    private Entry lookup(String appName, String instanceId) {
        Map<String, Entry> instances = registry.get(key(appName));
        return instances == null ? null : instances.get(instanceId);
    }

    /**
     * appName is upper-cased on the wire by the Java enabler, so the registry keys on the upper-case form.
     * {@code Locale.ROOT} rather than the default locale: under a Turkish locale {@code "discovery".toUpperCase()}
     * is {@code "DİSCOVERY"} (dotted capital I), which matches neither the stored key nor any lookup.
     */
    private static String key(String appName) {
        return appName == null ? "" : appName.toUpperCase(java.util.Locale.ROOT);
    }

    /**
     * Refuses a registration that would exceed a configured registry limit (R-7).
     * <p>
     * Caller holds {@link #lock} and nothing has been stored yet, so the exception leaves the registry, the
     * renewal counters, the status overrides and the delta unchanged. The instance limit counts the instances the
     * application already holds, so an existing instance id can always be re-registered and updated; only a new
     * id when the application is at its limit is refused. The metadata limit applies to every registration,
     * because every registration stores its metadata.
     */
    private void requireWithinLimits(String appName, Map<String, Entry> instances, Entry existing,
                                     ServiceInstance incoming, String operation) {
        if (existing == null && instances != null && instances.size() >= config.maxInstancesPerApp()) {
            throw refuse(operation, appName, "the application already holds the maximum of "
                + config.maxInstancesPerApp() + " instances (apiml.registry.maxInstancesPerApp)");
        }
        requireMetadataWithinLimit(operation, appName, incoming);
    }

    /**
     * Refuses a write whose resulting metadata map exceeds the configured entry limit (R-7). Caller holds
     * {@link #lock} and has not stored anything yet.
     */
    private void requireMetadataWithinLimit(String operation, String appName, ServiceInstance candidate) {
        int entries = metadataEntries(candidate);
        if (entries > config.maxMetadataEntries()) {
            throw refuse(operation, appName, "the instance declares " + entries
                + " metadata entries, more than the maximum of " + config.maxMetadataEntries()
                + " (apiml.registry.maxMetadataEntries)");
        }
    }

    private RegistryCapacityExceededException refuse(String operation, String appName, String reason) {
        log.warn("Refused a registry {} for application '{}': {}", operation, sanitize(appName), reason);
        return new RegistryCapacityExceededException(reason);
    }

    private static int metadataEntries(ServiceInstance instance) {
        Map<String, String> metadata = instance.metadata();
        return metadata == null ? 0 : metadata.size();
    }

    /** Strips line breaks from a caller-supplied identifier before it reaches a log line (CWE-117). */
    private static String sanitize(String value) {
        return value == null ? "" : value.replace('\r', '_').replace('\n', '_');
    }

    /**
     * Records a change for the delta view, and advances the version for a change this node originated.
     * <p>
     * A change that arrived from a peer already carries the origin's version; bumping the counter again on
     * receipt would make the same converged state report a different version on each node (the origin counts
     * every write it made, while a peer sees the re-registrations the replication queue de-duplicated as a
     * single item), so the startup check comparing the version across Discovery nodes could never pass.
     */
    private void recordChange(long now, String appName, String instanceId, boolean local) {
        if (local) {
            version.incrementAndGet();
        }
        ChangeKey key = new ChangeKey(appName, instanceId);
        synchronized (recentChanges) {
            pruneExpiredChanges(now);
            // Remove before put: a repeated change of the same instance moves to the tail, where a fresh change
            // belongs, and the entry of the same instance id under another application is a separate key.
            recentChanges.remove(key);
            recentChanges.put(key, new Change(now, appName, instanceId));
        }
    }

    /**
     * Drops the changes that have left the retention window from the head of the insertion-ordered queue.
     * <p>
     * O(1) per write: a write only pays for the changes that actually expire, instead of scanning every change
     * currently in the window on every write. The caller holds the {@code recentChanges} monitor.
     */
    private void pruneExpiredChanges(long now) {
        Iterator<Map.Entry<ChangeKey, Change>> entries = recentChanges.entrySet().iterator();
        while (entries.hasNext()) {
            if (now - entries.next().getValue().at() <= config.deltaRetentionMs()) {
                return;
            }
            entries.remove();
        }
    }

    /**
     * Notifies every listener of a state change.
     * <p>
     * A throwing listener is logged and skipped rather than propagated. Every caller runs this while holding
     * {@link #lock} after the state has already changed, so letting the exception out reported a 500 for a write
     * that had been applied - and skipped every listener after the one that threw, including replication.
     */
    private void publish(RegistryEvent event) {
        for (RegistryListener listener : listeners) {
            try {
                listener.onRegistryEvent(event);
            } catch (RuntimeException e) {
                log.warn("A registry listener {} failed to handle {}: {}", listener.getClass().getName(),
                    event.getClass().getSimpleName(), e.getMessage(), e);
            }
        }
    }

}
