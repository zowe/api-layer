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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.registry.InMemoryServiceRegistry;
import org.zowe.apiml.registry.RegistrationKind;
import org.zowe.apiml.registry.RegistrySettings;
import org.zowe.apiml.registry.ServiceRegistry;
import org.zowe.apiml.registry.model.ActionType;
import org.zowe.apiml.registry.model.Application;
import org.zowe.apiml.registry.model.Applications;
import org.zowe.apiml.registry.model.DiscoveryMetadata;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The client's cache, delta folding and self-registration.
 * <p>
 * The delta-divergence path is the one to get right: applying a delta to a stale base produces a routing table
 * that quietly disagrees with the registry, and the symptom is traffic sent to an instance that no longer exists.
 */
class RegistryClientTest {

    private static final long NOW = 1_700_000_000_000L;

    /** Records calls and answers whatever the test sets up. */
    private static final class StubTransport implements RegistryTransport {

        Applications full = new Applications(List.of(), 1L, "");
        Applications delta;
        boolean failFetch;
        boolean failDelta;
        boolean failRegister;
        boolean failRenew;
        boolean failCancel;
        boolean renewFound = true;
        final List<String> calls = new ArrayList<>();
        final List<ServiceInstance> registrations = new ArrayList<>();

        @Override
        public Applications fetchApplications() throws RegistryTransportException {
            calls.add("fetchApplications");
            if (failFetch) {
                throw new RegistryTransportException("unreachable");
            }
            return full;
        }

        @Override
        public Applications fetchDelta() throws RegistryTransportException {
            calls.add("fetchDelta");
            if (failFetch || failDelta) {
                throw new RegistryTransportException("unreachable");
            }
            return delta;
        }

        @Override
        public void register(ServiceInstance instance) throws RegistryTransportException {
            calls.add("register");
            if (failRegister) {
                throw new RegistryTransportException("Discovery Service answered 500 for apps/" + instance.appName());
            }
            registrations.add(instance);
        }

        @Override
        public boolean renew(String appName, String instanceId) throws RegistryTransportException {
            calls.add("renew");
            if (failRenew) {
                throw new RegistryTransportException("Discovery Service is unreachable");
            }
            return renewFound;
        }

        @Override
        public void cancel(String appName, String instanceId) throws RegistryTransportException {
            calls.add("cancel");
            if (failCancel) {
                throw new RegistryTransportException("Discovery Service is unreachable");
            }
        }
    }

    private StubTransport transport;
    private RegistryClient client;

    @BeforeEach
    void setUp() {
        transport = new StubTransport();
        client = new RegistryClient(transport);
    }

    private static ServiceInstance instance(String service, int port, InstanceStatus status) {
        return ServiceInstance.builder()
            .instanceId("localhost:" + service + ":" + port)
            .appName(service)
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .securePort(port, true)
            .vipAddress(service)
            .status(status)
            .lease(Lease.renewable(30, 90, NOW))
            .build();
    }

    private static Applications snapshot(List<ServiceInstance> instances, Long version) {
        List<Application> apps = new ArrayList<>();
        instances.forEach(instance -> apps.add(new Application(instance.appName(), List.of(instance))));
        return new Applications(apps, version, Applications.computeHashCode(apps));
    }

    // -----------------------------------------------------------------------------------------------------
    // Fetching
    // -----------------------------------------------------------------------------------------------------

    @Test
    void aFullFetchReplacesTheView() {
        transport.full = snapshot(List.of(instance("gateway", 10010, InstanceStatus.UP)), 1L);
        transport.delta = null;

        assertTrue(client.refresh());
        assertEquals(1, client.cache().size());
        assertEquals(1, client.cache().upInstances("GATEWAY").size());
    }

    @Test
    void anInstanceIsLookedUpByApplicationAndInstanceId() {
        var gateway = instance("gateway", 10010, InstanceStatus.UP);
        transport.full = snapshot(List.of(gateway), 1L);
        transport.delta = null;
        client.refresh();

        assertEquals("GATEWAY", client.instance("GATEWAY", gateway.instanceId()).orElseThrow().appName());
        assertTrue(client.instance("GATEWAY", "localhost:gateway:9999").isEmpty(),
            "an unknown instance id must not resolve to another instance of the same application");
        assertTrue(client.instance("NOPE", gateway.instanceId()).isEmpty());
    }

    @Test
    void springInstancesCarryTheHomePageUrlAndTheClientDescribesItself() {
        var gateway = instance("gateway", 10010, InstanceStatus.UP).toBuilder()
            .homePageUrl("https://localhost:10010/")
            .build();
        var springInstance = CachedRegistryDiscoveryClient.toSpringInstance(gateway);

        assertEquals("https://localhost:10010/", springInstance.getMetadata().get(DiscoveryMetadata.HOME_PAGE_URL));
        assertEquals("APIML registry client", new CachedRegistryDiscoveryClient(client).description());

        var withoutHomePage = CachedRegistryDiscoveryClient.toSpringInstance(
            instance("gateway", 10010, InstanceStatus.UP));
        assertFalse(withoutHomePage.getMetadata().containsKey(DiscoveryMetadata.HOME_PAGE_URL));
    }

    @Test
    @DisplayName("a transport with no delta support stops being asked for one")
    void stopsAskingForDeltasWhenUnsupported() {
        transport.delta = null;
        transport.full = snapshot(List.of(instance("gateway", 10010, InstanceStatus.UP)), 1L);

        client.refresh();
        client.refresh();

        assertEquals(1, transport.calls.stream().filter("fetchDelta"::equals).count(),
            "the transport should only be asked once");
    }

    @Test
    @DisplayName("an unreachable registry keeps the last known view rather than emptying it")
    void keepsTheLastViewWhenTheRegistryIsUnreachable() {
        transport.full = snapshot(List.of(instance("gateway", 10010, InstanceStatus.UP)), 1L);
        transport.delta = null;
        client.refresh();
        assertEquals(1, client.cache().size());

        transport.failFetch = true;
        assertFalse(client.refresh());

        assertEquals(1, client.cache().size(),
            "a registry that cannot be reached is not a registry that is empty - discarding the cache here would "
                + "stop the Gateway routing to healthy services");
        assertEquals(1, client.consecutiveFetchFailures());
    }

    // -----------------------------------------------------------------------------------------------------
    // Deltas
    // -----------------------------------------------------------------------------------------------------

    @Nested
    class Deltas {

        @Test
        void addsAnInstanceFromADelta() {
            var gateway = instance("gateway", 10010, InstanceStatus.UP);
            // Seeded directly rather than by a full fetch: a fetchDelta() of null is how a transport declares it
            // has no deltas at all, and it latches. Using it to set up a delta test would disable the very path
            // under test.
            client.cache().replace(snapshot(List.of(gateway), 1L));

            var catalog = instance("apicatalog", 10014, InstanceStatus.UP).toBuilder()
                .actionType(ActionType.ADDED).build();
            var merged = List.of(new Application("GATEWAY", List.of(gateway)),
                new Application("APICATALOG", List.of(catalog)));
            transport.delta = new Applications(List.of(new Application("APICATALOG", List.of(catalog))), 2L,
                Applications.computeHashCode(merged));

            assertTrue(client.refresh());
            assertEquals(2, client.cache().size());
            assertEquals(1, client.cache().upInstances("APICATALOG").size());
        }

        @Test
        void removesAnInstanceMarkedDeleted() {
            var gateway = instance("gateway", 10010, InstanceStatus.UP);
            var catalog = instance("apicatalog", 10014, InstanceStatus.UP);
            var seeded = List.of(new Application("GATEWAY", List.of(gateway)),
                new Application("APICATALOG", List.of(catalog)));
            client.cache().replace(new Applications(seeded, 1L, Applications.computeHashCode(seeded)));
            assertEquals(2, client.cache().size());

            var removed = catalog.toBuilder().actionType(ActionType.DELETED).build();
            transport.delta = new Applications(
                List.of(new Application("APICATALOG", List.of(removed))), 2L,
                Applications.computeHashCode(List.of(new Application("GATEWAY", List.of(gateway)))));

            client.refresh();
            assertEquals(1, client.cache().size());
            assertTrue(client.cache().upInstances("APICATALOG").isEmpty());
        }

        @Test
        @DisplayName("a delta that leaves the view inconsistent triggers a full fetch instead")
        void divergentDeltaFallsBackToAFullFetch() {
            transport.full = snapshot(List.of(instance("gateway", 10010, InstanceStatus.UP)), 5L);
            client.cache().replace(transport.full);
            // A delta whose declared hash code cannot match what folding it produces - the registry and this
            // client disagree, so serving the folded result would mean routing on a wrong table.
            transport.delta = new Applications(
                List.of(new Application("GHOST", List.of(
                    instance("ghost", 1, InstanceStatus.UP).toBuilder().actionType(ActionType.ADDED).build()))),
                6L, "THIS_WILL_NOT_MATCH_");

            client.refresh();

            assertTrue(transport.calls.contains("fetchApplications"),
                "the client must fall back to a full fetch rather than serve a divergent view");
            assertEquals(1, client.cache().size());
            assertTrue(client.cache().upInstances("GHOST").isEmpty());
        }

        @Test
        void notifiesListenersOnEveryRefreshThatChangesTheView() {
            var seen = new ArrayList<Integer>();
            client.addListener(cache -> seen.add(cache.size()));

            transport.full = snapshot(List.of(instance("gateway", 10010, InstanceStatus.UP)), 1L);
            transport.delta = null;
            client.refresh();

            assertEquals(List.of(1), seen);
        }

        @Test
        @DisplayName("a delta the registry will not serve still leaves the view populated")
        void fallsBackToAFullFetchWhenTheDeltaRequestFails() {
            // A registry that rejects or fails /apps/delta used to end the refresh here. The client kept its
            // registration working while its own view stayed empty, so every service it looked for appeared to
            // be missing - which is what a Gateway reports as DOWN.
            transport.failDelta = true;
            transport.full = snapshot(List.of(instance("discovery", 10011, InstanceStatus.UP)), 1L);

            assertTrue(client.refresh());

            assertTrue(transport.calls.contains("fetchDelta"));
            assertTrue(transport.calls.contains("fetchApplications"),
                "the full fetch is the way out of a failing delta, not a reason to abandon the refresh");
            assertEquals(1, client.cache().size());
            assertEquals(0, client.consecutiveFetchFailures());
            assertFalse(client.cache().upInstances("discovery").isEmpty());
        }

        @Test
        void retriesDeltasAfterATransientFailure() {
            transport.failDelta = true;
            transport.full = snapshot(List.of(instance("discovery", 10011, InstanceStatus.UP)), 1L);
            assertTrue(client.refresh());

            transport.calls.clear();
            transport.failDelta = false;
            transport.delta = new Applications(List.of(), 2L, transport.full.appsHashCode());
            assertTrue(client.refresh());
            assertEquals(List.of("fetchDelta"), transport.calls);
        }

        @Test
        void rebuildsTheCacheOnceAfterAnOutageThenResumesDeltas() {
            transport.failFetch = true;
            assertFalse(client.refresh());

            transport.calls.clear();
            transport.failFetch = false;
            transport.full = snapshot(List.of(instance("discovery", 10011, InstanceStatus.UP)), 1L);
            transport.delta = new Applications(List.of(), 2L, transport.full.appsHashCode());
            assertTrue(client.refresh());
            assertTrue(client.refresh());
            assertEquals(List.of("fetchApplications", "fetchDelta"), transport.calls);
        }
    }

    // -----------------------------------------------------------------------------------------------------
    // Self-registration
    // -----------------------------------------------------------------------------------------------------

    @Nested
    class SelfRegistration {

        @Test
        @DisplayName("a heartbeat the registry does not recognise triggers a re-registration")
        void reRegistersWhenTheRegistryHasForgottenUs() {
            var self = instance("gateway", 10010, InstanceStatus.UP);
            var selfClient = new RegistryClient(transport, self);

            transport.renewFound = false;
            assertTrue(selfClient.heartbeat());

            assertTrue(transport.calls.contains("renew"));
            assertTrue(transport.calls.contains("register"),
                "a registry that restarted comes back empty; a client that only renews would never reappear");
            assertTrue(selfClient.registered());
        }

        @Test
        void aSuccessfulRenewalDoesNotReRegister() {
            var selfClient = new RegistryClient(transport, instance("gateway", 10010, InstanceStatus.UP));
            transport.renewFound = true;

            assertTrue(selfClient.heartbeat());
            assertFalse(transport.calls.contains("register"));
        }

        @Test
        void aClientWithoutASelfInstanceDoesNotRegister() {
            assertFalse(client.register());
            assertFalse(client.heartbeat());
            assertTrue(transport.calls.isEmpty());
        }

        @Test
        @DisplayName("the status advertised by updateStatus survives a re-registration after the registry forgot us")
        void reRegistrationUsesTheAdvertisedStatus() {
            var selfClient = new RegistryClient(transport, instance("gateway", 10010, InstanceStatus.STARTING));

            assertTrue(selfClient.updateStatus(InstanceStatus.UP));
            assertEquals(InstanceStatus.UP, selfClient.self().status(),
                "updateStatus must keep self current, not register a copy and leave self at STARTING");

            transport.registrations.clear();
            transport.renewFound = false;
            assertTrue(selfClient.heartbeat());

            assertEquals(1, transport.registrations.size());
            assertEquals(InstanceStatus.UP, transport.registrations.get(0).status(),
                "re-registering the stale STARTING self hides the instance from discovery clients");
        }

        @Test
        @DisplayName("a registration the registry rejects is reported as false and leaves the client unregistered")
        void reportsAFailedRegistration() {
            var selfClient = new RegistryClient(transport, instance("gateway", 10010, InstanceStatus.UP));
            transport.failRegister = true;

            assertFalse(selfClient.register());
            assertFalse(selfClient.registered());
        }

        @Test
        @DisplayName("a renewal that cannot reach the registry is reported as false and clears the registration flag")
        void reportsAFailedRenewal() {
            var selfClient = new RegistryClient(transport, instance("gateway", 10010, InstanceStatus.UP));
            assertTrue(selfClient.register());
            transport.failRenew = true;

            assertFalse(selfClient.heartbeat());
            assertFalse(selfClient.registered());
        }

        @Test
        @DisplayName("a client without a self instance has no status to update")
        void doesNotUpdateTheStatusWithoutASelfInstance() {
            assertFalse(client.updateStatus(InstanceStatus.UP));
            assertTrue(transport.calls.isEmpty());
        }

        @Test
        @DisplayName("a status the registry refuses leaves the advertised status and the registration flag unchanged")
        void reportsAFailedStatusUpdate() {
            var selfClient = new RegistryClient(transport, instance("gateway", 10010, InstanceStatus.STARTING));
            transport.failRegister = true;

            assertFalse(selfClient.updateStatus(InstanceStatus.UP));
            assertFalse(selfClient.registered());
            assertEquals(InstanceStatus.STARTING, selfClient.self().status());
        }

        @Test
        @DisplayName("a client without a self instance has nothing to unregister")
        void unregisterIsANoOpWithoutASelfInstance() {
            client.unregister();

            assertTrue(transport.calls.isEmpty());
            assertFalse(client.registered());
        }

        @Test
        @DisplayName("a failed cancel still clears the registration flag, since the peer will expire the lease")
        void unregisterClearsTheFlagWhenTheCancelFails() {
            var selfClient = new RegistryClient(transport, instance("gateway", 10010, InstanceStatus.UP));
            assertTrue(selfClient.register());
            transport.failCancel = true;

            selfClient.unregister();

            assertTrue(transport.calls.contains("cancel"));
            assertFalse(selfClient.registered());
        }
    }

    // -----------------------------------------------------------------------------------------------------
    // In-process transport
    // -----------------------------------------------------------------------------------------------------

    /**
     * A transport whose registry is in the same JVM, with no HTTP and no delta support. The module ships only the
     * HTTP transport, so this stands in for the in-process case and shows the client needs nothing from a
     * transport beyond the interface.
     */
    private static final class InProcessTransport implements RegistryTransport {

        private final ServiceRegistry registry;

        private InProcessTransport(ServiceRegistry registry) {
            this.registry = registry;
        }

        @Override
        public Applications fetchApplications() {
            return registry.applications();
        }

        @Override
        public Applications fetchDelta() {
            return null;
        }

        @Override
        public void register(ServiceInstance instance) {
            registry.register(instance, RegistrationKind.DYNAMIC);
        }

        @Override
        public boolean renew(String appName, String instanceId) {
            return registry.renew(appName, instanceId, false);
        }

        @Override
        public void cancel(String appName, String instanceId) {
            registry.cancel(appName, instanceId, false);
        }
    }

    @Nested
    class InProcess {

        @Test
        @DisplayName("a client over an in-process registry reads it directly, with no HTTP and no delta reconciliation")
        void readsTheRegistryInProcess() {
            var registry = new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), () -> NOW);
            registry.register(instance("gateway", 10010, InstanceStatus.UP), RegistrationKind.DYNAMIC);

            var local = new RegistryClient(new InProcessTransport(registry));
            assertTrue(local.refresh());

            assertEquals(1, local.cache().size());
            assertEquals(1, local.cache().upInstances("GATEWAY").size());
        }

        @Test
        void writesGoStraightToTheRegistry() {
            var registry = new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), () -> NOW);
            var self = instance("gateway", 10010, InstanceStatus.UP);
            var local = new RegistryClient(new InProcessTransport(registry), self);

            assertTrue(local.register());
            assertEquals(1, registry.size());
            assertTrue(local.heartbeat());

            local.unregister();
            assertEquals(0, registry.size());
        }

        @Test
        @DisplayName("a service recovers after an override with a newer timestamp than its registration is cleared")
        void recoversAfterATimestampedOverrideIsCleared() {
            var registry = new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), () -> NOW);
            var self = instance("gateway", 10010, InstanceStatus.UP).toBuilder().lastDirtyTimestamp(NOW).build();
            var local = new RegistryClient(new InProcessTransport(registry), self);
            assertTrue(local.register());

            registry.overrideStatus("GATEWAY", self.instanceId(), InstanceStatus.OUT_OF_SERVICE, NOW + 1_000, false);
            registry.clearStatusOverride("GATEWAY", self.instanceId(), null, false);
            assertEquals(InstanceStatus.UNKNOWN,
                registry.instance("GATEWAY", self.instanceId()).orElseThrow().effectiveStatus());

            assertTrue(local.heartbeat());

            var recovered = registry.instance("GATEWAY", self.instanceId()).orElseThrow();
            assertEquals(InstanceStatus.UP, recovered.effectiveStatus());
            assertTrue(recovered.lastDirtyTimestamp() > NOW + 1_000);
        }
    }

    @Test
    void exposesTheCacheAsASpringCloudDiscoveryClient() {
        transport.full = snapshot(List.of(
            instance("gateway", 10010, InstanceStatus.UP),
            instance("downservice", 10099, InstanceStatus.DOWN)), 1L);
        transport.delta = null;
        client.refresh();

        var discoveryClient = new CachedRegistryDiscoveryClient(client);

        assertEquals(1, discoveryClient.getInstances("gateway").size());
        assertTrue(discoveryClient.getInstances("downservice").isEmpty(),
            "a DOWN instance must not be offered for routing");
        assertTrue(discoveryClient.getServices().contains("gateway"));

        var springInstance = discoveryClient.getInstances("gateway").get(0);
        assertEquals("localhost", springInstance.getHost());
        assertEquals(10010, springInstance.getPort());
        assertTrue(springInstance.isSecure());
    }

    @Test
    void springInstancesExposeTheirTransportScheme() {
        var secure = instance("secure", 10010, InstanceStatus.UP);
        var nonSecure = instance("nonsecure", 10011, InstanceStatus.UP).toBuilder()
            .port(10011, true)
            .securePort(10011, false)
            .build();

        assertEquals("https", CachedRegistryDiscoveryClient.toSpringInstance(secure).getScheme());
        assertEquals("http", CachedRegistryDiscoveryClient.toSpringInstance(nonSecure).getScheme());
    }

}
