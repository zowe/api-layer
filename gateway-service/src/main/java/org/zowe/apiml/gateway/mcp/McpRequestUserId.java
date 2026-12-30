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

import org.apache.commons.lang3.StringUtils;
import org.springframework.web.server.ServerWebExchange;

/**
 * z/OS user id ZAAS mapped the credential of a successfully authenticated request to: the
 * identity the authentication scheme acts as. Recorded by the authentication scheme filters;
 * used by MCP authorization. A request authenticated without such an identity (for example an
 * older ZAAS that does not send the user id, or a scheme that does not map it) has no recorded
 * user id and MCP authorization fails closed.
 */
public final class McpRequestUserId {

    /**
     * Attribute of the exchange holding the mapped z/OS user id.
     */
    static final String ATTRIBUTE = "apiml.mcp.request.user.id";

    private McpRequestUserId() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * Records the mapped z/OS user id of a successfully authenticated request.
     *
     * @param exchange exchange of the request
     * @param userId   mapped z/OS user id, ignored when blank
     */
    public static void recordOn(ServerWebExchange exchange, String userId) {
        if (StringUtils.isNotBlank(userId)) {
            exchange.getAttributes().put(ATTRIBUTE, userId);
        }
    }

    /**
     * @param exchange exchange of the request
     * @return mapped z/OS user id recorded for the request, {@code null} when none was recorded
     */
    public static String recorded(ServerWebExchange exchange) {
        return (String) exchange.getAttributes().get(ATTRIBUTE);
    }

}
