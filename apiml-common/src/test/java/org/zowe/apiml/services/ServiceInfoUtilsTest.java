/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.services;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.config.ApiInfo;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServiceInfoUtilsTest {

    private static ServiceInstance instance(String id, int port, boolean secure) {
        return ServiceInstance.builder()
            .instanceId(id)
            .appName("service")
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(port, !secure)
            .securePort(port, secure)
            .homePageUrl("https://localhost:" + port + "/service/")
            .healthCheckUrl("http://localhost:" + port + "/service/health")
            .secureHealthCheckUrl("https://localhost:" + port + "/service/health")
            .status(InstanceStatus.UP)
            .putMetadata("apiml.service.title", "Service")
            .putMetadata("os.name", "z/OS")
            .build();
    }

    @Test
    @DisplayName("secure instances advertise https, the secure port and the secure health check")
    void secureInstanceUsesSecureValues() {
        Map<String, ServiceInfo.Instances> instances = ServiceInfoUtils.getInstances(
            List.of(instance("localhost:service:10010", 10010, true)));

        ServiceInfo.Instances info = instances.get("localhost:service:10010");
        assertEquals("https", info.getProtocol());
        assertEquals(10010, info.getPort());
        assertEquals("https://localhost:10010/service/health", info.getHealthCheckUrl());
        assertEquals("localhost", info.getHostname());
        assertEquals("127.0.0.1", info.getIpAddr());
        assertEquals("https://localhost:10010/service/", info.getHomePageUrl());
        assertEquals(Map.of("os.name", "z/OS"), info.getCustomMetadata());
        assertFalse(info.getCustomMetadata().containsKey("apiml.service.title"));
    }

    @Test
    @DisplayName("plain instances advertise http and the plain port; null entries are ignored")
    void plainInstanceUsesPlainValues() {
        Map<String, ServiceInfo.Instances> instances = ServiceInfoUtils.getInstances(
            Arrays.asList(null, instance("localhost:plain:10011", 10011, false)));

        assertEquals(1, instances.size());
        ServiceInfo.Instances info = instances.get("localhost:plain:10011");
        assertEquals("http", info.getProtocol());
        assertEquals(10011, info.getPort());
        assertEquals("http://localhost:10011/service/health", info.getHealthCheckUrl());
    }

    @Test
    @DisplayName("an instance without a secure port is treated as plain")
    void missingSecurePortIsPlain() {
        ServiceInstance noSecure = ServiceInstance.builder()
            .instanceId("localhost:nosecure:10012")
            .appName("service")
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(new org.zowe.apiml.registry.model.PortInfo(10012, true))
            .build();

        ServiceInfo.Instances info = ServiceInfoUtils.getInstances(List.of(noSecure))
            .get("localhost:nosecure:10012");

        assertEquals("http", info.getProtocol());
        assertEquals(10012, info.getPort());
    }

    @Test
    @DisplayName("the base path joins the service id and the API gateway URL")
    void basePathComposesServiceIdAndGatewayUrl() {
        ApiInfo apiInfo = new ApiInfo("org.zowe.enabler.java", "api/v1", "1.0.0", "https://x", null, null);

        assertEquals("/service/api/v1",
            ServiceInfoUtils.getBasePath(apiInfo, instance("localhost:service:10010", 10010, true)));
    }

    @Test
    @DisplayName("versions parse from 1, 2 or 3 dot-separated numbers")
    void versionsParse() {
        assertEquals(1, ServiceInfoUtils.getVersion("1").getMajorVersion());
        assertEquals(0, ServiceInfoUtils.getVersion("1").getMinorVersion());
        assertEquals(0, ServiceInfoUtils.getVersion("1").getPatchLevel());
        assertEquals(1, ServiceInfoUtils.getVersion("1.2").getMajorVersion());
        assertEquals(2, ServiceInfoUtils.getVersion("1.2").getMinorVersion());
        assertEquals(0, ServiceInfoUtils.getVersion("1.2").getPatchLevel());
        assertEquals(1, ServiceInfoUtils.getVersion("1.2.3").getMajorVersion());
        assertEquals(2, ServiceInfoUtils.getVersion("1.2.3").getMinorVersion());
        assertEquals(3, ServiceInfoUtils.getVersion("1.2.3").getPatchLevel());
    }

    @Test
    @DisplayName("an unknown or non-numeric version maps to zeros rather than failing")
    void unknownAndInvalidVersionsMapToZero() {
        assertEquals(0, ServiceInfoUtils.getVersion(null).getMajorVersion());
        assertEquals(0, ServiceInfoUtils.getVersion(null).getMinorVersion());
        assertEquals(0, ServiceInfoUtils.getVersion(null).getPatchLevel());
        assertEquals(0, ServiceInfoUtils.getVersion("x.y.z").getMajorVersion());
        assertEquals(0, ServiceInfoUtils.getVersion("x.y.z").getMinorVersion());
        assertEquals(0, ServiceInfoUtils.getVersion("x.y.z").getPatchLevel());
    }

    @Test
    @DisplayName("custom metadata keeps only the keys outside the apiml namespace")
    void customMetadataFiltersApimlKeys() {
        Map<String, String> filtered = ServiceInfoUtils.getCustomMetadata(
            Map.of("apiml.service.title", "T", "external.key", "keep"));

        assertEquals(Map.of("external.key", "keep"), filtered);
    }

    @Test
    @DisplayName("the overall status is UP when any instance is up and DOWN otherwise")
    void statusAggregatesInstances() {
        ServiceInstance up = instance("localhost:up:10010", 10010, true);
        ServiceInstance down = ServiceInstance.builder()
            .instanceId("localhost:down:10011")
            .appName("service")
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(10011, true)
            .status(InstanceStatus.DOWN)
            .build();

        assertEquals(InstanceStatus.UP, ServiceInfoUtils.getStatus(List.of(up, down)));
        assertEquals(InstanceStatus.DOWN, ServiceInfoUtils.getStatus(List.of(down)));
        assertTrue(ServiceInfoUtils.getStatus(List.of(down)) == InstanceStatus.DOWN);
    }

}
