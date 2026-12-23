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
 * using the path-insertion form {@code /.well-known/oauth-protected-resource/{serviceId}/**}.
 */
@ConditionalOnMcpEnabled
@RestController
@RequiredArgsConstructor
@Slf4j
public class ProtectedResourceMetadataController {

    public static final String ISSUER_NOT_CONFIGURED_KEY = "org.zowe.apiml.gateway.mcp.issuerNotConfigured";

    private final ReactiveDiscoveryClient discoveryClient;
    private final McpProperties mcpProperties;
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

        return discoveryClient.getInstances(serviceId)
            .filter(McpServiceMetadata::isMcpEnabled)
            .next()
            .flatMap(instance -> metadataResponse(instance, serviceId, restOfPath))
            .defaultIfEmpty(notFound());
    }

    private Mono<ResponseEntity<ProtectedResourceMetadata>> metadataResponse(
        ServiceInstance instance,
        String serviceId,
        String restOfPath
    ) {
        if (!mcpProperties.isIssuerConfigured()) {
            log.warn(messageService.createMessage(ISSUER_NOT_CONFIGURED_KEY, serviceId).mapToLogMessage());
            return Mono.just(notFound());
        }

        var metadata = new ProtectedResourceMetadata(
            mcpProperties.getResourceUrl(serviceId, restOfPath),
            List.of(mcpProperties.getIssuer()),
            List.of("header"),
            resolveResourceName(instance, serviceId)
        );
        return Mono.just(ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(metadata));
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
