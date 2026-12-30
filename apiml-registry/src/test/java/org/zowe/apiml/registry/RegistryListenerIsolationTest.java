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

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A listener that throws must not make a completed write look failed, and must not skip the listeners after it
 * (notably the replication listener).
 */
class RegistryListenerIsolationTest {

    private static final long NOW = 1_700_000_000_000L;

    private final List<RegistryEvent> seen = new ArrayList<>();
    private long now = NOW;

    private ServiceInstance instance(String service, int port) {
        return ServiceInstance.builder()
            .instanceId("localhost:" + service + ":" + port)
            .appName(service.toUpperCase())
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(port, true)
            .vipAddress(service)
            .status(InstanceStatus.UP)
            .lease(Lease.renewable(30, 90, now))
            .build();
    }

    private InMemoryServiceRegistry registryWithAThrowingFirstListener() {
        InMemoryServiceRegistry registry =
            new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), () -> now);
        registry.addListener(event -> {
            throw new IllegalStateException("a listener that fails");
        });
        registry.addListener(seen::add);
        return registry;
    }

    @Test
    @DisplayName("a throwing listener does not fail or roll back the registration; later listeners still see it")
    void throwingListenerDoesNotBreakRegistration() {
        InMemoryServiceRegistry registry = registryWithAThrowingFirstListener();

        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);

        assertTrue(registry.instance("GATEWAY", "localhost:gateway:10010").isPresent());
        assertTrue(seen.stream().anyMatch(event -> event instanceof RegistryEvent.InstanceRegistered),
            "the replication listener after the throwing one was skipped");
    }

    @Test
    @DisplayName("a throwing listener does not abort the eviction sweep")
    void throwingListenerDoesNotAbortEviction() {
        InMemoryServiceRegistry registry = new InMemoryServiceRegistry(
            RegistrySettings.defaults().withSelfPreservation(false), List.of(), () -> now);
        registry.addListener(event -> {
            throw new IllegalStateException("a listener that fails");
        });
        registry.addListener(seen::add);
        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
        registry.register(instance("catalog", 10011), RegistrationKind.DYNAMIC);

        now += 10 * 60 * 1000;
        int evicted = registry.evict(0);

        // Self-preservation limits one sweep to 15% of the registry, so exactly one of the two goes.
        assertEquals(1, evicted, "the cancellation must happen despite the throwing listener");
        assertEquals(1, registry.size());
        assertEquals(1, seen.stream().filter(event -> event instanceof RegistryEvent.InstanceCancelled).count());
    }
}
