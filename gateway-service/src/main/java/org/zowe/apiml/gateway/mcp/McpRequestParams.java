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
 * The {@code params} of an MCP request of a method other than {@code tools/call}, extracted
 * when the request is parsed and kept on the exchange for the embedded policy engine (decision
 * G5 of #5108): the {@code when} conditions of a rule of such a method use JSON Pointer into its
 * params, the conditions of a {@code tools/call} use its arguments (see
 * {@link McpToolCallArguments}).
 * <p>
 * A request without a {@code params} object is not recorded at all, which the evaluator treats
 * as an empty object.
 */
public final class McpRequestParams {

    /**
     * Attribute of the exchange holding the {@link JsonNode} of {@code params}.
     */
    public static final String EXCHANGE_ATTRIBUTE = McpRequestParams.class.getName();

    private static final String FIELD_PARAMS = "params";

    private McpRequestParams() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * Extracts the {@code params} object of a JSON-RPC message.
     *
     * @param objectMapper JSON mapper of the Gateway
     * @param body         body of the request
     * @return params of the message, {@code null} when the message carries none or the body
     *     cannot be read
     */
    public static JsonNode extract(ObjectMapper objectMapper, byte[] body) {
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode params = (root == null) ? null : root.get(FIELD_PARAMS);
            return ((params != null) && params.isObject()) ? params : null;
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * @param exchange exchange of the request
     * @return params recorded on the exchange, {@code null} when the request carries none
     */
    public static JsonNode recorded(ServerWebExchange exchange) {
        Object value = exchange.getAttributes().get(EXCHANGE_ATTRIBUTE);
        return (value instanceof JsonNode node) ? node : null;
    }

}
