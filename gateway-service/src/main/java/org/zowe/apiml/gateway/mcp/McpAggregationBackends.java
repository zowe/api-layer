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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.ReactiveDiscoveryClient;
import org.springframework.cloud.netflix.eureka.EurekaServiceInstance;
import org.springframework.stereotype.Component;
import org.zowe.apiml.mcp.McpServiceMetadata;
import reactor.core.publisher.Mono;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Discovers the backends of the aggregated MCP endpoint: UP instances of MCP-enabled services
 * that announce a valid {@code apiml.mcp.path}. One backend is kept per service ID (the first UP
 * instance with a valid path in registry order); instances that are not UP, are not MCP-enabled
 * or announce a path belonging to another service are ignored. Backends are returned sorted by
 * their service ID.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class McpAggregationBackends {

    private final ReactiveDiscoveryClient discoveryClient;

    /**
     * @return the backend MCP servers of the Gateway, sorted by their service ID
     */
    public Mono<List<McpAggregationBackend>> discover() {
        return discoveryClient.getServices()
            .map(String::trim)
            .filter(StringUtils::isNotBlank)
            .distinct()
            .flatMap(this::discoverService)
            .collectList()
            .map(McpAggregationBackends::sorted);
    }

    private Mono<McpAggregationBackend> discoverService(String serviceId) {
        return discoveryClient.getInstances(serviceId)
            .filter(McpAggregationBackends::isUp)
            .filter(McpServiceMetadata::isMcpEnabled)
            .mapNotNull(instance -> toBackend(instance, serviceId))
            .next();
    }

    private static McpAggregationBackend toBackend(ServiceInstance instance, String serviceId) {
        String path = McpServiceMetadata.getMcpPath(instance);
        if (path == null) {
            log.debug("MCP-enabled service '{}' does not announce a valid {} path, it is not aggregated",
                serviceId, McpServiceMetadata.MCP_PATH);
            return null;
        }
        return new McpAggregationBackend(serviceId, path);
    }

    /**
     * @param instance service instance from the discovery client
     * @return {@code true} when the instance is registered as UP; instances that do not come from
     *     Eureka carry no health status and are treated as UP
     */
    static boolean isUp(ServiceInstance instance) {
        if (instance instanceof EurekaServiceInstance eurekaInstance) {
            return InstanceInfo.InstanceStatus.UP == eurekaInstance.getInstanceInfo().getStatus();
        }
        return true;
    }

    private static List<McpAggregationBackend> sorted(List<McpAggregationBackend> backends) {
        Map<String, McpAggregationBackend> unique = new LinkedHashMap<>();
        for (McpAggregationBackend backend : backends) {
            unique.putIfAbsent(backend.serviceId(), backend);
        }
        return unique.values().stream()
            .sorted(Comparator.comparing(McpAggregationBackend::serviceId))
            .toList();
    }

}
