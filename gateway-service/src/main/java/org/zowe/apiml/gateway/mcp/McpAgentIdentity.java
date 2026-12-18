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

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.product.opentelemetry.OtelRequestContext;

/**
 * Agent identity of a request authenticated with an OAuth access token.
 * <p>
 * The identity is the OAuth client of the access token validated by ZAAS ({@code client_id}, else
 * {@code azp}), never a value supplied by the caller. An authentication scheme records it after a
 * successful authentication; the recorded identity is exposed as the OTel attribute
 * {@value OtelRequestContext#OTEL_ATTRIBUTE_AGENT_ID} and, for MCP-enabled services only, as the
 * downstream header {@value #HEADER}.
 */
@Slf4j
public final class McpAgentIdentity {

    /**
     * Header carrying the agent identity of the validated access token to an MCP-enabled service.
     */
    public static final String HEADER = "X-Zowe-Agent-Id";

    /**
     * Attribute of the exchange holding the agent identity of the validated access token.
     */
    static final String AGENT_ID_ATTRIBUTE = "apiml.mcp.agent.id";

    private McpAgentIdentity() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * Records the agent identity of a successfully authenticated request: it adds the OTel
     * attribute of the request span and logs the identity at debug level.
     *
     * @param exchange exchange of the request
     * @param agentId  agent identity of the validated access token, ignored when blank
     */
    public static void record(ServerWebExchange exchange, String agentId) {
        if (StringUtils.isBlank(agentId)) {
            return;
        }

        exchange.getAttributes().put(AGENT_ID_ATTRIBUTE, agentId);
        OtelRequestContext.of(exchange).agentId(agentId);
        log.debug("Agent identity '{}' established from the validated access token", agentId);
    }

    /**
     * @param exchange exchange of the request
     * @return agent identity recorded for the request, {@code null} when the request was not
     *     authenticated with an OAuth access token
     */
    public static String recorded(ServerWebExchange exchange) {
        return (String) exchange.getAttributes().get(AGENT_ID_ATTRIBUTE);
    }

    /**
     * Adds the recorded agent identity as the downstream header. Only MCP-enabled services
     * receive the header, so this is applied by a route filter of MCP-enabled routes only.
     *
     * @param exchange exchange of the request
     * @param request  request forwarded downstream
     * @return request with the agent identity header, unchanged when there is no agent identity
     */
    public static ServerHttpRequest addHeader(ServerWebExchange exchange, ServerHttpRequest request) {
        String agentId = recorded(exchange);
        if (StringUtils.isBlank(agentId)) {
            return request;
        }

        return request.mutate().headers(headers -> headers.set(HEADER, agentId)).build();
    }

}
