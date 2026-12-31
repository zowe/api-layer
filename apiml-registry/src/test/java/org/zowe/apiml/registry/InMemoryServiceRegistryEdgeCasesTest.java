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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Edge cases of the in-memory registry: unknown applications and instances on every mutation path, lease
 * fallbacks, permanent-lease stale registrations, null application keys, and the zero eviction-limit guard.
 */
class InMemoryServiceRegistryEdgeCasesTest {

    private static final long T0 = 1_700_000_000_000L;

    private long now;
    private InMemoryServiceRegistry registry;
    private List<RegistryEvent> events;

    @BeforeEach
    void setUp() {
        now = T0;
        events = new ArrayList<>();
        registry = newRegistry(RegistrySettings.defaults());
    }

    private InMemoryServiceRegistry newRegistry(RegistrySettings config) {
        InMemoryServiceRegistry created = new InMemoryServiceRegistry(config, List.of(), () -> now);
        created.addListener(events::add);
        return created;
    }

    private ServiceInstance instance(String service, int port) {
        return ServiceInstance.builder()
            .instanceId("localhost:" + service + ":" + port)
            .appName(service.toUpperCase(java.util.Locale.ROOT))
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(port, true)
            .vipAddress(service)
            .status(InstanceStatus.UP)
            .lease(Lease.renewable(30, 90, now))
            .build();
    }

    @Test
    void defaultConstructorUsesPublicDefaultsAndTracksOpenForTraffic() {
        InMemoryServiceRegistry wallClock = new InMemoryServiceRegistry(RegistrySettings.defaults());
        List<RegistryEvent> seen = new ArrayList<>();
        wallClock.addListener(seen::add);
        assertFalse(wallClock.isOpenForTraffic());

        wallClock.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
        assertEquals(1, wallClock.size());
        assertTrue(wallClock.instance("GATEWAY", "localhost:gateway:10010").isPresent());

        wallClock.openForTraffic(1);
        assertTrue(wallClock.isOpenForTraffic());
        assertTrue(seen.stream().anyMatch(RegistryEvent.RegistryAvailable.class::isInstance));
    }

    @Test
    void registeringANullBodyIsRejectedByName() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
            () -> registry.register(null, RegistrationKind.DYNAMIC));

        assertTrue(error.getMessage().contains("empty"));
        assertEquals(0, registry.size());
        assertTrue(events.isEmpty());
    }

    @Test
    void staleRegistrationForAPermanentLeaseRenewsWithoutReplacingTheFresherCopy() {
        ServiceInstance fresh = instance("gateway", 10010).toBuilder()
            .lastDirtyTimestamp(T0 + 5_000).port(10011, true).build();
        registry.register(fresh, RegistrationKind.STATIC);
        events.clear();

        now += 1_000;
        ServiceInstance stale = instance("gateway", 10010).toBuilder()
            .lastDirtyTimestamp(T0).port(10010, true).hostName("dead-host").build();
        registry.register(stale, RegistrationKind.STATIC);

        ServiceInstance stored = registry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow();
        assertEquals("localhost", stored.hostName(), "the stale body must not overwrite the stored one");
        assertEquals(10011, stored.port().port());
        assertEquals(T0 + 5_000, stored.lastDirtyTimestamp());
        assertEquals(Lease.Kind.PERMANENT, stored.lease().kind());
        assertEquals(now, stored.lease().lastRenewalTimestamp());
        assertEquals(1, events.size());
        assertTrue(events.get(0) instanceof RegistryEvent.InstanceRenewed);
    }

    @Test
    void nonPositiveLeaseValuesFallBackToTheGatewayDefaults() {
        ServiceInstance zeroLease = instance("gateway", 10010).toBuilder()
            .lease(Lease.builder()
                .kind(Lease.Kind.RENEWABLE)
                .durationSecs(0)
                .renewalIntervalSecs(-5)
                .registrationTimestamp(now)
                .lastRenewalTimestamp(now)
                .serviceUpTimestamp(now)
                .build())
            .build();
        registry.register(zeroLease, RegistrationKind.DYNAMIC);

        ServiceInstance stored = registry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow();
        assertEquals(RegistrySettings.DEFAULT_LEASE_DURATION_SECS, stored.lease().durationSecs());
        assertEquals(RegistrySettings.DEFAULT_RENEWAL_INTERVAL_SECS, stored.lease().renewalIntervalSecs());
        assertEquals(now, stored.lease().registrationTimestamp());
    }

    @Test
    void registrationWithoutALeaseGetsTheDefaultRenewableLease() {
        ServiceInstance noLease = instance("gateway", 10010).toBuilder().lease(null).build();
        registry.register(noLease, RegistrationKind.DYNAMIC);

        ServiceInstance stored = registry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow();
        assertEquals(Lease.Kind.RENEWABLE, stored.lease().kind());
        assertEquals(RegistrySettings.DEFAULT_LEASE_DURATION_SECS, stored.lease().durationSecs());
        assertEquals(RegistrySettings.DEFAULT_RENEWAL_INTERVAL_SECS, stored.lease().renewalIntervalSecs());
        assertEquals(now, stored.lease().serviceUpTimestamp());
    }

    @Test
    void replicatedLeaseAtThePermanentDurationStillGetsAnOrdinaryLease() {
        ServiceInstance request = instance("gateway", 10010).toBuilder()
            .lease(Lease.builder()
                .kind(Lease.Kind.RENEWABLE)
                .durationSecs(Lease.PERMANENT_DURATION_SECS)
                .renewalIntervalSecs(45)
                .registrationTimestamp(now)
                .lastRenewalTimestamp(now)
                .serviceUpTimestamp(now)
                .build())
            .build();
        registry.register(request, RegistrationKind.REPLICATED);

        ServiceInstance stored = registry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow();
        assertEquals(Lease.Kind.RENEWABLE, stored.lease().kind());
        assertEquals(RegistrySettings.DEFAULT_LEASE_DURATION_SECS, stored.lease().durationSecs());
        assertEquals(RegistrySettings.DEFAULT_RENEWAL_INTERVAL_SECS, stored.lease().renewalIntervalSecs());
    }

    @Test
    void renewKeepsAnOperatorOverrideInEffect() {
        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
        registry.overrideStatus("GATEWAY", "localhost:gateway:10010", InstanceStatus.OUT_OF_SERVICE, false);
        events.clear();

        now += 5_000;
        assertTrue(registry.renew("GATEWAY", "localhost:gateway:10010", false));

        ServiceInstance stored = registry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow();
        assertEquals(InstanceStatus.OUT_OF_SERVICE, stored.overriddenStatus());
        assertEquals(now, stored.lease().lastRenewalTimestamp());
        assertTrue(events.get(0) instanceof RegistryEvent.InstanceRenewed);
    }

    @Test
    void carriedUnknownOrNullOverrideIsNotSeeded() {
        ServiceInstance carriedUnknown = instance("gateway", 10010).toBuilder()
            .overriddenStatus(InstanceStatus.UNKNOWN).build();
        registry.register(carriedUnknown, RegistrationKind.DYNAMIC);

        ServiceInstance carriedNull = instance("gateway", 10011).toBuilder()
            .overriddenStatus(null).build();
        registry.register(carriedNull, RegistrationKind.DYNAMIC);

        ServiceInstance first = registry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow();
        ServiceInstance second = registry.instance("GATEWAY", "localhost:gateway:10011").orElseThrow();
        assertEquals(InstanceStatus.UP, first.status(), "an UNKNOWN carry must not become a pinning override");
        assertEquals(InstanceStatus.UNKNOWN, first.overriddenStatus());
        assertEquals(InstanceStatus.UP, second.status());
        assertEquals(InstanceStatus.UNKNOWN, second.overriddenStatus());
    }

    @Test
    void cancellingAnUnknownInstanceUnderAKnownApplicationReportsFalse() {
        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
        registry.register(instance("gateway", 10011), RegistrationKind.DYNAMIC);

        assertFalse(registry.cancel("GATEWAY", "localhost:gateway:9999", false));
        assertEquals(2, registry.size());
        assertEquals(2, registry.application("GATEWAY").orElseThrow().size());
    }

    @Test
    void cancellingOneOfTwoInstancesKeepsTheApplicationMap() {
        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
        registry.register(instance("gateway", 10011), RegistrationKind.DYNAMIC);

        assertTrue(registry.cancel("GATEWAY", "localhost:gateway:10010", false));

        assertEquals(1, registry.size());
        assertEquals(1, registry.application("GATEWAY").orElseThrow().size());
        assertTrue(registry.instance("GATEWAY", "localhost:gateway:10011").isPresent());
    }

    @Test
    void statusOperationsOnUnknownApplicationsAndInstancesReportFalse() {
        assertFalse(registry.overrideStatus("NOPE", "id", InstanceStatus.OUT_OF_SERVICE, false));

        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
        assertFalse(registry.overrideStatus("GATEWAY", "missing", InstanceStatus.OUT_OF_SERVICE, false));
        assertFalse(registry.clearStatusOverride("NOPE", "id", InstanceStatus.UP, false));
        assertFalse(registry.clearStatusOverride("GATEWAY", "missing", InstanceStatus.UP, false));
        assertEquals(InstanceStatus.UP,
            registry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow().status());
    }

    @Test
    void clearingAnOverrideWithoutARevertStatusRestoresUnknown() {
        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
        registry.overrideStatus("GATEWAY", "localhost:gateway:10010", InstanceStatus.OUT_OF_SERVICE, false);
        events.clear();

        assertTrue(registry.clearStatusOverride("GATEWAY", "localhost:gateway:10010", null, false));

        ServiceInstance stored = registry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow();
        assertEquals(InstanceStatus.UNKNOWN, stored.status());
        assertEquals(InstanceStatus.UNKNOWN, stored.overriddenStatus());
        RegistryEvent.StatusOverrideCleared cleared = (RegistryEvent.StatusOverrideCleared) events.get(0);
        assertEquals(InstanceStatus.UNKNOWN, cleared.status());
    }

    @Test
    void metadataUpdateOnUnknownApplicationOrInstanceReportsFalse() {
        assertFalse(registry.updateMetadata("NOPE", "id", Map.of("a", "b")));

        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
        assertFalse(registry.updateMetadata("GATEWAY", "missing", Map.of("a", "b")));
        assertTrue(registry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow().metadata().isEmpty());
    }

    @Test
    void evictionLimitOfZeroEvictsNothingEvenWhenEvictionIsAllowed() {
        RegistrySettings thresholdAllProtected =
            new RegistrySettings(false, 1.0, 30, RegistrySettings.DEFAULT_DELTA_RETENTION_MS, 90, 30,
                RegistrySettings.DEFAULT_MAX_INSTANCES_PER_APP, RegistrySettings.DEFAULT_MAX_METADATA_ENTRIES);
        InMemoryServiceRegistry protectedRegistry = newRegistry(thresholdAllProtected);
        protectedRegistry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
        protectedRegistry.openForTraffic(1);

        now += 10 * 60 * 1000;
        assertTrue(protectedRegistry.evictionAllowed());
        assertEquals(0, protectedRegistry.evict(0));
        assertEquals(1, protectedRegistry.size(), "a zero limit must protect every lapsed instance");
    }

    @Test
    void secureVipLookupIsCaseInsensitiveAndNullAddressesMatchNothing() {
        registry.register(instance("gateway", 10010).toBuilder()
            .secureVipAddress("secure-gateway").build(), RegistrationKind.DYNAMIC);
        registry.register(instance("catalog", 10014), RegistrationKind.DYNAMIC);

        assertEquals(1, registry.bySecureVipAddress("SECURE-GATEWAY").size());
        assertTrue(registry.bySecureVipAddress("nope").isEmpty());
        assertTrue(registry.bySecureVipAddress(null).isEmpty());
        assertTrue(registry.byVipAddress(null).isEmpty());
    }

    @Test
    void nullApplicationNameMapsToTheEmptyKeyAndFindsNothing() {
        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);

        assertTrue(registry.application(null).isEmpty());
        assertFalse(registry.renew(null, "localhost:gateway:10010", false));
        assertFalse(registry.cancel(null, "localhost:gateway:10010", false));
        assertEquals(1, registry.size());
    }
}
