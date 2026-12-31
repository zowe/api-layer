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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.zowe.apiml.registry.model.ActionType;
import org.zowe.apiml.registry.model.Application;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.ServiceInstance;
import org.zowe.apiml.registry.spi.RegistrationInterceptor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Behavioural tests for the registry core, written against the table in
 * TASK-Discovery-Native-Registry.md section 4.3 - the APIML deviations from stock Eureka - plus the
 * self-preservation arithmetic taken from Eureka 2.0.6.
 * <p>
 * Time is injected rather than slept on, so lease expiry and the renewal window can be driven exactly.
 */
class InMemoryServiceRegistryTest {

    private static final long T0 = 1_700_000_000_000L;

    private long now;
    private InMemoryServiceRegistry registry;
    private List<RegistryEvent> events;

    @BeforeEach
    void setUp() {
        now = T0;
        events = new ArrayList<>();
        registry = newRegistry(RegistrySettings.defaults(), List.of());
    }

    private InMemoryServiceRegistry newRegistry(RegistrySettings config, List<RegistrationInterceptor> interceptors) {
        InMemoryServiceRegistry created = new InMemoryServiceRegistry(config, interceptors, () -> now);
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

    // -----------------------------------------------------------------------------------------------------
    // Basics
    // -----------------------------------------------------------------------------------------------------

    @Test
    void registersAndReadsBackAnInstance() {
        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);

        assertEquals(1, registry.size());
        assertTrue(registry.instance("GATEWAY", "localhost:gateway:10010").isPresent());
        // Lookup is case-insensitive on the app name because the Java enabler upper-cases it on the wire while
        // configuration and metadata use lower case.
        assertTrue(registry.instance("gateway", "localhost:gateway:10010").isPresent());
    }

    @Test
    @DisplayName("renewing an unknown instance reports false, which is the client's signal to re-register")
    void renewingAnUnknownInstanceReportsFalse() {
        assertFalse(registry.renew("NOPE", "localhost:nope:1", false));
    }

    @Test
    void cancellingRemovesTheInstanceAndTheEmptyApplication() {
        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
        assertTrue(registry.cancel("GATEWAY", "localhost:gateway:10010", false));

        assertEquals(0, registry.size());
        assertTrue(registry.application("GATEWAY").isEmpty());
        assertFalse(registry.cancel("GATEWAY", "localhost:gateway:10010", false));
    }

    @Test
    void carriesServiceUpTimestampAcrossAReRegistration() {
        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
        long firstServiceUp = registry.instance("GATEWAY", "localhost:gateway:10010")
            .orElseThrow().lease().serviceUpTimestamp();

        now += 60_000;
        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);

        ServiceInstance after = registry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow();
        assertEquals(firstServiceUp, after.lease().serviceUpTimestamp(),
            "re-registration must not reset how long the service has been up");
        assertNotEquals(firstServiceUp, after.lease().registrationTimestamp());
    }

    // -----------------------------------------------------------------------------------------------------
    // Static registration - section 4.3
    // -----------------------------------------------------------------------------------------------------

    @Nested
    class StaticRegistrations {

        @Test
        void neverExpireHoweverLongTheyAreSilent() {
            registry.register(instance("staticclient", 10013), RegistrationKind.STATIC);
            registry.openForTraffic(0);

            now += 100L * 365 * 24 * 60 * 60 * 1000; // a century
            assertEquals(0, registry.evict(0), "a static registration must survive indefinitely without heartbeats");
            assertEquals(1, registry.size());
        }

        @Test
        void doNotRaiseTheExpectedRenewalRate() {
            registry.openForTraffic(4);
            int before = registry.expectedClientsSendingRenews();

            registry.register(instance("staticclient", 10013), RegistrationKind.STATIC);

            assertEquals(before, registry.expectedClientsSendingRenews(),
                "counting a service that never heartbeats would drag the observed rate below the threshold "
                    + "and suspend eviction for every real service");
        }

        @Test
        void dynamicRegistrationsDoRaiseIt() {
            registry.openForTraffic(4);
            registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
            assertEquals(5, registry.expectedClientsSendingRenews());
        }

        @Test
        void cancellingAStaticRegistrationDoesNotLowerTheRate() {
            registry.openForTraffic(4);
            registry.register(instance("staticclient", 10013), RegistrationKind.STATIC);
            assertTrue(registry.removeOwned("STATICCLIENT", "localhost:staticclient:10013"),
                "the static definition service removes an instance its YAML no longer defines");
            assertEquals(0, registry.size());
            assertEquals(4, registry.expectedClientsSendingRenews());
        }
    }

    // -----------------------------------------------------------------------------------------------------
    // Status override rules
    // -----------------------------------------------------------------------------------------------------

    @Nested
    class StatusOverrides {

        @Test
        @DisplayName("a registrant reporting itself DOWN is believed")
        void badNewsFromTheInstanceIsBelieved() {
            registry.register(instance("gateway", 10010).toBuilder().status(InstanceStatus.UP).build(),
                RegistrationKind.DYNAMIC);
            registry.register(instance("gateway", 10010).toBuilder().status(InstanceStatus.DOWN).build(),
                RegistrationKind.DYNAMIC);

            assertEquals(InstanceStatus.DOWN,
                registry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow().status());
        }

        @Test
        @DisplayName("a stored UP beats a re-registration also claiming UP, so an operator's view is not lost")
        void anExistingUpBeatsAFreshClaim() {
            registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
            registry.overrideStatus("GATEWAY", "localhost:gateway:10010", InstanceStatus.OUT_OF_SERVICE, false);

            // The service restarts and cheerfully announces UP again.
            registry.register(instance("gateway", 10010).toBuilder().status(InstanceStatus.UP).build(),
                RegistrationKind.DYNAMIC);

            ServiceInstance stored = registry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow();
            assertEquals(InstanceStatus.OUT_OF_SERVICE, stored.status(),
                "the operator's decision must outlive a service restart");
            assertEquals(InstanceStatus.OUT_OF_SERVICE, stored.overriddenStatus());
        }

        @Test
        void aSubsequentHealthFailureWinsOverAnUpOverride() {
            ServiceInstance service = instance("gateway", 10010);
            registry.register(service, RegistrationKind.DYNAMIC);
            registry.overrideStatus(service.appName(), service.instanceId(), InstanceStatus.UP, false);
            registry.register(service.toBuilder().status(InstanceStatus.DOWN).build(), RegistrationKind.DYNAMIC);
            registry.renew(service.appName(), service.instanceId(), false);
            var stored = registry.instance(service.appName(), service.instanceId()).orElseThrow();
            assertEquals(InstanceStatus.DOWN, stored.status());
            assertEquals(InstanceStatus.DOWN, stored.effectiveStatus());
        }

        @Test
        void anOverrideSurvivesCancellationAndReappearance() {
            registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
            registry.overrideStatus("GATEWAY", "localhost:gateway:10010", InstanceStatus.OUT_OF_SERVICE, false);
            registry.cancel("GATEWAY", "localhost:gateway:10010", false);

            registry.register(instance("gateway", 10010).toBuilder().status(InstanceStatus.UP).build(),
                RegistrationKind.DYNAMIC);

            assertEquals(InstanceStatus.OUT_OF_SERVICE,
                registry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow().status());
        }

        @Test
        void clearingAnOverrideRestoresTheReportedStatus() {
            registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
            registry.overrideStatus("GATEWAY", "localhost:gateway:10010", InstanceStatus.OUT_OF_SERVICE, false);
            registry.clearStatusOverride("GATEWAY", "localhost:gateway:10010", InstanceStatus.UP, false);

            ServiceInstance stored = registry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow();
            assertEquals(InstanceStatus.UP, stored.status());
            assertEquals(InstanceStatus.UNKNOWN, stored.overriddenStatus());
            assertEquals(InstanceStatus.UP, stored.effectiveStatus());
        }

        @Test
        @DisplayName("a replicated registration is not overridden by our own stale copy")
        void replicationIgnoresTheLocalLeaseRule() {
            registry.register(instance("gateway", 10010).toBuilder().status(InstanceStatus.UP).build(),
                RegistrationKind.DYNAMIC);

            // A peer tells us it is OUT_OF_SERVICE. Rule 3 is skipped for replication, so the peer wins.
            registry.register(instance("gateway", 10010).toBuilder()
                .status(InstanceStatus.OUT_OF_SERVICE).build(), RegistrationKind.REPLICATED);

            assertEquals(InstanceStatus.OUT_OF_SERVICE,
                registry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow().status());
        }

        @Test
        void anOverriddenStatusArrivingOnRegistrationSeedsTheOverride() {
            registry.register(instance("gateway", 10010).toBuilder()
                .overriddenStatus(InstanceStatus.OUT_OF_SERVICE).build(), RegistrationKind.DYNAMIC);

            assertEquals(InstanceStatus.OUT_OF_SERVICE,
                registry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow().overriddenStatus());
        }

        @Test
        @DisplayName("an operator status override renews the lease, as Eureka's statusUpdate did")
        void overrideStatusRenewsTheLease() {
            registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
            long registered = registry.instance("GATEWAY", "localhost:gateway:10010")
                .orElseThrow().lease().lastRenewalTimestamp();

            now += 5_000;
            registry.overrideStatus("GATEWAY", "localhost:gateway:10010", InstanceStatus.OUT_OF_SERVICE, false);

            ServiceInstance stored = registry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow();
            assertEquals(now, stored.lease().lastRenewalTimestamp());
            assertNotEquals(registered, stored.lease().lastRenewalTimestamp());
        }

        @Test
        @DisplayName("a status update carrying a newer lastDirtyTimestamp advances the stored one")
        void aNewerDirtyTimestampIsRecorded() {
            registry.register(instance("gateway", 10010).toBuilder().lastDirtyTimestamp(T0).build(),
                RegistrationKind.DYNAMIC);

            registry.overrideStatus("GATEWAY", "localhost:gateway:10010", InstanceStatus.OUT_OF_SERVICE,
                T0 + 9_000, false);

            ServiceInstance stored = registry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow();
            assertEquals(T0 + 9_000, stored.lastDirtyTimestamp());
            assertEquals(InstanceStatus.OUT_OF_SERVICE, stored.effectiveStatus());
        }

        @Test
        @DisplayName("an older lastDirtyTimestamp on a status update never moves the stored one backwards")
        void anOlderDirtyTimestampIsIgnored() {
            registry.register(instance("gateway", 10010).toBuilder().lastDirtyTimestamp(T0 + 5_000).build(),
                RegistrationKind.DYNAMIC);

            registry.overrideStatus("GATEWAY", "localhost:gateway:10010", InstanceStatus.OUT_OF_SERVICE,
                T0 + 1_000, false);

            assertEquals(T0 + 5_000,
                registry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow().lastDirtyTimestamp());
        }

        @Test
        @DisplayName("a status override with a newer dirty timestamp wins over a registration that was in flight")
        void aNewerOverrideTimestampBeatsAnOlderRegistration() {
            registry.register(instance("gateway", 10010).toBuilder().lastDirtyTimestamp(T0).build(),
                RegistrationKind.DYNAMIC);
            registry.overrideStatus("GATEWAY", "localhost:gateway:10010", InstanceStatus.OUT_OF_SERVICE,
                T0 + 9_000, false);

            // The service's delayed re-registration carries the older timestamp and is ignored.
            registry.register(instance("gateway", 10010).toBuilder()
                .status(InstanceStatus.UP).lastDirtyTimestamp(T0 + 1_000).build(), RegistrationKind.DYNAMIC);

            ServiceInstance stored = registry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow();
            assertEquals(InstanceStatus.OUT_OF_SERVICE, stored.effectiveStatus());
            assertEquals(T0 + 9_000, stored.lastDirtyTimestamp());
        }
    }

    // -----------------------------------------------------------------------------------------------------
    // Self-preservation - the safety-critical part
    // -----------------------------------------------------------------------------------------------------

    @Nested
    class SelfPreservationBehaviour {

        @Test
        void firstClientAfterOpeningOrEmptyingTheRegistryCountsTowardsRenewals() {
            registry.openForTraffic(0);
            var service = instance("gateway", 10010);
            registry.register(service, RegistrationKind.DYNAMIC);
            assertEquals(1, registry.expectedClientsSendingRenews());
            registry.cancel(service.appName(), service.instanceId(), false);
            assertEquals(0, registry.expectedClientsSendingRenews());
            registry.register(service, RegistrationKind.DYNAMIC);
            assertEquals(1, registry.expectedClientsSendingRenews());
        }

        @ParameterizedTest
        @CsvSource({"6, 10, 0", "7, 11, 1", "8, 13, 1", "9, 15, 1", "10, 17, 1", "11, 18, 1", "12, 20, 1"})
        void countsOnlyRenewableClientsIncludingThoseRegisteredBeforeStartup(int clients, int threshold, int evictions) {
            registry.register(instance("discovery", 10011), RegistrationKind.SELF);
            registry.register(instance("gateway", 10010), RegistrationKind.CORE);
            registry.register(instance("static", 10012), RegistrationKind.STATIC);
            registry.register(instance("service0", 10100), RegistrationKind.REPLICATED);
            registry.openForTraffic(0);
            for (int i = 1; i < clients; i++) {
                registry.register(instance("service" + i, 10100 + i), RegistrationKind.DYNAMIC);
            }
            assertEquals(clients, registry.expectedClientsSendingRenews());
            assertEquals(threshold, registry.renewalThresholdPerMinute());

            for (int beat = 0; beat < 8; beat++) {
                now += 30_000;
                for (int i = 1; i < clients; i++) {
                    registry.renew("SERVICE" + i, "localhost:service" + i + ":" + (10100 + i), false);
                }
            }

            // With six clients the five survivors deliver exactly the threshold, so protection still applies.
            assertEquals(2 * (clients - 1), registry.renewalsInLastMinute());
            assertEquals(evictions, registry.evict(0));
            assertEquals(evictions == 1, registry.instance("SERVICE0", "localhost:service0:10100").isEmpty());
            assertEquals(clients - evictions, registry.expectedClientsSendingRenews());
        }

        @Test
        void renewalsBetweenSelectionAndEvictionProtectTheNewLease() {
            var settings = new RegistrySettings(false, 0, 30, 180_000, 90, 30,
                RegistrySettings.DEFAULT_MAX_INSTANCES_PER_APP, RegistrySettings.DEFAULT_MAX_METADATA_ENTRIES);
            var sweeping = newRegistry(settings, List.of());
            sweeping.openForTraffic(0);
            sweeping.register(instance("app", 1), RegistrationKind.DYNAMIC);
            sweeping.register(instance("app", 2), RegistrationKind.DYNAMIC);
            // Both leases were selected. Renew the other one as soon as the first eviction commits.
            sweeping.addListener(event -> {
                if (event instanceof RegistryEvent.InstanceCancelled cancelled) {
                    String survivor = cancelled.instanceId().endsWith(":1") ? "localhost:app:2" : "localhost:app:1";
                    assertTrue(sweeping.renew("APP", survivor, false));
                }
            });
            now += 181_000;

            assertEquals(1, sweeping.evict(0));
            assertEquals(1, sweeping.size());
            assertEquals(1, sweeping.expectedClientsSendingRenews());
            assertEquals(now, sweeping.instances("APP").get(0).lease().lastRenewalTimestamp());
        }

        @Test
        @DisplayName("threshold is expected * (60 / interval) * 0.85, truncated")
        void reproducesEurekasThresholdArithmetic() {
            registry.openForTraffic(10);
            // 10 * (60/30) * 0.85 = 17.0
            assertEquals(17, registry.renewalThresholdPerMinute());

            InMemoryServiceRegistry three = newRegistry(RegistrySettings.defaults(), List.of());
            three.openForTraffic(3);
            // 3 * 2 * 0.85 = 5.1, truncated to 5 - Eureka truncates and so do we
            assertEquals(5, three.renewalThresholdPerMinute());
        }

        @Test
        @DisplayName("a partition that silences every client does not empty the registry")
        void aPartitionDoesNotCauseMassEviction() {
            for (int i = 0; i < 10; i++) {
                registry.register(instance("service" + i, 10100 + i), RegistrationKind.DYNAMIC);
            }
            registry.openForTraffic(10);
            assertEquals(10, registry.size());

            // Every heartbeat stops arriving and every lease lapses. This is what a network partition looks like
            // from the registry's side, and it is indistinguishable from every service dying at once.
            now += 10 * 60 * 1000;

            assertFalse(registry.evictionAllowed(),
                "with no renewals arriving, eviction must be suspended rather than trusted");
            assertEquals(0, registry.evict(0));
            assertEquals(10, registry.size(),
                "a partition must degrade to stale routing, never to no routing");
        }

        @Test
        void evictsWhenRenewalsAreHealthyAndALeaseGenuinelyLapses() {
            for (int i = 0; i < 10; i++) {
                registry.register(instance("service" + i, 10100 + i), RegistrationKind.DYNAMIC);
            }
            registry.openForTraffic(10);

            // Nine instances keep heartbeating briskly; the tenth goes quiet.
            for (int minute = 0; minute < 3; minute++) {
                for (int beat = 0; beat < 4; beat++) {
                    for (int i = 1; i < 10; i++) {
                        registry.renew("SERVICE" + i, "localhost:service" + i + ":" + (10100 + i), false);
                    }
                    now += 15_000;
                }
            }

            assertTrue(registry.renewalsInLastMinute() > registry.renewalThresholdPerMinute());
            assertTrue(registry.evictionAllowed());

            // The silent lease lapses at exactly this instant, and expiry is a strict greater-than, so nothing
            // goes yet. Worth asserting rather than stepping over: it pins which side of the boundary is
            // inclusive, and getting that wrong evicts a service one eviction cycle early.
            assertEquals(0, registry.evict(0), "a lease is not expired at the very instant it lapses");

            now += 1;
            int evicted = registry.evict(0);
            assertEquals(1, evicted, "only the silent instance should go");
            assertTrue(registry.instance("SERVICE0", "localhost:service0:10100").isEmpty());
            assertEquals(9, registry.size());
        }

        @Test
        @DisplayName("even with eviction enabled, one sweep cannot take more than (1 - threshold) of the registry")
        void theEvictionLimitCapsASingleSweep() {
            RegistrySettings noSelfPreservation = RegistrySettings.defaults().withSelfPreservation(false);
            InMemoryServiceRegistry open = newRegistry(noSelfPreservation, List.of());

            for (int i = 0; i < 20; i++) {
                open.register(instance("service" + i, 10100 + i), RegistrationKind.DYNAMIC);
            }
            open.openForTraffic(20);

            now += 10 * 60 * 1000; // every lease lapses

            // 20 - (int)(20 * 0.85) = 20 - 17 = 3
            assertEquals(3, open.evict(0));
            assertEquals(17, open.size(), "the remainder is held back for the next sweep");
        }

        @Test
        void selfPreservationCanBeTurnedOff() {
            RegistrySettings off = RegistrySettings.defaults().withSelfPreservation(false);
            InMemoryServiceRegistry open = newRegistry(off, List.of());
            open.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
            open.openForTraffic(1);

            now += 10 * 60 * 1000;
            assertTrue(open.evictionAllowed());
            assertEquals(1, open.evict(0));
        }

        @Test
        @DisplayName("additionalLeaseMs postpones eviction, absorbing a GC pause or clock drift")
        void additionalLeaseSlackPostponesEviction() {
            RegistrySettings off = RegistrySettings.defaults().withSelfPreservation(false);
            InMemoryServiceRegistry open = newRegistry(off, List.of());
            open.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
            open.openForTraffic(1);

            // Default lease is 90s and Eureka's doubled window makes that 180s.
            now += 200_000;
            assertEquals(0, open.evict(60_000), "60s of slack should still protect the lease");
            assertEquals(1, open.evict(0));
        }
    }

    // -----------------------------------------------------------------------------------------------------
    // Delta
    // -----------------------------------------------------------------------------------------------------

    @Nested
    class Delta {

        @Test
        void reportsRecentlyRegisteredInstances() {
            registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);

            List<Application> apps = registry.delta().applications();
            assertEquals(1, apps.size());
            assertEquals(ActionType.ADDED, apps.get(0).instances().get(0).actionType());
        }

        @Test
        @DisplayName("a cancelled instance appears as DELETED so clients drop it instead of keeping it stale")
        void reportsCancellationsAsDeleted() {
            registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
            registry.cancel("GATEWAY", "localhost:gateway:10010", false);

            List<Application> apps = registry.delta().applications();
            assertEquals(1, apps.size());
            assertEquals(ActionType.DELETED, apps.get(0).instances().get(0).actionType());
        }

        @Test
        void forgetsChangesOlderThanTheRetentionWindow() {
            registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
            assertFalse(registry.delta().applications().isEmpty());

            now += RegistrySettings.DEFAULT_DELTA_RETENTION_MS + 1;
            assertTrue(registry.delta().applications().isEmpty());
        }

        @Test
        void carriesTheHashCodeOfTheWholeRegistryNotOfTheDelta() {
            registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
            registry.register(instance("catalog", 10014), RegistrationKind.DYNAMIC);
            now += RegistrySettings.DEFAULT_DELTA_RETENTION_MS + 1;
            registry.register(instance("zaas", 10023), RegistrationKind.DYNAMIC);

            // Only the newest change is in the delta window, but the hashcode still describes all three - that is
            // how a client checks whether applying the delta left it consistent.
            assertEquals(1, registry.delta().applications().size());
            assertEquals("UP_3_", registry.delta().appsHashCode());
        }

        @Test
        @DisplayName("a repeated change of one instance replaces its delta entry instead of listing it twice")
        void aRepeatedChangeOfOneInstanceHasOneDeltaEntry() {
            registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
            registry.overrideStatus("GATEWAY", "localhost:gateway:10010", InstanceStatus.OUT_OF_SERVICE, false);

            List<Application> apps = registry.delta().applications();
            assertEquals(1, apps.size());
            assertEquals(1, apps.get(0).instances().size());
            assertEquals(ActionType.MODIFIED, apps.get(0).instances().get(0).actionType());
        }

        @Test
        @DisplayName("the same instance id under two applications is two changes, not one")
        void theSameInstanceIdUnderTwoApplicationsIsTwoChanges() {
            registry.register(instance("gateway", 10010).toBuilder().appName("CATALOG").build(),
                RegistrationKind.DYNAMIC);
            registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);

            List<Application> apps = registry.delta().applications();
            assertEquals(2, apps.size());
            assertEquals(1, apps.get(0).instances().size());
            assertEquals(1, apps.get(1).instances().size());
        }

        @Test
        @DisplayName("a new change survives the expiry of an earlier change of the same instance")
        void aNewChangeSurvivesTheExpiryOfAnEarlierChangeOfTheSameInstance() {
            registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
            now += RegistrySettings.DEFAULT_DELTA_RETENTION_MS + 1;
            registry.register(instance("catalog", 10014), RegistrationKind.DYNAMIC);
            registry.overrideStatus("GATEWAY", "localhost:gateway:10010", InstanceStatus.OUT_OF_SERVICE, false);

            List<Application> apps = registry.delta().applications();
            assertEquals(2, apps.size(), "the fresh catalog change and the new gateway change are both reported");
            assertEquals(1, apps.stream().filter(app -> app.name().equals("GATEWAY")).findFirst()
                .orElseThrow().instances().size(), "the expired gateway entry was replaced, not kept beside");
            assertEquals(ActionType.MODIFIED, apps.stream().filter(app -> app.name().equals("GATEWAY"))
                .findFirst().orElseThrow().instances().get(0).actionType());
        }
    }

    // -----------------------------------------------------------------------------------------------------
    // Interceptors and events
    // -----------------------------------------------------------------------------------------------------

    @Nested
    class Interceptors {

        @Test
        void applyInOrderAndCanRewriteTheInstance() {
            RegistrationInterceptor prefix = new RegistrationInterceptor() {
                @Override
                public ServiceInstance intercept(ServiceInstance instance) {
                    return instance.toBuilder().appName("ZOWE" + instance.appName()).build();
                }

                @Override
                public int order() {
                    return 1;
                }
            };
            RegistrationInterceptor tag = new RegistrationInterceptor() {
                @Override
                public ServiceInstance intercept(ServiceInstance instance) {
                    return instance.toBuilder().putMetadata("seen.by", instance.appName()).build();
                }

                @Override
                public int order() {
                    return 2;
                }
            };

            InMemoryServiceRegistry withInterceptors = newRegistry(RegistrySettings.defaults(), List.of(tag, prefix));
            withInterceptors.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);

            ServiceInstance stored = withInterceptors.instance("ZOWEGATEWAY", "localhost:gateway:10010")
                .orElseThrow();
            assertEquals("ZOWEGATEWAY", stored.appName());
            assertEquals("ZOWEGATEWAY", stored.metadata().get("seen.by"),
                "the lower-order interceptor must run first, so the tag sees the rewritten name");
        }

        @Test
        void canRefuseARegistrationOutright() {
            RegistrationInterceptor denyList = instance -> {
                throw new RegistrationRejectedException("host not in the allow list: " + instance.hostName());
            };
            InMemoryServiceRegistry guarded = newRegistry(RegistrySettings.defaults(), List.of(denyList));

            ServiceInstance gateway = instance("gateway", 10010);
            assertThrows(RegistrationRejectedException.class,
                () -> guarded.register(gateway, RegistrationKind.DYNAMIC));
            assertEquals(0, guarded.size());
        }

        /**
         * The metadata write path runs the same chain as registration, which it did not use to.
         * <p>
         * Eureka validated through this chain on the metadata path because its metadata resource updated the
         * instance and re-registered it. The replacement wrote straight into the map, so a client that had
         * registered a conformant instance could then PUT any address into its own metadata and the domain allow
         * list never saw it - seen in {@code CITestsRegistrationModulith} as
         * {@code whenUpdateMetadataWithUrlNotInAllowList_thenReject} expecting 500 and getting 200.
         */
        @Test
        void runTheChainOnAMetadataUpdateToo() {
            List<String> seen = new ArrayList<>();
            RegistrationInterceptor recorder = instance -> {
                seen.add(instance.instanceId());
                return instance;
            };
            InMemoryServiceRegistry guarded = newRegistry(RegistrySettings.defaults(), List.of(recorder));
            guarded.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
            seen.clear();

            assertTrue(guarded.updateMetadata("GATEWAY", "localhost:gateway:10010",
                Map.of("apiml.externalUrl", "https://example.org")));

            assertEquals(List.of("localhost:gateway:10010"), seen,
                "an interceptable write must be presented to every interceptor");
        }

        @Test
        void refuseAMetadataUpdateThatTheChainRejectsAndKeepTheOldValue() {
            RegistrationInterceptor denyList = instance -> {
                if (instance.metadata().values().stream().anyMatch(value -> value.contains("baddomain.net"))) {
                    throw new RegistrationRejectedException("URLs not allowed found for instance " + instance.instanceId());
                }
                return instance;
            };
            InMemoryServiceRegistry guarded = newRegistry(RegistrySettings.defaults(), List.of(denyList));
            guarded.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);

            Map<String, String> badMetadata = Map.of("apiml.externalUrl", "https://baddomain.net");
            assertThrows(RegistrationRejectedException.class, () -> guarded.updateMetadata(
                "GATEWAY", "localhost:gateway:10010", badMetadata));

            ServiceInstance stored = guarded.instance("GATEWAY", "localhost:gateway:10010").orElseThrow();
            assertFalse(stored.metadata().containsKey("apiml.externalUrl"),
                "a refused update must not reach the registry");
        }

        @Test
        void storeWhatTheChainAcceptedRatherThanWhatWasSubmitted() {
            RegistrationInterceptor rewriter = instance -> instance.toBuilder()
                .putMetadata("seen.by", "registry")
                .build();
            InMemoryServiceRegistry guarded = newRegistry(RegistrySettings.defaults(), List.of(rewriter));
            guarded.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);

            assertTrue(guarded.updateMetadata("GATEWAY", "localhost:gateway:10010",
                Map.of("apiml.externalUrl", "https://example.org")));

            ServiceInstance stored = guarded.instance("GATEWAY", "localhost:gateway:10010").orElseThrow();
            assertEquals("registry", stored.metadata().get("seen.by"));
            assertEquals("https://example.org", stored.metadata().get("apiml.externalUrl"));
        }
    }

    @Nested
    class Events {

        @Test
        void publishesTheLifecycleTheDiscoveryServiceListensFor() {
            registry.openForTraffic(1);
            registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
            registry.renew("GATEWAY", "localhost:gateway:10010", false);
            registry.overrideStatus("GATEWAY", "localhost:gateway:10010", InstanceStatus.OUT_OF_SERVICE, false);
            registry.cancel("GATEWAY", "localhost:gateway:10010", false);

            List<Class<?>> kinds = events.stream().<Class<?>>map(Object::getClass).toList();
            assertEquals(List.of(
                RegistryEvent.RegistryAvailable.class,
                RegistryEvent.InstanceRegistered.class,
                RegistryEvent.InstanceRenewed.class,
                RegistryEvent.StatusChanged.class,
                RegistryEvent.InstanceCancelled.class
            ), kinds);
        }

        @Test
        void marksAnEvictionAsExpiredSoItCanBeDistinguishedFromADeliberateShutdown() {
            RegistrySettings off = RegistrySettings.defaults().withSelfPreservation(false);
            InMemoryServiceRegistry open = newRegistry(off, List.of());
            open.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
            open.openForTraffic(1);
            events.clear();

            now += 10 * 60 * 1000;
            open.evict(0);

            RegistryEvent.InstanceCancelled cancelled = events.stream()
                .filter(RegistryEvent.InstanceCancelled.class::isInstance)
                .map(RegistryEvent.InstanceCancelled.class::cast)
                .findFirst()
                .orElseThrow();
            assertTrue(cancelled.expired());
        }

        @Test
        void clearingAnOverridePublishesItsOwnEventSoPeersCanRemoveTheOverride() {
            registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
            registry.overrideStatus("GATEWAY", "localhost:gateway:10010", InstanceStatus.OUT_OF_SERVICE, false);
            events.clear();

            registry.clearStatusOverride("GATEWAY", "localhost:gateway:10010", InstanceStatus.UP, false);

            assertEquals(1, events.size());
            assertTrue(events.get(0) instanceof RegistryEvent.StatusOverrideCleared,
                "a clear must not look like a status change, or peers store it as a permanent override");
        }

        @Test
        void aMetadataUpdateIsPublished() {
            registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
            events.clear();

            registry.updateMetadata("GATEWAY", "localhost:gateway:10010",
                Map.of("apiml.externalUrl", "https://example.org"));

            assertEquals(List.of(RegistryEvent.MetadataChanged.class),
                events.stream().<Class<?>>map(Object::getClass).toList());
        }
    }

    // -----------------------------------------------------------------------------------------------------
    // Reads
    // -----------------------------------------------------------------------------------------------------

    @Test
    void findsInstancesByVipAddress() {
        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
        registry.register(instance("gateway", 10011), RegistrationKind.DYNAMIC);
        registry.register(instance("catalog", 10014), RegistrationKind.DYNAMIC);

        assertEquals(2, registry.byVipAddress("gateway").size());
        assertEquals(1, registry.byVipAddress("catalog").size());
        assertTrue(registry.byVipAddress("nope").isEmpty());
    }

    @Test
    void mergesMetadataWithoutDiscardingWhatWasAlreadyThere() {
        registry.register(instance("gateway", 10010).toBuilder()
            .putMetadata("apiml.service.title", "Gateway").build(), RegistrationKind.DYNAMIC);

        assertTrue(registry.updateMetadata("GATEWAY", "localhost:gateway:10010",
            Map.of("apiml.externalUrl", "https://example.org")));

        ServiceInstance stored = registry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow();
        assertEquals("Gateway", stored.metadata().get("apiml.service.title"));
        assertEquals("https://example.org", stored.metadata().get("apiml.externalUrl"));
    }

    @Test
    void ordersApplicationsAndInstancesSoRepeatedReadsAreByteStable() {
        registry.register(instance("zaas", 10023), RegistrationKind.DYNAMIC);
        registry.register(instance("catalog", 10014), RegistrationKind.DYNAMIC);
        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);

        List<String> names = registry.applications().applications().stream().map(Application::name).toList();
        assertEquals(List.of("CATALOG", "GATEWAY", "ZAAS"), names);
    }

    // -----------------------------------------------------------------------------------------------------
    // Consistency guards
    // -----------------------------------------------------------------------------------------------------

    @Nested
    class StaleRegistrations {

        @Test
        @DisplayName("an older lastDirtyTimestamp does not overwrite the fresher copy")
        void staleRegistrationIsIgnored() {
            ServiceInstance fresh = instance("gateway", 10010).toBuilder()
                .lastDirtyTimestamp(T0 + 5_000)
                .port(10011, true)
                .build();
            registry.register(fresh, RegistrationKind.DYNAMIC);

            // A delayed retry carrying an older address set arrives after a partition heals.
            now += 1_000;
            ServiceInstance stale = instance("gateway", 10010).toBuilder()
                .lastDirtyTimestamp(T0)
                .port(10010, true)
                .hostName("dead-host")
                .build();
            registry.register(stale, RegistrationKind.DYNAMIC);

            ServiceInstance stored = registry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow();
            assertEquals("localhost", stored.hostName(), "the stale endpoint set must not win");
            assertEquals(10011, stored.port().port());
            assertEquals(T0 + 5_000, stored.lastDirtyTimestamp());
            assertEquals(now, stored.lease().lastRenewalTimestamp(), "the arrival still renews the lease");
        }

        @Test
        void newerTimestampReplacesTheStoredCopy() {
            registry.register(instance("gateway", 10010).toBuilder().lastDirtyTimestamp(T0).build(),
                RegistrationKind.DYNAMIC);
            now += 1_000;
            registry.register(instance("gateway", 10010).toBuilder()
                .lastDirtyTimestamp(T0 + 1_000).status(InstanceStatus.DOWN).build(), RegistrationKind.DYNAMIC);

            ServiceInstance stored = registry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow();
            assertEquals(InstanceStatus.DOWN, stored.status());
        }
    }

    // -----------------------------------------------------------------------------------------------------
    // Version
    // -----------------------------------------------------------------------------------------------------

    @Nested
    class Version {

        @Test
        @DisplayName("a local mutation advances the version and a replicated one adopts the source's version instead")
        void replicatedChangesDoNotDoubleCount() {
            assertEquals(1, registry.version());

            registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
            assertEquals(2, registry.version(), "a local registration advances the counter");

            registry.register(instance("catalog", 10011), RegistrationKind.REPLICATED);
            assertEquals(2, registry.version(),
                "a replicated registration carries the origin's version; counting it here would make the two "
                    + "nodes disagree about the same converged registry");

            registry.adoptVersion(7);
            assertEquals(7, registry.version());

            registry.register(instance("zaas", 10012), RegistrationKind.DYNAMIC);
            assertEquals(8, registry.version(), "the counter continues above the adopted version");
        }

        @Test
        void adoptVersionNeverMovesBackwards() {
            registry.adoptVersion(10);

            registry.adoptVersion(3);
            assertEquals(10, registry.version(),
                "an older replication item arriving late must not roll the version back");

            registry.adoptVersion(10);
            assertEquals(10, registry.version());
        }

        @Test
        @DisplayName("replicated cancellations, overrides and metadata updates do not count locally either")
        void replicatedMutationsDoNotAdvanceTheCounter() {
            registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
            long afterRegistration = registry.version();

            registry.renew("GATEWAY", "localhost:gateway:10010", true);
            registry.overrideStatus("GATEWAY", "localhost:gateway:10010", InstanceStatus.OUT_OF_SERVICE, true);
            registry.clearStatusOverride("GATEWAY", "localhost:gateway:10010", InstanceStatus.UP, true);
            registry.cancel("GATEWAY", "localhost:gateway:10010", true);

            assertEquals(afterRegistration, registry.version());
        }
    }

    @Test
    void aRegistrationKindChangeMovesTheExpectedRenewalCountWithIt() {
        registry.openForTraffic(1);

        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
        assertEquals(2, registry.expectedClientsSendingRenews());

        // Same instance id, now registered as STATIC: it no longer heartbeats, so it must stop being expected.
        registry.register(instance("gateway", 10010), RegistrationKind.STATIC);
        assertEquals(1, registry.expectedClientsSendingRenews());

        // A permanent entry is not demoted by a client registration (R-1), so the count must not move either.
        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
        assertEquals(1, registry.expectedClientsSendingRenews());
        assertEquals(InstanceStatus.UP, registry.instance("GATEWAY", "localhost:gateway:10010")
            .orElseThrow().status());
        assertTrue(registry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow().lease().permanent());
    }

    @Test
    void lookupsAreIndependentOfTheDefaultLocale() {
        java.util.Locale original = java.util.Locale.getDefault();
        try {
            // Under tr-TR "discovery".toUpperCase() is "DİSCOVERY" - the dotted capital I does not match the
            // stored ASCII key, so a default-locale key() silently loses the application.
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr-TR"));
            registry.register(instance("discovery", 10011), RegistrationKind.DYNAMIC);

            assertTrue(registry.instance("discovery", "localhost:discovery:10011").isPresent());
            assertTrue(registry.renew("DISCOVERY", "localhost:discovery:10011", false));
        } finally {
            java.util.Locale.setDefault(original);
        }
    }

    // -----------------------------------------------------------------------------------------------------
    // Registration validation
    // -----------------------------------------------------------------------------------------------------

    @Nested
    class GivenAnInvalidRegistration {

        @Test
        void aBodyMissingARequiredFieldIsRefusedAndCreatesNoApplication() throws Exception {
            for (ServiceInstance invalid : List.of(
                instance("junk", 10090).toBuilder().instanceId(null).build(),
                instance("junk", 10090).toBuilder().instanceId("  ").build(),
                instance("junk", 10090).toBuilder().appNameFromWire(null).build(),
                instance("junk", 10090).toBuilder().appNameFromWire("").build(),
                instance("junk", 10090).toBuilder().hostName(null).build(),
                instance("junk", 10090).toBuilder().ipAddr(null).build(),
                instance("junk", 10090).toBuilder().dataCenterInfo(null).build()
            )) {
                assertThrows(IllegalArgumentException.class,
                    () -> registry.register(invalid, RegistrationKind.DYNAMIC));
            }

            assertEquals(0, registry.size());
            assertTrue(events.isEmpty(), "a refused registration must not publish an event");
            assertTrue(applicationMaps().isEmpty(),
                "a refused entry must not have created its application map - unbounded growth with junk names");
        }

        @Test
        @DisplayName("the refusal names the missing field, which is what the 400 response reports")
        void theRefusalNamesTheMissingField() {
            ServiceInstance noHost = instance("junk", 10090).toBuilder().hostName(null).build();
            IllegalArgumentException missingHost = assertThrows(IllegalArgumentException.class,
                () -> registry.register(noHost, RegistrationKind.DYNAMIC));
            assertTrue(missingHost.getMessage().contains("hostName"));

            ServiceInstance noDataCenter = instance("junk", 10090).toBuilder().dataCenterInfo(null).build();
            IllegalArgumentException missingDataCenter = assertThrows(IllegalArgumentException.class,
                () -> registry.register(noDataCenter, RegistrationKind.DYNAMIC));
            assertTrue(missingDataCenter.getMessage().contains("dataCenterInfo"));
        }

        @Test
        void aRefusedRegistrationDoesNotPoisonTheNextValidOne() {
            ServiceInstance noIpAddr = instance("gateway", 10090).toBuilder().ipAddr(null).build();
            assertThrows(IllegalArgumentException.class,
                () -> registry.register(noIpAddr, RegistrationKind.DYNAMIC));

            registry.register(instance("gateway", 10090), RegistrationKind.DYNAMIC);

            assertEquals(1, registry.size());
            assertTrue(registry.instance("GATEWAY", "localhost:gateway:10090").isPresent());
        }

        @Test
        void interceptedKindsAreValidatedTooSoAReplicatedJunkItemIsRefused() {
            ServiceInstance noHost = instance("junk", 10090).toBuilder().hostName(null).build();
            assertThrows(IllegalArgumentException.class,
                () -> registry.register(noHost, RegistrationKind.REPLICATED));
            assertEquals(0, registry.size());
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, ?> applicationMaps() throws Exception {
        var field = InMemoryServiceRegistry.class.getDeclaredField("registry");
        field.setAccessible(true);
        return (Map<String, ?>) field.get(registry);
    }

}
