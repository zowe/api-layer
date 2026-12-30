/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.zowe.apiml.apicatalog.model.McpCatalogTool;
import org.zowe.apiml.apicatalog.model.McpServiceToolsResponse;
import org.zowe.apiml.mcp.McpServiceMetadata;
import org.zowe.apiml.message.api.ApiMessageView;
import org.zowe.apiml.message.core.MessageService;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Returns the MCP tools of a service for the API Catalog MCP tools endpoint.
 * <p>
 * When MCP discovery is enabled, the tools of an MCP-enabled service are discovered by
 * {@link McpToolsDiscoveryClient} with the technical user, cached per service and refreshed on
 * demand after {@code apiml.catalog.mcp.discovery.refreshInterval}. A failed refresh keeps the
 * last good tools and records a short {@code error}. Unknown and non-MCP services answer 404 and
 * MCP-enabled services without a valid {@code apiml.mcp.path} answer
 * {@value McpServiceToolsResponse#SOURCE_UNAVAILABLE}.
 * <p>
 * When discovery is switched off, the service proxies the Gateway MCP tools endpoint with the
 * caller's credentials and returns the tools with {@value McpServiceToolsResponse#SOURCE_GATEWAY_REGISTRY},
 * so that the Catalog endpoint is the single data source of the UI in both modes.
 */
@Slf4j
@Service
public class McpToolsService {

    /**
     * Message key of the 404 answer for unknown and non-MCP services.
     */
    public static final String SERVICE_NOT_FOUND_KEY = "org.zowe.apiml.apicatalog.serviceNotFound";

    /**
     * Message key of the 500 answer when the Discovery Service cannot be queried.
     */
    public static final String SERVICE_RETRIEVAL_FAILED_KEY = "org.zowe.apiml.apicatalog.serviceCouldNotBeRetrieved";

    /**
     * Message key of the 502 answer when the Gateway MCP tools endpoint cannot be used.
     */
    public static final String MCP_TOOLS_RETRIEVAL_FAILED_KEY = "org.zowe.apiml.apicatalog.mcpToolsRetrievalFailed";

    /**
     * Error of an MCP-enabled service that does not announce an MCP endpoint path.
     */
    public static final String UNAVAILABLE_REASON = "The service does not announce an MCP endpoint path (apiml.mcp.path)";

    private final McpDiscoveryProperties properties;
    private final DiscoveryClient discoveryClient;
    private final McpToolsDiscoveryClient toolsDiscoveryClient;
    private final McpRegistryProxy registryProxy;
    private final MessageService messageService;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final ConcurrentHashMap<String, ServiceState> cache = new ConcurrentHashMap<>();

    @Autowired
    public McpToolsService(
        McpDiscoveryProperties properties,
        DiscoveryClient discoveryClient,
        McpToolsDiscoveryClient toolsDiscoveryClient,
        McpRegistryProxy registryProxy,
        MessageService messageService,
        ObjectMapper objectMapper
    ) {
        this(properties, discoveryClient, toolsDiscoveryClient, registryProxy, messageService, objectMapper, Clock.systemUTC());
    }

    McpToolsService(
        McpDiscoveryProperties properties,
        DiscoveryClient discoveryClient,
        McpToolsDiscoveryClient toolsDiscoveryClient,
        McpRegistryProxy registryProxy,
        MessageService messageService,
        ObjectMapper objectMapper,
        Clock clock
    ) {
        this.properties = properties;
        this.discoveryClient = discoveryClient;
        this.toolsDiscoveryClient = toolsDiscoveryClient;
        this.registryProxy = registryProxy;
        this.messageService = messageService;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    /**
     * Returns the MCP tools of the service.
     *
     * @param serviceId       ID of the service
     * @param incomingHeaders headers of the caller's request (credentials are forwarded to the Gateway when discovery is off)
     * @return 200 with {@link McpServiceToolsResponse}, 404 for unknown and non-MCP services, or an error status
     */
    public Mono<ResponseEntity<Object>> getServiceTools(String serviceId, HttpHeaders incomingHeaders) {
        return Mono.fromCallable(() -> properties.isEnabled() ? discover(serviceId) : proxy(serviceId, incomingHeaders))
            .subscribeOn(Schedulers.boundedElastic());
    }

    private ResponseEntity<Object> discover(String serviceId) {
        List<ServiceInstance> instances;
        try {
            instances = discoveryClient.getInstances(serviceId);
        } catch (RuntimeException e) {
            log.debug("Cannot list instances of service '{}' ({})", serviceId, e.getClass().getSimpleName());
            return error(HttpStatus.INTERNAL_SERVER_ERROR, SERVICE_RETRIEVAL_FAILED_KEY,
                "Cannot list instances of service " + serviceId + " (" + e.getClass().getSimpleName() + ")");
        }
        ServiceInstance instance = (instances == null) ? null : instances.stream()
            .filter(McpServiceMetadata::isMcpEnabled)
            .findFirst()
            .orElse(null);
        if (instance == null) {
            return notFound(serviceId);
        }

        String mcpPath = McpServiceMetadata.getMcpPath(instance);
        if (StringUtils.isBlank(mcpPath)) {
            return ok(new McpServiceToolsResponse(
                serviceId, McpServiceToolsResponse.SOURCE_UNAVAILABLE, null, null, UNAVAILABLE_REASON, List.of()));
        }

        ServiceState state = cache.computeIfAbsent(serviceId.toLowerCase(Locale.ROOT), key -> new ServiceState());
        Snapshot snapshot = state.snapshot(serviceId, mcpPath, clock.instant());
        return ok(new McpServiceToolsResponse(
            serviceId,
            McpServiceToolsResponse.SOURCE_CATALOG_DISCOVERY,
            snapshot.discoveredAs(),
            (snapshot.lastRefresh() == null) ? null : snapshot.lastRefresh().toString(),
            snapshot.error(),
            snapshot.tools()
        ));
    }

    private ResponseEntity<Object> proxy(String serviceId, HttpHeaders incomingHeaders) {
        McpRegistryProxy.ProxyResponse response;
        try {
            response = registryProxy.fetch(serviceId, incomingHeaders);
        } catch (McpDiscoveryException e) {
            log.debug("Gateway MCP tools proxy for service '{}' failed: {}", serviceId, e.getMessage());
            return error(HttpStatus.BAD_GATEWAY, MCP_TOOLS_RETRIEVAL_FAILED_KEY, serviceId, e.getMessage());
        }

        if ((response.status() >= 200) && (response.status() < 300)) {
            try {
                return ok(mapGatewayResponse(serviceId, response.body()));
            } catch (Exception e) {
                log.debug("Gateway MCP tools proxy for service '{}' returned an invalid body ({})",
                    serviceId, e.getClass().getSimpleName());
                return error(HttpStatus.BAD_GATEWAY, MCP_TOOLS_RETRIEVAL_FAILED_KEY, serviceId,
                    "Invalid response from the Gateway");
            }
        }

        JsonNode body = parseJsonOrNull(response.body());
        if (body != null) {
            return ResponseEntity.status(response.status())
                .contentType(MediaType.APPLICATION_JSON)
                .body(body);
        }
        return ResponseEntity.status(response.status()).build();
    }

    private McpServiceToolsResponse mapGatewayResponse(String serviceId, String body) {
        JsonNode root;
        try {
            root = objectMapper.readTree(body);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Gateway response is not valid JSON", e);
        }
        if ((root == null) || !root.isObject()) {
            throw new IllegalArgumentException("Gateway response is not a JSON object");
        }
        JsonNode toolsNode = root.get("tools");
        if ((toolsNode == null) || !toolsNode.isArray()) {
            throw new IllegalArgumentException("Gateway response has no tools array");
        }
        List<McpCatalogTool> tools = new ArrayList<>(toolsNode.size());
        for (JsonNode toolNode : toolsNode) {
            McpCatalogTool tool = McpToolsDiscoveryClient.parseTool(toolNode, objectMapper);
            if (tool != null) {
                tools.add(tool);
            }
        }
        return new McpServiceToolsResponse(
            serviceId,
            McpServiceToolsResponse.SOURCE_GATEWAY_REGISTRY,
            null,
            null,
            null,
            List.copyOf(tools)
        );
    }

    private JsonNode parseJsonOrNull(String body) {
        if (StringUtils.isBlank(body)) {
            return null;
        }
        try {
            return objectMapper.readTree(body);
        } catch (Exception e) {
            return null;
        }
    }

    private static ResponseEntity<Object> ok(McpServiceToolsResponse body) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(body);
    }

    private ResponseEntity<Object> notFound(String serviceId) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
            .contentType(MediaType.APPLICATION_JSON)
            .body(messageService.createMessage(SERVICE_NOT_FOUND_KEY, serviceId).mapToView());
    }

    private ResponseEntity<Object> error(HttpStatus status, String messageKey, Object... params) {
        ApiMessageView body = messageService.createMessage(messageKey, params).mapToView();
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(body);
    }

    /**
     * Cached discovery state of one service. All access is synchronized on the instance so that
     * only one refresh at a time runs per service and concurrent callers reuse its outcome.
     */
    private final class ServiceState {

        private String path;
        private Instant lastAttempt;
        private Instant lastRefresh;
        private String discoveredAs;
        private String error;
        private List<McpCatalogTool> tools = List.of();

        synchronized Snapshot snapshot(String serviceId, String mcpPath, Instant now) {
            if (!StringUtils.equals(path, mcpPath)) {
                path = mcpPath;
                lastAttempt = null;
                lastRefresh = null;
                discoveredAs = null;
                error = null;
                tools = List.of();
            }
            boolean refresh = (lastAttempt == null)
                || !now.isBefore(lastAttempt.plus(properties.getRefreshInterval()));
            if (refresh) {
                lastAttempt = now;
                try {
                    McpToolsDiscoveryClient.DiscoveryResult result = toolsDiscoveryClient.discover(serviceId, mcpPath);
                    tools = result.tools();
                    discoveredAs = result.discoveredAs();
                    lastRefresh = now;
                    error = null;
                } catch (McpDiscoveryException e) {
                    error = e.getMessage();
                } catch (RuntimeException e) {
                    error = "discovery failed (" + e.getClass().getSimpleName() + ")";
                }
            }
            return new Snapshot(tools, discoveredAs, lastRefresh, error);
        }

    }

    private record Snapshot(List<McpCatalogTool> tools, String discoveredAs, Instant lastRefresh, String error) {
    }

}
