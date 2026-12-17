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

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.lang3.StringUtils;

import java.io.IOException;

/**
 * Parser of the JSON-RPC 2.0 messages a client sends to a Streamable HTTP MCP endpoint.
 * <p>
 * Exactly one JSON-RPC message is accepted per HTTP request: JSON-RPC batches (a JSON array)
 * were removed from the MCP specification in 2025-06-18 and are rejected as invalid requests.
 */
public class McpMessageParser {

    /**
     * Method of a tool invocation, the only method that carries a tool name in {@code params.name}.
     */
    public static final String METHOD_TOOLS_CALL = "tools/call";

    /**
     * Method listing the tools of an MCP server, the only method whose response is recorded in
     * the tool registry and whose request carries a pagination cursor in {@code params.cursor}.
     */
    public static final String METHOD_TOOLS_LIST = "tools/list";

    private static final String FIELD_JSONRPC = McpJsonRpc.FIELD_JSONRPC;
    private static final String FIELD_METHOD = McpJsonRpc.FIELD_METHOD;
    private static final String FIELD_ID = McpJsonRpc.FIELD_ID;
    private static final String FIELD_PARAMS = "params";
    private static final String FIELD_NAME = "name";
    private static final String FIELD_CURSOR = "cursor";
    private static final String FIELD_RESULT = McpJsonRpc.FIELD_RESULT;
    private static final String FIELD_ERROR = McpJsonRpc.FIELD_ERROR;

    private final ObjectMapper objectMapper;

    public McpMessageParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * Parses the body of a POST request to an MCP-enabled service.
     *
     * @param body body of the request as text
     * @return the parsed message, or the JSON-RPC error to answer with
     */
    public Result parse(String body) {
        if (StringUtils.isBlank(body)) {
            return Result.rejected(Error.PARSE_ERROR);
        }

        JsonNode root;
        try {
            root = objectMapper.reader()
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .readValue(body, JsonNode.class);
        } catch (IOException e) {
            return Result.rejected(Error.PARSE_ERROR);
        }

        if ((root == null) || !root.isObject()) {
            return Result.rejected(Error.INVALID_REQUEST);
        }
        JsonNode version = root.get(FIELD_JSONRPC);
        if ((version == null) || !version.isTextual() || !McpJsonRpc.VERSION.equals(version.asText())) {
            return Result.rejected(Error.INVALID_REQUEST);
        }

        JsonNode methodNode = root.get(FIELD_METHOD);
        if (methodNode != null) {
            if (!methodNode.isTextual() || StringUtils.isBlank(methodNode.asText())) {
                return Result.rejected(Error.INVALID_REQUEST);
            }
            String method = methodNode.asText();
            JsonNode idNode = root.get(FIELD_ID);
            if (idNode == null) {
                return Result.parsed(new McpMessage(
                    McpMessage.Kind.NOTIFICATION, method, null, toolName(method, root), null, null,
                    cursor(method, root)));
            }
            if (!isScalarId(idNode)) {
                return Result.rejected(Error.INVALID_REQUEST);
            }
            return Result.parsed(new McpMessage(
                McpMessage.Kind.REQUEST, method, idNode.toString(), toolName(method, root), null, null,
                cursor(method, root)));
        }

        if (root.has(FIELD_RESULT) || root.has(FIELD_ERROR)) {
            JsonNode idNode = root.get(FIELD_ID);
            if ((idNode == null) || !isScalarId(idNode)) {
                return Result.rejected(Error.INVALID_REQUEST);
            }
            return Result.parsed(new McpMessage(
                McpMessage.Kind.RESPONSE, null, idNode.toString(), null, null, null));
        }

        return Result.rejected(Error.INVALID_REQUEST);
    }

    private static boolean isScalarId(JsonNode idNode) {
        return idNode.isTextual() || idNode.isNumber() || idNode.isNull();
    }

    private static String toolName(String method, JsonNode root) {
        if (!METHOD_TOOLS_CALL.equals(method)) {
            return null;
        }
        JsonNode params = root.get(FIELD_PARAMS);
        if ((params == null) || !params.isObject()) {
            return null;
        }
        JsonNode name = params.get(FIELD_NAME);
        if ((name == null) || !name.isTextual() || StringUtils.isBlank(name.asText())) {
            return null;
        }
        return name.asText();
    }

    private static String cursor(String method, JsonNode root) {
        if (!METHOD_TOOLS_LIST.equals(method)) {
            return null;
        }
        JsonNode params = root.get(FIELD_PARAMS);
        if ((params == null) || !params.isObject()) {
            return null;
        }
        JsonNode cursor = params.get(FIELD_CURSOR);
        if ((cursor == null) || !cursor.isTextual() || StringUtils.isBlank(cursor.asText())) {
            return null;
        }
        return cursor.asText();
    }

    /**
     * Outcome of the parsing: either a message or the JSON-RPC error it has to be rejected with.
     *
     * @param message parsed message, {@code null} when rejected
     * @param error   kind of the JSON-RPC error, {@code null} when the message is valid
     */
    public record Result(McpMessage message, Error error) {

        /**
         * @param message parsed message
         * @return result carrying the message
         */
        public static Result parsed(McpMessage message) {
            return new Result(message, null);
        }

        /**
         * @param error kind of the JSON-RPC error
         * @return result carrying the error
         */
        public static Result rejected(Error error) {
            return new Result(null, error);
        }

        /**
         * @return {@code true} when the body is a valid JSON-RPC 2.0 message
         */
        public boolean isValid() {
            return (message != null) && (error == null);
        }

    }

    /**
     * JSON-RPC error a message is rejected with.
     */
    public enum Error {
        /** Malformed JSON, the body is not a JSON document. */
        PARSE_ERROR,
        /** Well-formed JSON that is not one JSON-RPC 2.0 message (batch, non-object, wrong version). */
        INVALID_REQUEST
    }

}
