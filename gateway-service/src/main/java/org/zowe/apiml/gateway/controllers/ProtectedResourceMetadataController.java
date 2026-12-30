/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.controllers;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.ReactiveDiscoveryClient;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.constants.EurekaMetadataDefinition;
import org.zowe.apiml.gateway.mcp.McpAggregationController;
import org.zowe.apiml.gateway.mcp.McpAggregationProperties;
import org.zowe.apiml.gateway.mcp.McpProperties;
import org.zowe.apiml.gateway.mcp.ProtectedResourceMetadata;
import org.zowe.apiml.mcp.ConditionalOnMcpEnabled;
import org.zowe.apiml.mcp.McpServiceMetadata;
import org.zowe.apiml.message.core.MessageService;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Optional;

/**
 * Serves RFC 9728 OAuth 2.0 Protected Resource Metadata of MCP-enabled services
 * using the path-insertion form {@code /.well-known/oauth-protected-resource/{serviceId}/**}
 * and of the aggregated MCP endpoint of the Gateway ({@code /gateway/api/v1/mcp}) while
 * {@code apiml.mcp.aggregation.enabled} is on.
 */
@ConditionalOnMcpEnabled
@RestController
@RequiredArgsConstructor
@Slf4j
public class ProtectedResourceMetadataController {

    public static final String ISSUER_NOT_CONFIGURED_KEY = "org.zowe.apiml.gateway.mcp.issuerNotConfigured";

    /**
     * Human-readable name of the resource of the aggregated MCP endpoint.
     */
    public static final String AGGREGATED_RESOURCE_NAME = "Zowe API Mediation Layer MCP";

    private final ReactiveDiscoveryClient discoveryClient;
    private final McpProperties mcpProperties;
    private final McpAggregationProperties aggregationProperties;
    private final MessageService messageService;

    @GetMapping({
        McpProperties.PROTECTED_RESOURCE_METADATA_PATH + "/{serviceId}",
        McpProperties.PROTECTED_RESOURCE_METADATA_PATH + "/{serviceId}/**"
    })
    public Mono<ResponseEntity<ProtectedResourceMetadata>> getProtectedResourceMetadata(
        @PathVariable String serviceId,
        ServerWebExchange exchange
    ) {
        String metadataPrefix = mcpProperties.getMetadataPath(serviceId, "");
        String requestPath = exchange.getRequest().getPath().pathWithinApplication().value();
        String restOfPath = requestPath.length() > metadataPrefix.length()
            ? requestPath.substring(metadataPrefix.length())
            : "";

        if (isAggregatedEndpoint(requestPath)) {
            return Mono.just(metadata(serviceId, restOfPath, AGGREGATED_RESOURCE_NAME));
        }

        return discoveryClient.getInstances(serviceId)
            .filter(McpServiceMetadata::isMcpEnabled)
            .next()
            .flatMap(instance -> metadataResponse(instance, serviceId, restOfPath))
            .defaultIfEmpty(notFound());
    }

    private boolean isAggregatedEndpoint(String requestPath) {
        return aggregationProperties.isEnabled()
            && (McpProperties.PROTECTED_RESOURCE_METADATA_PATH + McpAggregationController.MCP_URL).equals(requestPath);
    }

    private Mono<ResponseEntity<ProtectedResourceMetadata>> metadataResponse(
        ServiceInstance instance,
        String serviceId,
        String restOfPath
    ) {
        return Mono.just(metadata(serviceId, restOfPath, resolveResourceName(instance, serviceId)));
    }

    private ResponseEntity<ProtectedResourceMetadata> metadata(String serviceId, String restOfPath, String resourceName) {
        if (!mcpProperties.isIssuerConfigured()) {
            log.warn(messageService.createMessage(ISSUER_NOT_CONFIGURED_KEY, serviceId).mapToLogMessage());
            return notFound();
        }

        var metadata = new ProtectedResourceMetadata(
            mcpProperties.getResourceUrl(serviceId, restOfPath),
            List.of(mcpProperties.getIssuer()),
            List.of("header"),
            resourceName
        );
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(metadata);
    }

    private static String resolveResourceName(ServiceInstance instance, String serviceId) {
        return Optional.ofNullable(instance.getMetadata())
            .map(metadata -> metadata.get(EurekaMetadataDefinition.SERVICE_TITLE))
            .filter(title -> !title.isBlank())
            .orElse(serviceId);
    }

    private static <T> ResponseEntity<T> notFound() {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
    }

}
