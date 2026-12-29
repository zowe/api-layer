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
 * {@code mcp.protocol.version}, {@code jsonrpc.request.id}, for {@code tools/call} only
 * {@code gen_ai.tool.name}, for {@code resources/read} and {@code resources/subscribe} only
 * {@code mcp.resource.uri} and for {@code prompts/get} only {@code gen_ai.prompt.name}. Never
 * records tool arguments, prompt arguments or results.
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
    public static void recordOn(ServerWebExchange exchange, McpMessage message) {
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
        recordTarget(context, message);
    }

    /**
     * Records the target of the methods the OTel MCP semantic conventions name: the resource URI
     * of {@code resources/read} and {@code resources/subscribe}, the prompt name of
     * {@code prompts/get}.
     */
    private static void recordTarget(OtelRequestContext context, McpMessage message) {
        McpTarget target = message.target();
        if ((target == null) || StringUtils.isBlank(target.name())) {
            return;
        }
        String method = message.method();
        if (McpMessageParser.METHOD_RESOURCES_READ.equals(method)
            || McpMessageParser.METHOD_RESOURCES_SUBSCRIBE.equals(method)) {
            context.mcpResourceUri(target.name());
        } else if (McpMessageParser.METHOD_PROMPTS_GET.equals(method)) {
            context.genAiPromptName(target.name());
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
