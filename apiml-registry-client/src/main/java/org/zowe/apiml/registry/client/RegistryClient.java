/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.registry.client;

import org.zowe.apiml.registry.model.Applications;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.ServiceInstance;

import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A service's client for the registry: keeps a cached view current, and keeps its own registration alive.
 * <p>
 * Replaces {@code com.netflix.discovery.DiscoveryClient} for APIML's own services. It is deliberately passive -
 * it owns no threads. {@link #refresh()} and {@link #heartbeat()} are called by whatever scheduler the host
 * application already has, which keeps the class testable with an injected clock and stops it starting daemon
 * threads inside a Spring context that is about to be torn down. Eureka's client spawned several, and shutting
 * them down cleanly in tests was a recurring problem.
 */
@Slf4j
public final class RegistryClient {

    private final RegistryTransport transport;
    private final RegistryCache cache = new RegistryCache();
    private final List<RegistryClientListener> listeners = new CopyOnWriteArrayList<>();

    /**
     * This service's own registration, if it registers itself. Kept current: {@link #updateStatus} replaces it
     * so a re-registration after a lost lease carries the status the service last advertised, not the initial
     * STARTING one.
     */
    private final AtomicReference<ServiceInstance> self = new AtomicReference<>();

    private final AtomicBoolean registered = new AtomicBoolean(false);
    private final AtomicLong consecutiveFetchFailures = new AtomicLong();
    private volatile boolean deltaSupported = true;

    public RegistryClient(RegistryTransport transport) {
        this(transport, null);
    }

    public RegistryClient(RegistryTransport transport, ServiceInstance self) {
        this.transport = transport;
        this.self.set(self);
    }

    public RegistryCache cache() {
        return cache;
    }

    public void addListener(RegistryClientListener listener) {
        listeners.add(listener);
    }

    public boolean registered() {
        return registered.get();
    }

    /** This service's own registration, or null when the client only reads the registry. */
    public ServiceInstance self() {
        return self.get();
    }

    public long consecutiveFetchFailures() {
        return consecutiveFetchFailures.get();
    }

    // ---------------------------------------------------------------------------------------------------------
    // Reads
    // ---------------------------------------------------------------------------------------------------------

    /**
     * Brings the cached view up to date.
     * <p>
     * Prefers a delta, falls back to a full fetch when the transport has none or when the delta leaves the view
     * inconsistent with the registry's declared hash code. That fallback is not defensive padding: applying a
     * delta to a stale base silently produces a routing table that disagrees with the registry, and the symptom
     * is traffic sent to an instance that no longer exists.
     *
     * @return true when the view changed
     */
    public boolean refresh() {
        if (deltaSupported) {
            Applications delta = null;
            try {
                delta = transport.fetchDelta();
            } catch (RegistryTransport.RegistryTransportException e) {
                // A delta that cannot be fetched must not abandon the refresh. The full fetch below is the way
                // out, and reaching the catch at the end instead would leave a client whose registry rejects or
                // fails the delta with a permanently empty view - while its own registration carries on working,
                // so it looks like a registry problem rather than a client one.
                deltaSupported = false;
            }
            if (delta == null) {
                // The transport has no delta to offer. Both cases give up on deltas rather than retrying one the
                // registry cannot serve, which would keep the view stale on every refresh.
                deltaSupported = false;
            } else if (cache.applyDelta(delta)) {
                consecutiveFetchFailures.set(0);
                notifyListeners();
                return true;
            }
            // Either the delta left us inconsistent, or there was none: fall through to a full fetch rather than
            // serve a divergent view.
        }
        try {
            cache.replace(transport.fetchApplications());
            consecutiveFetchFailures.set(0);
            notifyListeners();
            return true;
        } catch (RegistryTransport.RegistryTransportException e) {
            // The last known view is kept on purpose. A registry that cannot be reached is not the same as a
            // registry that is empty, and discarding the cache here would stop the Gateway routing to services
            // that are perfectly healthy.
            consecutiveFetchFailures.incrementAndGet();
            return false;
        }
    }

    public Optional<ServiceInstance> instance(String appName, String instanceId) {
        return cache.application(appName)
            .flatMap(application -> application.instances().stream()
                .filter(candidate -> instanceId.equals(candidate.instanceId()))
                .findFirst());
    }

    // ---------------------------------------------------------------------------------------------------------
    // Self-registration
    // ---------------------------------------------------------------------------------------------------------

    /** Registers this service. No-op when the client was built without a self instance. */
    public boolean register() {
        if (self.get() == null) {
            log.debug("Not registering: this client was built without a self instance, so it is read-only.");
            return false;
        }
        try {
            transport.register(self.get());
            registered.set(true);
            return true;
        } catch (RegistryTransport.RegistryTransportException e) {
            // Logged, deliberately. Swallowing this made two very different failures - a registry that rejects the
            // registration and a client that never even sent one - look identical from the outside: the caller only
            // sees "false", the service silently never appears in any routing table, and the only evidence is a
            // service that is up and missing. The status and the path are in the message.
            log.debug("The registry rejected this service's registration: {}", e.getMessage());
            registered.set(false);
            return false;
        }
    }

    /**
     * Renews this service's lease, re-registering if the registry has forgotten it.
     * <p>
     * The re-registration is the important part. A registry that restarts comes back empty, and a client that
     * only ever renews would keep receiving "not found" and never reappear - present in its own mind and absent
     * from every routing table.
     *
     * @return true when the lease is current afterwards
     */
    public boolean heartbeat() {
        ServiceInstance current = self.get();
        if (current == null) {
            log.debug("Not renewing: this client was built without a self instance, so it has no lease to renew.");
            return false;
        }
        try {
            if (transport.renew(current.appName(), current.instanceId())) {
                registered.set(true);
                return true;
            }
            return register();
        } catch (RegistryTransport.RegistryTransportException e) {
            log.debug("The registry rejected this service's lease renewal: {}", e.getMessage());
            registered.set(false);
            return false;
        }
    }

    /**
     * Changes the status this service is registered under.
     * <p>
     * Used to advertise {@code UP} once the application reports healthy, and {@code DOWN} if it stops being
     * healthy while still running - which is the difference between a service that is quietly broken and one
     * that has been taken out of the routing table.
     * <p>
     * The status is conveyed by re-registering, not by calling the registry's status endpoint. That endpoint
     * sets {@code overriddenStatus}, which is an operator override: it outranks the instance's own status and
     * is only cleared explicitly, so using it for a health change made a transient {@code DOWN} permanent. A
     * service that had recovered was still served as {@code DOWN} - the Gateway doing exactly that broke
     * authentication for every service behind it, because the Discovery Service could no longer log in through
     * it. Re-registering is also how the Eureka client advertised a health-driven status change.
     *
     * @return true when the registry accepted the change
     */
    public boolean updateStatus(InstanceStatus status) {
        ServiceInstance current = self.get();
        if (current == null) {
            return false;
        }
        long now = System.currentTimeMillis();
        ServiceInstance updated = current.toBuilder()
            .status(status)
            .lastUpdatedTimestamp(now)
            .lastDirtyTimestamp(now)
            .build();
        try {
            transport.register(updated);
            // Kept, not just sent: the lifecycle promotes the service once and does not re-promote on every
            // heartbeat, so a re-registration built from the old self re-advertised STARTING after the registry
            // forgot the instance, and discovery clients hid it until health flapped.
            self.set(updated);
            registered.set(true);
            return true;
        } catch (RegistryTransport.RegistryTransportException e) {
            registered.set(false);
            return false;
        }
    }

    public void unregister() {
        ServiceInstance current = self.get();
        if (current == null) {
            return;
        }
        try {
            transport.cancel(current.appName(), current.instanceId());
        } catch (RegistryTransport.RegistryTransportException e) {
            // Shutting down; a peer that never hears the cancel will expire the lease on its own.
        } finally {
            registered.set(false);
        }
    }

    private void notifyListeners() {
        for (RegistryClientListener listener : listeners) {
            listener.onRegistryRefreshed(cache);
        }
    }

}
