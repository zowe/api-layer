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
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * R-8: the lease duration and renewal interval are the client's own request, so the registry clamps both to ten
 * times the deployed default instead of trusting them. Clamping, not refusing: a client that asked for a
 * permanent lease still registers, with a lease of ten times the default.
 */
class RegistryLeaseLimitsTest {

    private static final long T0 = 1_700_000_000_000L;
    private static final String APP = "GATEWAY";
    private static final String ID = "localhost:gateway:10010";
    /** Ten times the default 90 s duration / 30 s renewal interval. */
    private static final int CAPPED_DURATION_SECS = 900;
    private static final int CAPPED_INTERVAL_SECS = 300;

    private long now;
    private InMemoryServiceRegistry registry;

    @BeforeEach
    void setUp() {
        now = T0;
        registry = newRegistry(RegistrySettings.defaults());
    }

    private InMemoryServiceRegistry newRegistry(RegistrySettings settings) {
        return new InMemoryServiceRegistry(settings, List.of(), () -> now);
    }

    private static Lease lease(int durationSecs, int renewalIntervalSecs) {
        return Lease.builder()
            .kind(Lease.Kind.RENEWABLE)
            .durationSecs(durationSecs)
            .renewalIntervalSecs(renewalIntervalSecs)
            .registrationTimestamp(T0)
            .lastRenewalTimestamp(T0)
            .serviceUpTimestamp(T0)
            .build();
    }

    private static ServiceInstance instance(Lease lease) {
        return ServiceInstance.builder()
            .instanceId(ID)
            .appName(APP)
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(10010, true)
            .vipAddress("gateway")
            .status(InstanceStatus.UP)
            .lease(lease)
            .build();
    }

    private ServiceInstance register(Lease lease, RegistrationKind kind) {
        registry.register(instance(lease), kind);
        return registry.instance(APP, ID).orElseThrow();
    }

    @Test
    @DisplayName("a client asking for a lease of years is clamped to ten times the default")
    void aYearsLongLeaseIsClamped() {
        ServiceInstance stored = register(lease(365 * 24 * 3600, 30), RegistrationKind.DYNAMIC);

        assertEquals(CAPPED_DURATION_SECS, stored.lease().durationSecs());
        assertEquals(30, stored.lease().renewalIntervalSecs(), "an interval within the cap is kept");
        assertEquals(Lease.Kind.RENEWABLE, stored.lease().kind());
    }

    @Test
    @DisplayName("a client asking for the permanent duration is clamped, not stored as permanent")
    void aPermanentDurationRequestIsClamped() {
        ServiceInstance stored = register(lease(Lease.PERMANENT_DURATION_SECS, 30), RegistrationKind.DYNAMIC);

        assertEquals(CAPPED_DURATION_SECS, stored.lease().durationSecs());
        assertFalse(stored.lease().expired(T0 + 2L * CAPPED_DURATION_SECS * 1000L),
            "not expired at twice the clamped duration (the doubled Eureka window)");
        assertTrue(stored.lease().expired(T0 + 2L * CAPPED_DURATION_SECS * 1000L + 1),
            "a dead client with a huge requested duration cannot stay in the registry for years");
    }

    @Test
    @DisplayName("an Integer.MAX_VALUE duration is clamped without overflowing")
    void anIntegerMaxDurationIsClamped() {
        ServiceInstance stored = register(lease(Integer.MAX_VALUE, 30), RegistrationKind.DYNAMIC);

        assertEquals(CAPPED_DURATION_SECS, stored.lease().durationSecs());
    }

    @Test
    @DisplayName("a huge renewal interval is clamped too")
    void aHugeRenewalIntervalIsClamped() {
        ServiceInstance stored = register(lease(90, 365 * 24 * 3600), RegistrationKind.DYNAMIC);

        assertEquals(90, stored.lease().durationSecs());
        assertEquals(CAPPED_INTERVAL_SECS, stored.lease().renewalIntervalSecs());
    }

    @Test
    @DisplayName("a lease and interval exactly at the cap are kept unchanged")
    void aLeaseAtTheCapIsKept() {
        ServiceInstance stored = register(lease(CAPPED_DURATION_SECS, CAPPED_INTERVAL_SECS),
            RegistrationKind.DYNAMIC);

        assertEquals(CAPPED_DURATION_SECS, stored.lease().durationSecs());
        assertEquals(CAPPED_INTERVAL_SECS, stored.lease().renewalIntervalSecs());
    }

    @Test
    @DisplayName("a re-registration with a huge lease is clamped as well, so the lease cannot be extended later")
    void aReRegistrationWithAHugeLeaseIsClamped() {
        register(lease(90, 30), RegistrationKind.DYNAMIC);

        ServiceInstance stored = register(lease(Integer.MAX_VALUE, Integer.MAX_VALUE), RegistrationKind.DYNAMIC);

        assertEquals(CAPPED_DURATION_SECS, stored.lease().durationSecs());
        assertEquals(CAPPED_INTERVAL_SECS, stored.lease().renewalIntervalSecs());
    }

    @Test
    @DisplayName("a peer-replicated lease within the cap is kept, and one beyond it is clamped")
    void aReplicatedLeaseIsClampedToTheSameCap() {
        ServiceInstance within = register(lease(600, 60), RegistrationKind.REPLICATED);
        assertEquals(600, within.lease().durationSecs());
        assertEquals(60, within.lease().renewalIntervalSecs());

        ServiceInstance beyond = register(lease(10_000, 60), RegistrationKind.REPLICATED);
        assertEquals(CAPPED_DURATION_SECS, beyond.lease().durationSecs());
        // A peer asking for the permanent duration gets the defaults, as it always did: see
        // InMemoryServiceRegistryEdgeCasesTest.replicatedLeaseAtThePermanentDurationStillGetsAnOrdinaryLease.
    }

    @Nested
    class Configuration {

        @Test
        @DisplayName("the cap follows the configured default: ten times 45 s is 450 s")
        void theCapFollowsTheConfiguredDefault() {
            registry = newRegistry(RegistrySettings.defaults().withLeaseDefaults(45, 15));

            ServiceInstance stored = register(lease(Integer.MAX_VALUE, Integer.MAX_VALUE), RegistrationKind.DYNAMIC);

            assertEquals(450, stored.lease().durationSecs());
            assertEquals(150, stored.lease().renewalIntervalSecs());
        }

        @Test
        @DisplayName("a non-positive lease default falls back to the default instead of clamping to zero")
        void nonPositiveLeaseDefaultsFallBack() {
            RegistrySettings settings = RegistrySettings.defaults().withLeaseDefaults(0, -1);

            assertEquals(RegistrySettings.DEFAULT_LEASE_DURATION_SECS, settings.defaultLeaseDurationSecs());
            assertEquals(RegistrySettings.DEFAULT_RENEWAL_INTERVAL_SECS, settings.defaultRenewalIntervalSecs());
            assertEquals(CAPPED_DURATION_SECS, settings.maxLeaseDurationSecs());
        }

        @Test
        @DisplayName("the lease cap is ten times the default, not a fixed number")
        void theCapIsTenTimesTheDefault() {
            RegistrySettings settings = RegistrySettings.defaults();

            assertEquals(RegistrySettings.MAX_LEASE_DURATION_MULTIPLIER,
                settings.maxLeaseDurationSecs() / settings.defaultLeaseDurationSecs());
            assertEquals(RegistrySettings.MAX_RENEWAL_INTERVAL_MULTIPLIER,
                settings.maxRenewalIntervalSecs() / settings.defaultRenewalIntervalSecs());
        }
    }

}
