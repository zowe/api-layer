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

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.gateway.mcp.McpAgentIdentity;
import org.zowe.apiml.mcp.ConditionalOnMcpEnabled;
import reactor.core.publisher.Mono;

/**
 * Spoofing guard of the agent identity: only the Gateway may tell a service who the agent is, from
 * the access token it validated. The {@value McpAgentIdentity#HEADER} header supplied by the caller
 * is therefore removed from every request routed by the Gateway, for MCP-enabled services and for
 * all other services. The filter runs before the authentication schemes, so the header added for
 * an MCP-enabled service by {@link McpAgentIdentityFilterFactory} is not affected.
 */
@ConditionalOnMcpEnabled
@Component
public class AgentIdentitySanitizerFilter implements GlobalFilter, Ordered {

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        if (exchange.getRequest().getHeaders().getOrEmpty(McpAgentIdentity.HEADER).isEmpty()) {
            return chain.filter(exchange);
        }

        ServerHttpRequest request = exchange.getRequest().mutate()
            .headers(headers -> headers.remove(McpAgentIdentity.HEADER))
            .build();
        return chain.filter(exchange.mutate().request(request).build());
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }

}
