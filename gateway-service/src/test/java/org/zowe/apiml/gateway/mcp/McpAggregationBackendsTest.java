/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.mcp;

import com.netflix.appinfo.InstanceInfo;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.ReactiveDiscoveryClient;
import org.springframework.cloud.netflix.eureka.EurekaServiceInstance;
import org.zowe.apiml.mcp.McpServiceMetadata;
import reactor.core.publisher.Flux;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class McpAggregationBackendsTest {

    private final ReactiveDiscoveryClient discoveryClient = mock(ReactiveDiscoveryClient.class);
    private final McpAggregationBackends backends = new McpAggregationBackends(discoveryClient);

    private static EurekaServiceInstance instance(
        String serviceId, String instanceId, InstanceInfo.InstanceStatus status, Map<String, String> metadata
    ) {
        InstanceInfo info = InstanceInfo.Builder.newBuilder()
            .setAppName(serviceId)
            .setInstanceId(instanceId)
            .setHostName("localhost")
            .setPort(8080)
            .setStatus(status)
            .setMetadata(metadata)
            .build();
        return new EurekaServiceInstance(info);
    }

    private static Map<String, String> metadata(boolean mcpEnabled, String path) {
        Map<String, String> metadata = new HashMap<>();
        if (mcpEnabled) {
            metadata.put(McpServiceMetadata.MCP_ENABLED, "true");
        }
        if (path != null) {
            metadata.put(McpServiceMetadata.MCP_PATH, path);
        }
        return metadata;
    }

    private void services(Map<String, List<ServiceInstance>> instances) {
        when(discoveryClient.getServices()).thenReturn(Flux.fromIterable(instances.keySet()));
        when(discoveryClient.getInstances(anyString()))
            .thenAnswer(invocation -> Flux.fromIterable(instances.getOrDefault(invocation.getArgument(0), List.of())));
    }

    @Test
    void givenMcpEnabledUpInstances_whenDiscover_thenReturnSortedBackends() {
        Map<String, List<ServiceInstance>> instances = new HashMap<>();
        instances.put("svcb", List.of(instance("svcb", "b-1", InstanceInfo.InstanceStatus.UP,
            metadata(true, "/svcb/api/v1/mcp"))));
        instances.put("svca", List.of(instance("svca", "a-1", InstanceInfo.InstanceStatus.UP,
            metadata(true, "/svca/api/v1/mcp"))));
        services(instances);

        List<McpAggregationBackend> discovered = backends.discover().block();

        assertEquals(List.of(
            new McpAggregationBackend("svca", "/svca/api/v1/mcp"),
            new McpAggregationBackend("svcb", "/svcb/api/v1/mcp")), discovered);
    }

    @Test
    void givenNotUpInstances_whenDiscover_thenIgnoreThem() {
        Map<String, List<ServiceInstance>> instances = new HashMap<>();
        instances.put("svca", List.of(instance("svca", "a-1", InstanceInfo.InstanceStatus.DOWN,
            metadata(true, "/svca/api/v1/mcp"))));
        instances.put("svcb", List.of(instance("svcb", "b-1", InstanceInfo.InstanceStatus.STARTING,
            metadata(true, "/svcb/api/v1/mcp"))));
        services(instances);

        assertTrue(backends.discover().block().isEmpty());
    }

    @Test
    void givenNotMcpEnabledOrInvalidPath_whenDiscover_thenIgnoreThem() {
        Map<String, List<ServiceInstance>> instances = new HashMap<>();
        instances.put("plain", List.of(instance("plain", "p-1", InstanceInfo.InstanceStatus.UP,
            metadata(false, "/plain/api/v1/mcp"))));
        instances.put("nopath", List.of(instance("nopath", "n-1", InstanceInfo.InstanceStatus.UP,
            metadata(true, null))));
        instances.put("foreignpath", List.of(instance("foreignpath", "f-1", InstanceInfo.InstanceStatus.UP,
            metadata(true, "/other/api/v1/mcp"))));
        services(instances);

        assertTrue(backends.discover().block().isEmpty());
    }

    @Test
    void givenDownAndUpInstancesOfOneService_whenDiscover_thenUseTheFirstUpInstanceWithAValidPath() {
        Map<String, List<ServiceInstance>> instances = new HashMap<>();
        instances.put("svca", List.of(
            instance("svca", "a-down", InstanceInfo.InstanceStatus.DOWN, metadata(true, "/svca/down/mcp")),
            instance("svca", "a-invalid", InstanceInfo.InstanceStatus.UP, metadata(true, "/other/api/v1/mcp")),
            instance("svca", "a-up", InstanceInfo.InstanceStatus.UP, metadata(true, "/svca/api/v1/mcp")),
            instance("svca", "a-second", InstanceInfo.InstanceStatus.UP, metadata(true, "/svca/other/mcp"))
        ));
        services(instances);

        assertEquals(List.of(new McpAggregationBackend("svca", "/svca/api/v1/mcp")), backends.discover().block());
    }

    @Test
    void givenServiceInMixedCase_whenDiscover_thenBackendServiceIdIsLowerCase() {
        Map<String, List<ServiceInstance>> instances = new HashMap<>();
        instances.put("SvcA", List.of(instance("SvcA", "a-1", InstanceInfo.InstanceStatus.UP,
            metadata(true, "/svca/api/v1/mcp"))));
        services(instances);

        List<McpAggregationBackend> discovered = backends.discover().block();

        assertEquals(1, discovered.size());
        assertEquals("svca", discovered.get(0).serviceId());
        assertEquals("/svca/api/v1/mcp", discovered.get(0).path());
    }

    @Test
    void givenNoServices_whenDiscover_thenReturnEmptyList() {
        when(discoveryClient.getServices()).thenReturn(Flux.empty());

        assertTrue(backends.discover().block().isEmpty());
    }

}
