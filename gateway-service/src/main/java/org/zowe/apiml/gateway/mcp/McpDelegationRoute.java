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

import org.springframework.web.server.ServerWebExchange;

/**
 * Recognition of an MCP call on a request routed by the Gateway (decision G4 of #5108).
 * <p>
 * The marker is an attribute of the exchange, never a value taken from the request headers:
 * the MCP filter chain of an MCP route marks its exchange in {@code McpCredentialFilterFactory},
 * and for a generated tool of the aggregated endpoint the same marker is established by
 * {@code McpDelegationMarkerFilter} from the internal header of the Gateway's own loopback call.
 * Only the authentication scheme of the route reads the marker, to tell ZAAS that the scheme
 * call is an MCP call; the marker never reaches a service.
 */
public final class McpDelegationRoute {

    /**
     * Attribute of the exchange marking the request as an MCP call.
     */
    public static final String ROUTE_ATTRIBUTE = "apiml.mcp.delegation.route";

    private McpDelegationRoute() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * Marks the exchange as an MCP call.
     *
     * @param exchange exchange of the request
     */
    public static void mark(ServerWebExchange exchange) {
        exchange.getAttributes().put(ROUTE_ATTRIBUTE, Boolean.TRUE);
    }

    /**
     * @param exchange exchange of the request
     * @return {@code true} when the request is an MCP call
     */
    public static boolean isMarked(ServerWebExchange exchange) {
        return Boolean.TRUE.equals(exchange.getAttributes().get(ROUTE_ATTRIBUTE));
    }

}
