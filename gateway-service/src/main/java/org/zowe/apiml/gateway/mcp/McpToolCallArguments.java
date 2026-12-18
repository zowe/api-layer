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
import org.springframework.web.server.ServerWebExchange;

import java.io.IOException;

/**
 * The {@code params.arguments} of a {@code tools/call} request, extracted when the request is
 * parsed and kept on the exchange for the components that decide about the call — the audit of
 * the arguments (decision G3 of #5108) — so that the request body is parsed once and the
 * arguments never have to be read from the body again.
 * <p>
 * The value is the JSON tree of the arguments as the client sent it. Arguments the request does
 * not carry are not recorded at all, which is distinct from the JSON value {@code null}.
 */
public final class McpToolCallArguments {

    /**
     * Attribute of the exchange holding the {@link JsonNode} of {@code params.arguments}.
     */
    public static final String EXCHANGE_ATTRIBUTE = McpToolCallArguments.class.getName();

    private static final String FIELD_PARAMS = "params";
    private static final String FIELD_ARGUMENTS = "arguments";

    private McpToolCallArguments() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * Extracts {@code params.arguments} of a JSON-RPC message.
     *
     * @param objectMapper JSON mapper of the Gateway
     * @param body         body of the request
     * @return arguments of the message, {@code null} when the message carries none or the body
     *     cannot be read
     */
    public static JsonNode extract(ObjectMapper objectMapper, byte[] body) {
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode params = (root == null) ? null : root.get(FIELD_PARAMS);
            return ((params != null) && params.isObject()) ? params.get(FIELD_ARGUMENTS) : null;
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * @param exchange exchange of the request
     * @return arguments recorded on the exchange, {@code null} when the request carries none
     */
    public static JsonNode recorded(ServerWebExchange exchange) {
        Object value = exchange.getAttributes().get(EXCHANGE_ATTRIBUTE);
        return (value instanceof JsonNode node) ? node : null;
    }

}
