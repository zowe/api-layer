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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.lang3.StringUtils;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.product.opentelemetry.OtelRequestContext;

/**
 * Records the MCP attributes of a parsed request on the request span via
 * {@link OtelRequestContext}: {@code mcp.method.name}, {@code mcp.session.id},
 * {@code mcp.protocol.version}, {@code jsonrpc.request.id} and, for {@code tools/call} only,
 * {@code gen_ai.tool.name}. Never records tool arguments or results.
 */
public final class McpOtelAttributes {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private McpOtelAttributes() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * Records the MCP attributes of a parsed message. Absent values are not recorded.
     *
     * @param exchange exchange of the request
     * @param message  parsed MCP message of the request
     */
    public static void record(ServerWebExchange exchange, McpMessage message) {
        OtelRequestContext context = OtelRequestContext.of(exchange);
        if (StringUtils.isNotBlank(message.method())) {
            context.mcpMethodName(message.method());
        }
        if (StringUtils.isNotBlank(message.sessionId())) {
            context.mcpSessionId(message.sessionId());
        }
        if (StringUtils.isNotBlank(message.protocolVersion())) {
            context.mcpProtocolVersion(message.protocolVersion());
        }
        String requestId = requestIdText(message.rawId());
        if (requestId != null) {
            context.jsonRpcRequestId(requestId);
        }
        if (McpMessageParser.METHOD_TOOLS_CALL.equals(message.method())
            && StringUtils.isNotBlank(message.toolName())) {
            context.genAiToolName(message.toolName());
        }
    }

    private static String requestIdText(String rawId) {
        if (rawId == null) {
            return null;
        }
        try {
            JsonNode id = OBJECT_MAPPER.readTree(rawId);
            if (id == null) {
                return null;
            }
            return id.isValueNode() ? id.asText() : rawId;
        } catch (Exception e) {
            return rawId;
        }
    }

}
