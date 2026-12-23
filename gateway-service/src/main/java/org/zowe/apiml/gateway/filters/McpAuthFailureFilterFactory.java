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

import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.stereotype.Service;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.gateway.mcp.McpProperties;
import org.zowe.apiml.gateway.mcp.McpUnauthorizedResponder;
import org.zowe.apiml.mcp.ConditionalOnMcpEnabled;

/**
 * Fail-closed guard for MCP-enabled services: when the service authentication scheme reports a
 * failure (it marked the exchange with the authentication failure header), the Gateway answers
 * with 401 and a {@code WWW-Authenticate} challenge instead of forwarding the original credentials.
 */
@ConditionalOnMcpEnabled
@Service
public class McpAuthFailureFilterFactory extends AbstractGatewayFilterFactory<McpAuthFailureFilterFactory.Config> {

    private final McpProperties mcpProperties;

    public McpAuthFailureFilterFactory(McpProperties mcpProperties) {
        super(Config.class);
        this.mcpProperties = mcpProperties;
    }

    @Override
    public GatewayFilter apply(Config config) {
        return (exchange, chain) -> {
            // Gateway-managed routes require transformed credentials even if the fallback has no failure header.
            if (exchange.getResponse().getHeaders().getFirst(ApimlConstants.AUTH_FAIL_HEADER) != null
                || exchange.getRequest().getHeaders().getFirst(ApimlConstants.HEADER_OIDC_TOKEN) != null) {
                return McpUnauthorizedResponder.writeUnauthorized(exchange, mcpProperties);
            }
            return chain.filter(exchange);
        };
    }

    public static class Config {
    }

}
