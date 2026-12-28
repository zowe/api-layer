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

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.function.Supplier;

/**
 * Writes the fail-closed 401 response for MCP-enabled services, pointing standard OAuth 2.0
 * clients (RFC 9728 section 5.1) to the Protected Resource Metadata of the requested resource.
 */
public final class McpUnauthorizedResponder {

    private static final String BEARER_CHALLENGE = "Bearer";
    private static final String ORIGINAL_REQUEST_PATH_ATTRIBUTE =
        McpUnauthorizedResponder.class.getName() + ".originalRequestPath";

    private McpUnauthorizedResponder() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * Remembers the request path before route filters (such as the service path rewrite) change it,
     * so that the metadata URL stays the path-insertion URL of the caller's request.
     *
     * @param exchange current exchange
     * @param serviceId registered service ID for a header route, null for a path route
     */
    public static String recordRequestPath(ServerWebExchange exchange, String serviceId) {
        return (String) exchange.getAttributes().computeIfAbsent(ORIGINAL_REQUEST_PATH_ATTRIBUTE, key -> {
            String path = exchange.getRequest().getPath().pathWithinApplication().value();
            if (serviceId != null) {
                String prefix = "/" + serviceId;
                if (!path.equals(prefix) && !path.startsWith(prefix + "/")) {
                    return prefix + path;
                }
            }
            return path;
        });
    }

    /**
     * @param exchange   current exchange
     * @param properties MCP configuration with the Gateway external URL
     * @return completion of the 401 response
     */
    public static Mono<Void> writeUnauthorized(ServerWebExchange exchange, McpProperties properties) {
        recordRequestPath(exchange, null);
        String requestPath = exchange.getAttribute(ORIGINAL_REQUEST_PATH_ATTRIBUTE);
        return writeUnauthorized(exchange, () -> properties.getMetadataUrlForRequestPath(requestPath));
    }

    /**
     * @param exchange          current exchange
     * @param resourceMetadataUrl supplier of the absolute Protected Resource Metadata URL
     * @return completion of the 401 response
     */
    public static Mono<Void> writeUnauthorized(ServerWebExchange exchange, Supplier<String> resourceMetadataUrl) {
        exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
        exchange.getResponse().getHeaders().set(
            HttpHeaders.WWW_AUTHENTICATE,
            BEARER_CHALLENGE + " resource_metadata=\"" + resourceMetadataUrl.get() + "\""
        );
        return exchange.getResponse().setComplete();
    }

}
