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

    /**
     * Method listing the resources of an MCP server, whose response is filtered by
     * {@code params.uri} of its entries.
     */
    public static final String METHOD_RESOURCES_LIST = "resources/list";

    /**
     * Method reading a resource; the resource is authorized in {@code params.uri}.
     */
    public static final String METHOD_RESOURCES_READ = "resources/read";

    /**
     * Method subscribing to the updates of a resource; the resource is authorized in
     * {@code params.uri}.
     */
    public static final String METHOD_RESOURCES_SUBSCRIBE = "resources/subscribe";

    /**
     * Method listing the prompts of an MCP server, whose response is filtered by
     * {@code name} of its entries.
     */
    public static final String METHOD_PROMPTS_LIST = "prompts/list";

    /**
     * Method getting a prompt; the prompt is authorized in {@code params.name}.
     */
    public static final String METHOD_PROMPTS_GET = "prompts/get";

    /**
     * Method completing an argument of a prompt or a resource; only a prompt reference
     * ({@value #REF_TYPE_PROMPT}) is authorized, in {@code params.ref.name}.
     */
    public static final String METHOD_COMPLETION_COMPLETE = "completion/complete";

    /**
     * Value of {@code params.ref.type} of a prompt reference of {@code completion/complete}.
     */
    public static final String REF_TYPE_PROMPT = "ref/prompt";

    private static final String FIELD_JSONRPC = McpJsonRpc.FIELD_JSONRPC;
    private static final String FIELD_METHOD = McpJsonRpc.FIELD_METHOD;
    private static final String FIELD_ID = McpJsonRpc.FIELD_ID;
    private static final String FIELD_PARAMS = "params";
    private static final String FIELD_NAME = "name";
    private static final String FIELD_URI = "uri";
    private static final String FIELD_REF = "ref";
    private static final String FIELD_TYPE = "type";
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

        return classify(root);
    }

    /**
     * Classifies a parsed JSON document as one JSON-RPC 2.0 message or the error it is rejected
     * with.
     *
     * @param root parsed JSON document of the request body, may be {@code null}
     * @return the parsed message, or the JSON-RPC error to answer with
     */
    private static Result classify(JsonNode root) {
        if ((root == null) || !root.isObject() || !isVersion2(root)) {
            return Result.rejected(Error.INVALID_REQUEST);
        }
        JsonNode methodNode = root.get(FIELD_METHOD);
        if (methodNode == null) {
            return parseResponse(root);
        }
        return parseMethodMessage(root, methodNode);
    }

    private static boolean isVersion2(JsonNode root) {
        JsonNode version = root.get(FIELD_JSONRPC);
        return (version != null) && version.isTextual() && McpJsonRpc.VERSION.equals(version.asText());
    }

    /**
     * Parses a JSON-RPC request (a message with {@code method} and {@code id}) or a notification
     * (a message with {@code method} and no {@code id}).
     *
     * @param root       root of the JSON-RPC message
     * @param methodNode value of the {@code method} field, already known to be present
     * @return the parsed message, or the JSON-RPC error to answer with
     */
    private static Result parseMethodMessage(JsonNode root, JsonNode methodNode) {
        if (!methodNode.isTextual() || StringUtils.isBlank(methodNode.asText())) {
            return Result.rejected(Error.INVALID_REQUEST);
        }
        String method = methodNode.asText();
        JsonNode idNode = root.get(FIELD_ID);
        if (idNode == null) {
            return Result.parsed(new McpMessage(
                McpMessage.Kind.NOTIFICATION, method, null, toolName(method, root), null, null,
                cursor(method, root), target(method, root)));
        }
        if (!isScalarId(idNode)) {
            return Result.rejected(Error.INVALID_REQUEST);
        }
        return Result.parsed(new McpMessage(
            McpMessage.Kind.REQUEST, method, idNode.toString(), toolName(method, root), null, null,
            cursor(method, root), target(method, root)));
    }

    /**
     * Parses a JSON-RPC response (a message with {@code result} or {@code error}).
     *
     * @param root root of the JSON-RPC message
     * @return the parsed message, or the JSON-RPC error to answer with
     */
    private static Result parseResponse(JsonNode root) {
        if (!root.has(FIELD_RESULT) && !root.has(FIELD_ERROR)) {
            return Result.rejected(Error.INVALID_REQUEST);
        }
        JsonNode idNode = root.get(FIELD_ID);
        if ((idNode == null) || !isScalarId(idNode)) {
            return Result.rejected(Error.INVALID_REQUEST);
        }
        return Result.parsed(new McpMessage(
            McpMessage.Kind.RESPONSE, null, idNode.toString(), null, null, null));
    }

    private static boolean isScalarId(JsonNode idNode) {
        return idNode.isTextual() || idNode.isNumber() || idNode.isNull();
    }

    private static String toolName(String method, JsonNode root) {
        if (!METHOD_TOOLS_CALL.equals(method)) {
            return null;
        }
        return paramsText(root, FIELD_NAME);
    }

    private static String cursor(String method, JsonNode root) {
        if (!METHOD_TOOLS_LIST.equals(method)) {
            return null;
        }
        return paramsText(root, FIELD_CURSOR);
    }

    /**
     * Resolves the target the request is authorized against.
     *
     * @param method method of the message
     * @param root   root of the JSON-RPC message
     * @return target of a method the Gateway authorizes (the name is {@code null} when the
     *     request carries no usable name, which denies it); {@code null} for a method the Gateway
     *     does not authorize
     */
    private static McpTarget target(String method, JsonNode root) {
        if (METHOD_TOOLS_CALL.equals(method)) {
            return new McpTarget(McpSafProfile.Kind.TOOL, toolName(method, root));
        }
        if (METHOD_RESOURCES_READ.equals(method) || METHOD_RESOURCES_SUBSCRIBE.equals(method)) {
            return new McpTarget(McpSafProfile.Kind.RESOURCE, paramsText(root, FIELD_URI));
        }
        if (METHOD_PROMPTS_GET.equals(method)) {
            return new McpTarget(McpSafProfile.Kind.PROMPT, paramsText(root, FIELD_NAME));
        }
        if (METHOD_COMPLETION_COMPLETE.equals(method)) {
            return promptReferenceTarget(root);
        }
        return null;
    }

    /**
     * @return target of a {@code completion/complete} of a prompt reference, {@code null} when
     *     the request references a resource (which the Gateway does not authorize)
     */
    private static McpTarget promptReferenceTarget(JsonNode root) {
        JsonNode params = params(root);
        if (params == null) {
            return null;
        }
        JsonNode ref = params.get(FIELD_REF);
        if ((ref == null) || !ref.isObject()) {
            return null;
        }
        JsonNode type = ref.get(FIELD_TYPE);
        if ((type == null) || !type.isTextual() || !REF_TYPE_PROMPT.equals(type.asText())) {
            return null;
        }
        return new McpTarget(McpSafProfile.Kind.PROMPT, text(ref.get(FIELD_NAME)));
    }

    private static String paramsText(JsonNode root, String field) {
        JsonNode params = params(root);
        return (params == null) ? null : text(params.get(field));
    }

    private static JsonNode params(JsonNode root) {
        JsonNode params = root.get(FIELD_PARAMS);
        return ((params != null) && params.isObject()) ? params : null;
    }

    private static String text(JsonNode node) {
        if ((node == null) || !node.isTextual() || StringUtils.isBlank(node.asText())) {
            return null;
        }
        return node.asText();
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
