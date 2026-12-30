/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.discovery.registry;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.registry.InMemoryServiceRegistry;
import org.zowe.apiml.registry.RegistrationKind;
import org.zowe.apiml.registry.RegistrySettings;
import org.zowe.apiml.registry.ServiceRegistry;
import org.zowe.apiml.registry.model.Applications;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The version the integration startup check reads on every instance.
 * <p>
 * {@code RegistryVersionEndpoint} reports the local registry's monotonic {@code Applications.version()}, which
 * starts at 1 in {@code InMemoryServiceRegistry} and advances on every registry mutation. It no longer derives a
 * count of UP instances from {@code Applications.appsHashCode()}; every APIML endpoint reports the same
 * monotonic sequence so the startup check can compare them between instances.
 * <p>
 * The client-side half of the same contract is pinned by
 * {@code RegistryClientVersionEndpointTest} in {@code apiml-registry-client-spring}.
 */
class RegistryVersionEndpointTest {

    private InMemoryServiceRegistry registry;
    private RegistryVersionEndpoint endpoint;

    private void freshRegistry() {
        registry = new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), System::currentTimeMillis);
        endpoint = new RegistryVersionEndpoint(registry);
    }

    @Test
    @DisplayName("An empty registry reports its initial version of 1")
    void thenAnEmptyRegistryStartsWithVersionOne() {
        freshRegistry();

        assertEquals(1L, registry.applications().version());
        assertEquals(registry.applications().version(), endpoint.status().getVersion());
        assertEquals(1L, endpoint.status().getVersion());
    }

    @Test
    @DisplayName("The endpoint reports Applications.version() exactly, not the count of UP instances")
    void thenTheRegistryVersionIsReported() {
        freshRegistry();
        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
        registry.register(instance("zaas", 10023), RegistrationKind.DYNAMIC);
        registry.register(instance("catalog", 10014), RegistrationKind.DYNAMIC);

        long reported = endpoint.status().getVersion();

        assertEquals(registry.applications().version(), reported,
            "the endpoint reports the local registry's monotonic version");
        assertEquals(4L, reported, "initial version 1 plus three registry mutations");
        assertNotEquals(3L, reported, "the value is not the count of UP instances");
    }

    @Test
    @DisplayName("The reported version advances monotonically when the registry changes")
    void thenTheVersionIsMonotonic() {
        freshRegistry();
        long initial = endpoint.status().getVersion();

        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
        long afterRegister = endpoint.status().getVersion();

        registry.register(instance("zaas", 10023), RegistrationKind.DYNAMIC);
        long afterSecondRegister = endpoint.status().getVersion();

        registry.cancel("GATEWAY", "localhost:gateway:10010", false);
        long afterCancel = endpoint.status().getVersion();

        assertEquals(registry.applications().version(), afterCancel);
        assertEquals(initial + 1, afterRegister);
        assertEquals(afterRegister + 1, afterSecondRegister);
        assertEquals(afterSecondRegister + 1, afterCancel);
        assertNotEquals(initial, afterRegister);
    }

    @Test
    @DisplayName("A DOWN registration still advances the version - status is not part of the definition")
    void thenStatusDoesNotAffectTheVersion() {
        freshRegistry();
        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
        registry.register(instance("zaas", 10023).toBuilder().status(InstanceStatus.DOWN).build(),
            RegistrationKind.DYNAMIC);

        long reported = endpoint.status().getVersion();

        assertEquals(registry.applications().version(), reported);
        assertEquals(3L, reported, "both registrations advance the registry version");
    }

    @Test
    @DisplayName("A missing registry snapshot reports -1, which the startup check treats as 'not ready'")
    void thenNullApplicationsReportsNotReady() {
        ServiceRegistry serviceRegistry = mock(ServiceRegistry.class);
        when(serviceRegistry.applications()).thenReturn(null);

        assertEquals(-1L, new RegistryVersionEndpoint(serviceRegistry).status().getVersion());
    }

    @Test
    @DisplayName("A snapshot without a version reports -1")
    void thenNullVersionReportsNotReady() {
        ServiceRegistry serviceRegistry = mock(ServiceRegistry.class);
        when(serviceRegistry.applications()).thenReturn(new Applications(List.of(), null, "UP_0_"));

        assertEquals(-1L, new RegistryVersionEndpoint(serviceRegistry).status().getVersion());
    }

    @Test
    @DisplayName("A pre-snapshot version of 0 reports -1")
    void thenZeroVersionReportsNotReady() {
        ServiceRegistry serviceRegistry = mock(ServiceRegistry.class);
        when(serviceRegistry.applications()).thenReturn(new Applications(List.of(), 0L, "UP_0_"));

        assertEquals(-1L, new RegistryVersionEndpoint(serviceRegistry).status().getVersion());
    }

    private static ServiceInstance instance(String service, int port) {
        return ServiceInstance.builder()
            .instanceId("localhost:" + service + ":" + port)
            .appName(service.toUpperCase())
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(port, true)
            .vipAddress(service)
            .status(InstanceStatus.UP)
            .lease(Lease.renewable(30, 90, System.currentTimeMillis()))
            .build();
    }

}
