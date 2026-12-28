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

import org.junit.jupiter.api.Test;
import org.zowe.apiml.registry.InMemoryServiceRegistry;
import org.zowe.apiml.registry.RegistrationKind;
import org.zowe.apiml.registry.RegistrySettings;
import org.zowe.apiml.registry.model.DataCenterInfo;
import org.zowe.apiml.registry.model.DiscoveryMetadata;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegistryDiscoveryClientTest {

    private static final long NOW = 1_700_000_000_000L;

    @Test
    void springInstancesExposeTheirTransportScheme() {
        var registry = new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), () -> NOW);
        registry.register(instance("secure", 10010, true), RegistrationKind.DYNAMIC);
        registry.register(instance("nonsecure", 10011, false), RegistrationKind.DYNAMIC);

        var client = new RegistryDiscoveryClient(registry);

        assertEquals("https", client.getInstances("secure").get(0).getScheme());
        assertEquals("http", client.getInstances("nonsecure").get(0).getScheme());
    }

    @Test
    void descriptionNamesTheLocalRegistry() {
        var client = new RegistryDiscoveryClient(
            new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), () -> NOW));

        assertEquals("APIML registry (local)", client.description());
    }

    @Test
    void servicesAreListedLowercasedAndUnknownServicesReturnNoInstances() {
        var registry = new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), () -> NOW);
        registry.register(instance("Gateway", 10010, true), RegistrationKind.DYNAMIC);
        registry.register(instance("Zaas", 10023, true), RegistrationKind.DYNAMIC);

        var client = new RegistryDiscoveryClient(registry);

        assertEquals(List.of("gateway", "zaas"), client.getServices());
        assertTrue(client.getInstances("nosuchservice").isEmpty());
    }

    @Test
    void onlyUpInstancesAreReturned() {
        var registry = new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), () -> NOW);
        registry.register(instance("gateway", 10010, true), RegistrationKind.DYNAMIC);
        registry.register(instance("gateway", 10012, true).toBuilder()
            .instanceId("localhost:gateway:10012")
            .status(InstanceStatus.DOWN)
            .build(), RegistrationKind.DYNAMIC);

        var client = new RegistryDiscoveryClient(registry);

        assertEquals(1, client.getInstances("gateway").size());
        assertEquals(10010, client.getInstances("gateway").get(0).getPort());
    }

    @Test
    void homePageUrlIsCarriedInTheMetadataAndOmittedWhenAbsent() {
        var registry = new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), () -> NOW);
        registry.register(instance("withpage", 10012, true).toBuilder()
            .homePageUrl("https://localhost:10012/withpage/")
            .build(), RegistrationKind.DYNAMIC);
        registry.register(instance("withoutpage", 10013, true), RegistrationKind.DYNAMIC);

        var client = new RegistryDiscoveryClient(registry);

        var withPage = client.getInstances("withpage").get(0);
        assertEquals("https://localhost:10012/withpage/", withPage.getMetadata().get(DiscoveryMetadata.HOME_PAGE_URL));
        assertEquals("UP", withPage.getMetadata().get(DiscoveryMetadata.INSTANCE_STATUS));

        var withoutPage = client.getInstances("withoutpage").get(0);
        assertFalse(withoutPage.getMetadata().containsKey(DiscoveryMetadata.HOME_PAGE_URL));
        assertEquals("UP", withoutPage.getMetadata().get(DiscoveryMetadata.INSTANCE_STATUS));
    }

    @Test
    void anInstanceWithoutASecurePortIsExposedOverHttp() {
        var registry = new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), () -> NOW);
        ServiceInstance plain = ServiceInstance.builder()
            .instanceId("localhost:plain:10014")
            .appName("PLAIN")
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(new org.zowe.apiml.registry.model.PortInfo(10014, true))
            .securePort(null)
            .status(InstanceStatus.UP)
            .lease(Lease.renewable(30, 90, NOW))
            .dataCenterInfo(DataCenterInfo.MY_OWN)
            .build();
        registry.register(plain, RegistrationKind.DYNAMIC);

        var client = new RegistryDiscoveryClient(registry);

        var exposed = client.getInstances("plain").get(0);
        assertEquals(10014, exposed.getPort());
        assertFalse(exposed.isSecure());
        assertEquals("http", exposed.getScheme());
        assertNotNull(exposed.getMetadata());
        assertNull(exposed.getMetadata().get(DiscoveryMetadata.HOME_PAGE_URL));
    }

    private ServiceInstance instance(String serviceId, int port, boolean secure) {
        return ServiceInstance.builder()
            .instanceId("localhost:" + serviceId + ":" + port)
            .appName(serviceId)
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(port, !secure)
            .securePort(port, secure)
            .status(InstanceStatus.UP)
            .lease(Lease.renewable(30, 90, NOW))
            .build();
    }

}
