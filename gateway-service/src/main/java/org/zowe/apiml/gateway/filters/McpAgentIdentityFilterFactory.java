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
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.gateway.mcp.McpAgentIdentity;
import org.zowe.apiml.mcp.ConditionalOnMcpEnabled;

/**
 * Route filter of MCP-enabled services: when the authentication scheme recorded the agent identity
 * of the validated access token, the identity is forwarded to the service as the
 * {@value McpAgentIdentity#HEADER} header. Services that are not MCP-enabled are not given this
 * filter, so they never receive the header.
 */
@ConditionalOnMcpEnabled
@Service
public class McpAgentIdentityFilterFactory extends AbstractGatewayFilterFactory<McpAgentIdentityFilterFactory.Config> {

    public McpAgentIdentityFilterFactory() {
        super(Config.class);
    }

    @Override
    public GatewayFilter apply(Config config) {
        return (exchange, chain) -> {
            ServerHttpRequest request = McpAgentIdentity.addHeader(exchange, exchange.getRequest());
            if (request == exchange.getRequest()) {
                return chain.filter(exchange);
            }
            return chain.filter(mutate(exchange, request));
        };
    }

    private static ServerWebExchange mutate(ServerWebExchange exchange, ServerHttpRequest request) {
        return exchange.mutate().request(request).build();
    }

    public static class Config {
    }

}
