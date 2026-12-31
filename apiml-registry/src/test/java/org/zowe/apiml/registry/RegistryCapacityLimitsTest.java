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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * R-7: the registry caps how many instances one application may hold and how many metadata entries one instance
 * may declare. A write over a limit is refused with {@link RegistryCapacityExceededException} - the adapters answer
 * HTTP 400 - and leaves the registry, the renewal counters, the version and the delta exactly as they were.
 */
class RegistryCapacityLimitsTest {

    private static final long T0 = 1_700_000_000_000L;
    private static final String APP = "GATEWAY";

    private long now;
    private List<RegistryEvent> events;
    private InMemoryServiceRegistry registry;

    @BeforeEach
    void setUp() {
        now = T0;
        events = new ArrayList<>();
        registry = newRegistry(RegistrySettings.defaults());
    }

    private InMemoryServiceRegistry newRegistry(RegistrySettings settings) {
        InMemoryServiceRegistry created = new InMemoryServiceRegistry(settings, List.of(), () -> now);
        created.addListener(events::add);
        return created;
    }

    private static ServiceInstance instance(String app, String id, Map<String, String> metadata) {
        return ServiceInstance.builder()
            .instanceId(id)
            .appName(app)
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(10010, true)
            .vipAddress(app.toLowerCase(java.util.Locale.ROOT))
            .status(InstanceStatus.UP)
            .metadata(metadata)
            .lease(Lease.renewable(30, 90, T0))
            .build();
    }

    private static ServiceInstance instance(String id) {
        return instance(APP, id, Map.of());
    }

    private static Map<String, String> metadata(int entries) {
        Map<String, String> metadata = new LinkedHashMap<>();
        for (int i = 0; i < entries; i++) {
            metadata.put("apiml.test.key" + i, "value" + i);
        }
        return metadata;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, ?> applicationMaps(InMemoryServiceRegistry target) throws Exception {
        var field = InMemoryServiceRegistry.class.getDeclaredField("registry");
        field.setAccessible(true);
        return (Map<String, ?>) field.get(target);
    }

    @Nested
    class InstancesPerApplication {

        private InMemoryServiceRegistry limitedTo(int instances) {
            return newRegistry(RegistrySettings.defaults()
                .withLimits(instances, RegistrySettings.DEFAULT_MAX_METADATA_ENTRIES));
        }

        @Test
        @DisplayName("an application at the instance limit refuses one more instance and stores nothing")
        void refusesOneMoreInstance() {
            registry = limitedTo(2);
            registry.register(instance("localhost:gateway:1"), RegistrationKind.DYNAMIC);
            registry.register(instance("localhost:gateway:2"), RegistrationKind.DYNAMIC);
            int eventsBefore = events.size();
            long versionBefore = registry.version();
            int expectedBefore = registry.expectedClientsSendingRenews();

            RegistryCapacityExceededException refused = assertThrows(RegistryCapacityExceededException.class,
                () -> registry.register(instance("localhost:gateway:3"), RegistrationKind.DYNAMIC));

            assertTrue(refused.getMessage().contains("apiml.registry.maxInstancesPerApp"));
            assertEquals(2, registry.size());
            assertTrue(registry.instance(APP, "localhost:gateway:3").isEmpty());
            assertEquals(eventsBefore, events.size(), "a refused registration publishes no event");
            assertEquals(versionBefore, registry.version(), "a refused registration does not advance the version");
            assertEquals(expectedBefore, registry.expectedClientsSendingRenews());
            assertEquals(2, registry.delta().applications().get(0).instances().size(),
                "a refused registration does not enter the delta queue");
        }

        @Test
        @DisplayName("re-registering an instance the application already holds is allowed at the limit")
        void reRegisteringAnInstanceAtTheLimitIsAllowed() {
            registry = limitedTo(1);
            registry.register(instance("localhost:gateway:1"), RegistrationKind.DYNAMIC);

            registry.register(instance("localhost:gateway:1").toBuilder().hostName("updated-host").build(),
                RegistrationKind.DYNAMIC);

            assertEquals(1, registry.size());
            assertEquals("updated-host", registry.instance(APP, "localhost:gateway:1").orElseThrow().hostName());
        }

        @Test
        @DisplayName("the instance limit applies per application, not to the registry as a whole")
        void limitIsPerApplication() {
            registry = limitedTo(1);
            registry.register(instance("localhost:gateway:1"), RegistrationKind.DYNAMIC);

            registry.register(instance("CATALOG", "localhost:catalog:1", Map.of()), RegistrationKind.DYNAMIC);

            assertEquals(1, registry.application(APP).orElseThrow().instances().size());
            assertEquals(1, registry.application("CATALOG").orElseThrow().instances().size());
        }

        @Test
        @DisplayName("a registration replicated from a peer is subject to the instance limit too")
        void peerReplicationIsLimited() {
            registry = limitedTo(1);
            registry.register(instance("localhost:gateway:1"), RegistrationKind.DYNAMIC);

            assertThrows(RegistryCapacityExceededException.class,
                () -> registry.register(instance("localhost:gateway:2"), RegistrationKind.REPLICATED));
            assertEquals(1, registry.size());
        }

        @Test
        @DisplayName("the default instance limit is far above any real application")
        void defaultIsFarAboveRealUse() {
            assertEquals(1000, RegistrySettings.defaults().maxInstancesPerApp());
        }
    }

    @Nested
    class MetadataEntries {

        @Test
        @DisplayName("an instance with the metadata limit is accepted and one more metadata entry is refused")
        void registrationBeyondTheMetadataLimitIsRefused() {
            registry = newRegistry(RegistrySettings.defaults().withLimits(
                RegistrySettings.DEFAULT_MAX_INSTANCES_PER_APP, 2));
            registry.register(instance(APP, "localhost:gateway:1", metadata(2)), RegistrationKind.DYNAMIC);
            long versionBefore = registry.version();

            RegistryCapacityExceededException refused = assertThrows(RegistryCapacityExceededException.class,
                () -> registry.register(instance(APP, "localhost:gateway:2", metadata(3)),
                    RegistrationKind.DYNAMIC));

            assertTrue(refused.getMessage().contains("apiml.registry.maxMetadataEntries"));
            assertTrue(registry.instance(APP, "localhost:gateway:2").isEmpty());
            assertEquals(1, registry.size());
            assertEquals(versionBefore, registry.version());
        }

        @Test
        @DisplayName("a refused registration of a new application leaves no application entry behind")
        void refusedRegistrationOfANewApplicationLeavesNoApplicationEntry() throws Exception {
            registry = newRegistry(RegistrySettings.defaults().withLimits(
                RegistrySettings.DEFAULT_MAX_INSTANCES_PER_APP, 2));

            for (int i = 0; i < 50; i++) {
                String app = "PROBE" + i;
                assertThrows(RegistryCapacityExceededException.class,
                    () -> registry.register(instance(app, "localhost:probe:1", metadata(3)),
                        RegistrationKind.DYNAMIC));
            }

            assertEquals(0, applicationMaps(registry).size(),
                "a refused registration must not leave an empty application entry in the registry");
        }

        @Test
        @DisplayName("a metadata update that would exceed the limit is refused and stores nothing")
        void metadataUpdateBeyondTheLimitIsRefused() {
            registry = newRegistry(RegistrySettings.defaults().withLimits(
                RegistrySettings.DEFAULT_MAX_INSTANCES_PER_APP, 2));
            registry.register(instance(APP, "localhost:gateway:1", metadata(1)), RegistrationKind.DYNAMIC);
            long versionBefore = registry.version();
            int eventsBefore = events.size();

            RegistryCapacityExceededException refused = assertThrows(RegistryCapacityExceededException.class,
                () -> registry.updateMetadata(APP, "localhost:gateway:1", Map.of("extra1", "a", "extra2", "b")));

            assertTrue(refused.getMessage().contains("apiml.registry.maxMetadataEntries"));
            assertEquals(metadata(1), registry.instance(APP, "localhost:gateway:1").orElseThrow().metadata(),
                "the stored metadata is untouched");
            assertEquals(versionBefore, registry.version());
            assertEquals(eventsBefore, events.size());
        }

        @Test
        @DisplayName("a metadata update that stays within the limit is applied")
        void metadataUpdateWithinTheLimitIsApplied() {
            registry = newRegistry(RegistrySettings.defaults().withLimits(
                RegistrySettings.DEFAULT_MAX_INSTANCES_PER_APP, 2));
            registry.register(instance(APP, "localhost:gateway:1", metadata(1)), RegistrationKind.DYNAMIC);

            assertTrue(registry.updateMetadata(APP, "localhost:gateway:1", Map.of("apiml.test.key0", "changed")));

            ServiceInstance stored = registry.instance(APP, "localhost:gateway:1").orElseThrow();
            assertEquals("changed", stored.metadata().get("apiml.test.key0"));
            assertEquals(1, stored.metadata().size());
        }

        @Test
        @DisplayName("the default metadata limit is far above any real registration")
        void defaultIsFarAboveRealUse() {
            assertEquals(256, RegistrySettings.defaults().maxMetadataEntries());
        }
    }

    @Nested
    class Configuration {

        @Test
        @DisplayName("a non-positive limit falls back to the default instead of switching the cap off")
        void nonPositiveLimitsFallBackToDefaults() {
            RegistrySettings settings = RegistrySettings.defaults().withLimits(0, -1);

            assertEquals(RegistrySettings.DEFAULT_MAX_INSTANCES_PER_APP, settings.maxInstancesPerApp());
            assertEquals(RegistrySettings.DEFAULT_MAX_METADATA_ENTRIES, settings.maxMetadataEntries());
        }

        @Test
        @DisplayName("the limits are per settings object, so a registry built with defaults keeps the defaults")
        void defaultsAreUnchangedByALimitedRegistry() {
            registry = newRegistry(RegistrySettings.defaults().withLimits(1, 1));
            registry.register(instance(APP, "localhost:gateway:1", metadata(1)), RegistrationKind.DYNAMIC);

            assertFalse(RegistrySettings.defaults().maxInstancesPerApp() == 1);
            assertEquals(RegistrySettings.DEFAULT_MAX_METADATA_ENTRIES,
                RegistrySettings.defaults().maxMetadataEntries());
        }
    }

}
