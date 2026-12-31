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

import org.zowe.apiml.registry.model.Application;
import org.zowe.apiml.registry.model.Applications;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.ServiceInstance;
import org.zowe.apiml.registry.spi.RegistryCaller;

import java.util.List;
import java.util.Optional;

/**
 * The service registry.
 * <p>
 * Intentionally free of Spring, servlet and reactive types: the standalone Discovery Service is a servlet
 * application and the V4 modulith is WebFlux, and both have to sit on top of this. It is also free of static
 * accessors - the Eureka-based implementation reached the registry through
 * {@code EurekaServerContextHolder.getInstance()}, a global singleton that made the modulith's wiring awkward and
 * the behaviour hard to test. Callers get this injected.
 */
public interface ServiceRegistry extends RegistryView {

    /**
     * Add or replace an instance.
     *
     * @param instance the instance to store
     * @param kind     how it was registered; decides lease permanence and renew-threshold accounting
     */
    void register(ServiceInstance instance, RegistrationKind kind);

    /**
     * Add or replace an instance on behalf of an authenticated caller.
     * <p>
     * Every client-facing write goes through a caller-aware overload; the {@link RegistryCaller} is what the
     * interceptors' {@link org.zowe.apiml.registry.spi.RegistrationInterceptor#authorize} hook decides ownership
     * on. A client registration ({@link RegistrationKind#DYNAMIC}) from a caller the ownership policy refuses
     * throws {@link RegistryAccessDeniedException} before anything is stored.
     */
    void register(ServiceInstance instance, RegistrationKind kind, RegistryCaller caller);

    /** Record a heartbeat. Missing instances and UNKNOWN status require the client to re-register. */
    boolean renew(String appName, String instanceId, boolean fromPeer);

    /** Record a heartbeat on behalf of an authenticated caller; see {@link #register(ServiceInstance, RegistrationKind, RegistryCaller)}. */
    boolean renew(String appName, String instanceId, boolean fromPeer, RegistryCaller caller);

    /**
     * Remove an instance. Returns false when it was not there.
     * <p>
     * A permanent entry - a core service, a static definition or the Discovery Service's own registration -
     * is acknowledged and left in place: a client or a peer cannot remove a definition that does not expire.
     * The node that owns the definition removes it through {@link #removeOwned}.
     */
    boolean cancel(String appName, String instanceId, boolean fromPeer);

    /** Remove an instance on behalf of an authenticated caller; see {@link #register(ServiceInstance, RegistrationKind, RegistryCaller)}. */
    boolean cancel(String appName, String instanceId, boolean fromPeer, RegistryCaller caller);

    /**
     * Remove an instance regardless of its lease, for the node that owns the definition - the static
     * definition service dropping an instance that is no longer defined in its YAML.
     *
     * @return false when the instance was not there
     */
    boolean removeOwned(String appName, String instanceId);

    /**
     * Set an operator status override. A permanent entry is acknowledged and left unchanged.
     */
    default boolean overrideStatus(String appName, String instanceId, InstanceStatus status, boolean fromPeer) {
        return overrideStatus(appName, instanceId, status, null, fromPeer);
    }

    /**
     * Set an operator status override, as {@code PUT /eureka/apps/{app}/{id}/status?value=...&lastDirtyTimestamp=...}
     * and a replicated {@code StatusUpdate} item carry it.
     * <p>
     * Eureka's {@code statusUpdate} renews the instance's lease and, when the supplied timestamp is newer than the
     * stored one, records it as the instance's {@code lastDirtyTimestamp} - so a registration or heartbeat that
     * was already in flight with the older timestamp cannot win over the status decided here.
     *
     * @param lastDirtyTimestamp the timestamp supplied with the request, or null when none was
     */
    boolean overrideStatus(String appName, String instanceId, InstanceStatus status, Long lastDirtyTimestamp,
                           boolean fromPeer);

    /** Set an operator status override on behalf of an authenticated caller; see {@link #register(ServiceInstance, RegistrationKind, RegistryCaller)}. */
    boolean overrideStatus(String appName, String instanceId, InstanceStatus status, Long lastDirtyTimestamp,
                           boolean fromPeer, RegistryCaller caller);

    /**
     * Clear an override. A null replacement leaves the instance UNKNOWN until it reports again. A permanent
     * entry is acknowledged and left unchanged.
     */
    boolean clearStatusOverride(String appName, String instanceId, InstanceStatus revertTo, boolean fromPeer);

    /** Clear an operator status override on behalf of an authenticated caller; see {@link #register(ServiceInstance, RegistrationKind, RegistryCaller)}. */
    boolean clearStatusOverride(String appName, String instanceId, InstanceStatus revertTo, boolean fromPeer,
                                RegistryCaller caller);

    /**
     * Merge metadata into a registered instance, as used by PUT /eureka/apps/{app}/{id}/metadata. A permanent
     * entry is acknowledged and left unchanged.
     * <p>
     * Unlike a registration, a metadata update is not allowed to set or change a security-relevant key - see
     * {@link org.zowe.apiml.registry.policy.MetadataUpdatePolicy}. Such an update throws
     * {@link RestrictedMetadataException} and leaves the registry unchanged, in every ownership mode.
     */
    boolean updateMetadata(String appName, String instanceId, java.util.Map<String, String> metadata);

    /** Merge metadata into a registered instance on behalf of an authenticated caller; see {@link #updateMetadata(String, String, java.util.Map)}. */
    boolean updateMetadata(String appName, String instanceId, java.util.Map<String, String> metadata,
                           RegistryCaller caller);

    /**
     * Authorise a peer-replication batch before any item of it is applied.
     * <p>
     * A replication batch writes with the peer semantics (no per-service ownership check), so the ownership
     * policy restricts who may submit one in {@code enforce} mode. Refusing throws
     * {@link RegistryReplicationDeniedException} and leaves the registry untouched.
     */
    void authorizeReplication(RegistryCaller caller);

    /** The whole registry. */
    Applications applications();

    /**
     * The registry's current version: a logical clock that advances on every local mutation and adopts the
     * highest version seen from a peer, so nodes converge on the same value once replication has delivered
     * their changes.
     */
    long version();

    /**
     * Adopt a version stamped by a peer on a replicated change. Never moves the local version backwards.
     * <p>
     * A version implausibly far ahead of the local one (beyond the registry's adoption window) is refused: the
     * counter is shared by every node through this method, so one peer must not be able to pin it or drive it
     * into overflow.
     *
     * @return false when the incoming version was refused as out of the window
     */
    boolean adoptVersion(long version);

    /** Instances changed within the delta retention window. */
    Applications delta();

    Optional<Application> application(String appName);

    @Override
    default List<String> serviceIds() {
        return applications().applications().stream()
            .map(Application::name)
            .map(name -> name.toLowerCase(java.util.Locale.ROOT))
            .toList();
    }

    @Override
    default List<ServiceInstance> instances(String serviceId) {
        return application(serviceId)
            .map(Application::instances)
            .orElseGet(List::of);
    }

    Optional<ServiceInstance> instance(String appName, String instanceId);

    /** Every instance advertising the given VIP address, in registration order. */
    java.util.List<ServiceInstance> byVipAddress(String vipAddress);

    java.util.List<ServiceInstance> bySecureVipAddress(String secureVipAddress);

    /**
     * Expire lapsed leases.
     *
     * @param additionalLeaseMs slack added to every lease, to absorb GC pauses and clock drift
     * @return how many instances were evicted
     */
    int evict(long additionalLeaseMs);

    /** Whether eviction is currently permitted, i.e. self-preservation is not holding it back. */
    boolean evictionAllowed();

    int size();

    void addListener(RegistryListener listener);

    /** Marks the registry open for traffic and publishes {@link RegistryEvent.RegistryAvailable}. */
    void openForTraffic(int expectedClientsSendingRenews);

}
