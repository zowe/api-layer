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
import org.zowe.apiml.registry.spi.RegistrationInterceptor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * R-1: a permanent registration (core, static, self) belongs to this node, not to whoever holds a trusted
 * certificate on the Discovery port. Neither a client nor a peer may replace, cancel, override or rewrite one,
 * and a registrant cannot pin an entry with a {@code lastDirtyTimestamp} beyond the accepted clock skew.
 */
class RegistryWriteProtectionTest {

    private static final long T0 = 1_700_000_000_000L;
    private static final String APP = "GATEWAY";
    private static final String ID = "localhost:gateway:10010";

    private long now;
    private InMemoryServiceRegistry registry;
    private List<RegistryEvent> events;

    @BeforeEach
    void setUp() {
        now = T0;
        events = new ArrayList<>();
        registry = new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), () -> now);
        registry.addListener(events::add);
    }

    private ServiceInstance instance(String host) {
        return ServiceInstance.builder()
            .instanceId(ID)
            .appName(APP)
            .hostName(host)
            .ipAddr("127.0.0.1")
            .port(10010, true)
            .vipAddress("gateway")
            .status(InstanceStatus.UP)
            .lease(Lease.renewable(30, 90, now))
            .build();
    }

    private ServiceInstance stored() {
        return registry.instance(APP, ID).orElseThrow();
    }

    @Nested
    class Register {

        @Test
        @DisplayName("a client registration cannot replace a core registration")
        void clientCannotReplaceCore() {
            registry.register(instance("core-host"), RegistrationKind.CORE);
            long version = registry.version();

            registry.register(instance("evil-client"), RegistrationKind.DYNAMIC);

            assertEquals("core-host", stored().hostName(), "the takeover must not be stored");
            assertTrue(stored().lease().permanent(), "the entry must stay a permanent one");
            assertEquals(version, registry.version(), "an ignored write is not a change and must not replicate");
        }

        @Test
        @DisplayName("a client registration cannot replace a static registration")
        void clientCannotReplaceStatic() {
            registry.register(instance("static-host"), RegistrationKind.STATIC);

            registry.register(instance("evil-client"), RegistrationKind.DYNAMIC);

            assertEquals("static-host", stored().hostName());
            assertTrue(stored().lease().permanent());
        }

        @Test
        @DisplayName("a peer cannot replace a self registration")
        void peerCannotReplaceSelf() {
            registry.register(instance("discovery-host"), RegistrationKind.SELF);

            registry.register(instance("evil-peer"), RegistrationKind.REPLICATED);
            registry.register(instance("evil-reconciled"), RegistrationKind.RECONCILED);

            assertEquals("discovery-host", stored().hostName());
            assertTrue(stored().lease().permanent());
        }

        @Test
        @DisplayName("a permanent writer still replaces a permanent entry - the node owns its definitions")
        void permanentWriterMayReplace() {
            registry.register(instance("core-v1"), RegistrationKind.CORE);

            registry.register(instance("core-v2"), RegistrationKind.CORE);

            assertEquals("core-v2", stored().hostName());
            assertTrue(stored().lease().permanent());
        }

        @Test
        @DisplayName("a static definition still replaces a dynamic registration of the same instance id")
        void staticDefinitionStillWinsOverDynamic() {
            // A dynamic registration carries the client's wall clock; the static definition carries 0.
            registry.register(instance("dynamic-host").toBuilder().lastDirtyTimestamp(now).build(),
                RegistrationKind.DYNAMIC);

            registry.register(instance("static-host"), RegistrationKind.STATIC);

            assertEquals("static-host", stored().hostName(),
                "a permanent definition takes ownership regardless of the timestamps");
            assertTrue(stored().lease().permanent());
        }
    }

    @Nested
    class Cancel {

        @Test
        @DisplayName("a client cancel of a permanent entry is acknowledged and ignored")
        void clientCannotCancelAPermanentEntry() {
            registry.register(instance("static-host"), RegistrationKind.STATIC);

            assertTrue(registry.cancel(APP, ID, false), "acknowledged, as a replicated cancel always was");
            assertTrue(registry.instance(APP, ID).isPresent(), "the static definition must stay in the registry");
            assertEquals(1, registry.size());
        }

        @Test
        void peerCancelOfAPermanentEntryIsStillIgnored() {
            registry.register(instance("core-host"), RegistrationKind.CORE);

            assertTrue(registry.cancel(APP, ID, true));
            assertTrue(registry.instance(APP, ID).isPresent());
        }

        @Test
        void aDynamicRegistrationIsStillCancellable() {
            registry.register(instance("dynamic-host"), RegistrationKind.DYNAMIC);

            assertTrue(registry.cancel(APP, ID, false));
            assertTrue(registry.instance(APP, ID).isEmpty());
        }

        @Test
        @DisplayName("the owner of the definition removes it - the static definition reload path")
        void removeOwnedRemovesAPermanentEntry() {
            registry.register(instance("static-host"), RegistrationKind.STATIC);

            assertTrue(registry.removeOwned(APP, ID));
            assertTrue(registry.instance(APP, ID).isEmpty());
            assertEquals(0, registry.size());
            assertFalse(registry.removeOwned(APP, ID), "a second removal finds nothing");
        }
    }

    @Nested
    class StatusOverride {

        @Test
        @DisplayName("a client cannot pull a core registration out of service")
        void clientCannotOverrideTheStatusOfAPermanentEntry() {
            registry.register(instance("core-host"), RegistrationKind.CORE);

            assertTrue(registry.overrideStatus(APP, ID, InstanceStatus.OUT_OF_SERVICE, false));

            assertEquals(InstanceStatus.UP, stored().effectiveStatus());
            assertEquals(InstanceStatus.UNKNOWN, stored().overriddenStatus(), "no override may be left behind");
        }

        @Test
        void peerCannotOverrideTheStatusOfAPermanentEntryEither() {
            registry.register(instance("core-host"), RegistrationKind.CORE);

            assertTrue(registry.overrideStatus(APP, ID, InstanceStatus.OUT_OF_SERVICE, true));

            assertEquals(InstanceStatus.UP, stored().effectiveStatus());
            assertEquals(InstanceStatus.UNKNOWN, stored().overriddenStatus());
        }

        @Test
        @DisplayName("an override on a throwaway application with a core instance id does not reach the core entry")
        void anOverrideOnAnotherApplicationCannotPinTheCoreEntry() {
            registry.register(instance("core-host"), RegistrationKind.CORE);
            // A client registers a dynamic instance under another application with the core instance's id
            // and takes it out of service.
            registry.register(instance("evil-client").toBuilder().appName("EVIL").build(),
                RegistrationKind.DYNAMIC);
            assertTrue(registry.overrideStatus("EVIL", ID, InstanceStatus.OUT_OF_SERVICE, false));

            // Any trusted certificate can renew the core instance's id.
            assertTrue(registry.renew(APP, ID, false));

            assertEquals(InstanceStatus.UP, stored().effectiveStatus(),
                "an override applies to the application and instance it was set on");
            assertEquals(InstanceStatus.UNKNOWN, stored().overriddenStatus());

            // A core re-registration does not pick it up either.
            registry.register(instance("core-host"), RegistrationKind.CORE);
            assertEquals(InstanceStatus.UP, stored().effectiveStatus());
            assertEquals(InstanceStatus.UNKNOWN, stored().overriddenStatus());

            // And the core entry stays healthy once the other application's registration is gone.
            assertTrue(registry.cancel("EVIL", ID, false));
            assertTrue(registry.renew(APP, ID, false));
            assertEquals(InstanceStatus.UP, stored().effectiveStatus());
        }

        @Test
        @DisplayName("two dynamic applications with the same instance id carry independent overrides")
        void overridesOfTwoDynamicApplicationsWithTheSameInstanceIdAreIndependent() {
            registry.register(instance("client-a"), RegistrationKind.DYNAMIC);
            registry.register(instance("client-b").toBuilder().appName("OTHER").build(), RegistrationKind.DYNAMIC);

            assertTrue(registry.overrideStatus("OTHER", ID, InstanceStatus.OUT_OF_SERVICE, false));

            assertEquals(InstanceStatus.OUT_OF_SERVICE,
                registry.instance("OTHER", ID).orElseThrow().effectiveStatus());
            assertEquals(InstanceStatus.UP, stored().effectiveStatus(),
                "the override applies to the application it was set on, not to the same instance id elsewhere");
            assertEquals(InstanceStatus.UNKNOWN, stored().overriddenStatus());

            // Neither a renewal nor a re-registration of the other application's instance picks it up.
            assertTrue(registry.renew(APP, ID, false));
            registry.register(instance("client-a"), RegistrationKind.DYNAMIC);
            assertEquals(InstanceStatus.UP, stored().effectiveStatus());
            assertEquals(InstanceStatus.UNKNOWN, stored().overriddenStatus());

            // Clearing the override on one application does not touch the override held by the other.
            assertTrue(registry.overrideStatus(APP, ID, InstanceStatus.DOWN, false));
            assertTrue(registry.clearStatusOverride("OTHER", ID, InstanceStatus.UP, false));
            assertEquals(InstanceStatus.DOWN, stored().effectiveStatus());
            assertEquals(InstanceStatus.UP, registry.instance("OTHER", ID).orElseThrow().effectiveStatus());
        }

        @Test
        @DisplayName("a static registration starts healthy and drops an override left by a dynamic squatter")
        void aStaticRegistrationDropsAnOverrideLeftByADynamicRegistration() {
            registry.register(instance("squatter"), RegistrationKind.DYNAMIC);
            registry.overrideStatus(APP, ID, InstanceStatus.OUT_OF_SERVICE, false);
            assertEquals(InstanceStatus.OUT_OF_SERVICE, stored().effectiveStatus());

            registry.register(instance("static-host"), RegistrationKind.STATIC);

            assertEquals("static-host", stored().hostName());
            assertEquals(InstanceStatus.UP, stored().effectiveStatus(),
                "the definition's own status, not an override left by a dynamic registration of the same id");
            assertEquals(InstanceStatus.UNKNOWN, stored().overriddenStatus());

            // There is nothing left to clear, so the override cannot come back on a later renewal.
            assertTrue(registry.clearStatusOverride(APP, ID, InstanceStatus.UP, false));
            assertTrue(registry.renew(APP, ID, false));
            assertEquals(InstanceStatus.UP, stored().effectiveStatus());
            assertEquals(InstanceStatus.UNKNOWN, stored().overriddenStatus());
        }
    }

    @Nested
    class Metadata {

        @Test
        @DisplayName("a client cannot rewrite the metadata of a permanent registration")
        void clientCannotUpdateTheMetadataOfAPermanentEntry() {
            registry.register(instance("core-host"), RegistrationKind.CORE);
            long version = registry.version();
            events.clear();

            assertTrue(registry.updateMetadata(APP, ID, Map.of("apiml.authentication.scheme", "bypass")));

            assertFalse(stored().metadata().containsKey("apiml.authentication.scheme"));
            assertEquals(version, registry.version());
            assertTrue(events.isEmpty(), "an ignored write publishes nothing, so nothing is replicated");
        }

        @Test
        void interceptorsAreNotEvenAskedAboutAnIgnoredUpdate() {
            RegistrationInterceptor denyList = instance -> {
                if (instance.metadata().containsKey("k")) {
                    throw new RegistrationRejectedException("must not be consulted for a permanent entry");
                }
                return instance;
            };
            InMemoryServiceRegistry guarded = new InMemoryServiceRegistry(
                RegistrySettings.defaults(), List.of(denyList), () -> now);
            guarded.register(instance("core-host"), RegistrationKind.CORE);

            assertTrue(guarded.updateMetadata(APP, ID, Map.of("k", "v")));

            assertFalse(guarded.instance(APP, ID).orElseThrow().metadata().containsKey("k"));
        }
    }

    @Nested
    class DirtyTimestamp {

        @Test
        @DisplayName("a lastDirtyTimestamp beyond the accepted skew is capped, so the entry cannot be pinned")
        void stickyTimestampIsClamped() {
            registry.register(instance("evil-sticky").toBuilder().lastDirtyTimestamp(Long.MAX_VALUE).build(),
                RegistrationKind.DYNAMIC);

            assertEquals(T0 + InMemoryServiceRegistry.MAX_CLOCK_SKEW_MS, stored().lastDirtyTimestamp(),
                "the stored timestamp must not be able to beat every later registration");

            // The cap bounds the pin to the accepted skew - once that has passed the owner wins again.
            now += InMemoryServiceRegistry.MAX_CLOCK_SKEW_MS + 1;
            registry.register(instance("owner").toBuilder().lastDirtyTimestamp(now).build(),
                RegistrationKind.DYNAMIC);

            assertEquals("owner", stored().hostName(), "the real owner's re-registration must win again");
            assertEquals(now, stored().lastDirtyTimestamp());
        }

        @Test
        void aTimestampInsideTheSkewIsStoredUnchanged() {
            long slightlyAhead = T0 + 5_000;
            registry.register(instance("gateway").toBuilder().lastDirtyTimestamp(slightlyAhead).build(),
                RegistrationKind.DYNAMIC);

            assertEquals(slightlyAhead, stored().lastDirtyTimestamp());
        }

        @Test
        @DisplayName("the status-override timestamp is capped the same way")
        void statusOverrideTimestampIsClamped() {
            registry.register(instance("gateway").toBuilder().lastDirtyTimestamp(T0).build(),
                RegistrationKind.DYNAMIC);

            registry.overrideStatus(APP, ID, InstanceStatus.OUT_OF_SERVICE, Long.MAX_VALUE, false);

            assertEquals(T0 + InMemoryServiceRegistry.MAX_CLOCK_SKEW_MS, stored().lastDirtyTimestamp());
            now += InMemoryServiceRegistry.MAX_CLOCK_SKEW_MS + 1;
            registry.register(instance("owner").toBuilder().lastDirtyTimestamp(now).build(),
                RegistrationKind.DYNAMIC);
            assertEquals(now, stored().lastDirtyTimestamp(), "a registration after the cap still wins");
        }

        @Test
        void clampingCannotOverflowAtTheEndOfTime() {
            assertEquals(Long.MAX_VALUE,
                InMemoryServiceRegistry.clampDirtyTimestamp(Long.MAX_VALUE, Long.MAX_VALUE));
            assertEquals(T0 + InMemoryServiceRegistry.MAX_CLOCK_SKEW_MS,
                InMemoryServiceRegistry.clampDirtyTimestamp(Long.MAX_VALUE, T0));
        }

        @Test
        @DisplayName("a stale registration still cannot overwrite a fresher copy")
        void staleGuardStillApplies() {
            registry.register(instance("fresh").toBuilder().lastDirtyTimestamp(T0 + 5_000).build(),
                RegistrationKind.DYNAMIC);

            registry.register(instance("stale").toBuilder().lastDirtyTimestamp(T0).build(),
                RegistrationKind.DYNAMIC);

            assertEquals("fresh", stored().hostName());
        }
    }

}
