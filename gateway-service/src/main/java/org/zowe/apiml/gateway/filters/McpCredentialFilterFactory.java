/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.filters;

import lombok.Getter;
import lombok.Setter;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.stereotype.Service;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.gateway.mcp.McpDelegationRoute;
import org.zowe.apiml.gateway.mcp.McpProperties;
import org.zowe.apiml.gateway.mcp.McpRequestCredentials;
import org.zowe.apiml.gateway.mcp.McpUnauthorizedResponder;
import org.zowe.apiml.mcp.ConditionalOnMcpEnabled;

/**
 * Fail-closed guard for MCP-enabled services: a request without any credential is answered
 * with 401 and a {@code WWW-Authenticate} challenge instead of being authenticated or forwarded.
 */
@ConditionalOnMcpEnabled
@Service
public class McpCredentialFilterFactory extends AbstractGatewayFilterFactory<McpCredentialFilterFactory.Config> {

    public static final String RESOURCE_ATTRIBUTE = McpCredentialFilterFactory.class.getName() + ".resource";

    private final McpProperties mcpProperties;

    public McpCredentialFilterFactory(McpProperties mcpProperties) {
        super(Config.class);
        this.mcpProperties = mcpProperties;
    }

    @Override
    public GatewayFilter apply(Config config) {
        return (exchange, chain) -> {
            McpDelegationRoute.mark(exchange);
            String path = McpUnauthorizedResponder.recordRequestPath(exchange, config.getServiceId());
            exchange.getAttributes().put(RESOURCE_ATTRIBUTE, mcpProperties.getResourceUrlForRequestPath(path));
            if (!McpRequestCredentials.hasCredentials(exchange.getRequest())) {
                return McpUnauthorizedResponder.writeUnauthorized(exchange, mcpProperties);
            }
            // Reserve OIDC-token for detecting the ZAAS passthrough fallback after authentication.
            if (exchange.getRequest().getHeaders().getFirst(ApimlConstants.HEADER_OIDC_TOKEN) == null
                && exchange.getRequest().getHeaders().getFirst(ApimlConstants.HEADER_MCP_RESOURCE) == null) {
                return chain.filter(exchange);
            }
            return chain.filter(exchange.mutate().request(request ->
                request.headers(headers -> {
                    headers.remove(ApimlConstants.HEADER_OIDC_TOKEN);
                    headers.remove(ApimlConstants.HEADER_MCP_RESOURCE);
                })
            ).build());
        };
    }

    @Getter
    @Setter
    public static class Config {
        private String serviceId;
    }

}
