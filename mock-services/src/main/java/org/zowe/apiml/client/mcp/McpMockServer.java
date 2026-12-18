/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.client.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Mock MCP server of the integration tests: the Streamable HTTP transport of the MCP
 * specification 2025-11-25 with JSON responses and one tool ({@code sse_echo}) that answers
 * with a Server-Sent Events stream.
 * <p>
 * A session ID is issued on {@code initialize} and required on every other request;
 * {@code DELETE} ends the session. The methods are {@code initialize}, {@code ping},
 * {@code tools/list}, {@code tools/call}, {@code resources/list}, {@code resources/read},
 * {@code prompts/list} and {@code prompts/get}. Notifications are answered with HTTP 202 and
 * no body. Invalid JSON is answered with the JSON-RPC parse error, an invalid JSON-RPC message
 * with the invalid request error (both HTTP 400), an unknown method with the method not found
 * error (HTTP 200).
 * <p>
 * The {@code whoami} tool and the {@code mcpmock://whoami} resource return the names of the
 * HTTP request headers the mock server received (never their values) and the value of the
 * {@code X-Zowe-Agent-Id} header, so that the integration tests can prove which headers the
 * Gateway forwards to an MCP-enabled service.
 */
@Component
public class McpMockServer {

    /**
     * Version of the MCP protocol the mock server implements.
     */
    public static final String PROTOCOL_VERSION = "2025-11-25";

    /**
     * Header carrying the session ID of the Streamable HTTP transport.
     */
    public static final String SESSION_ID_HEADER = "Mcp-Session-Id";

    /**
     * Header carrying the MCP protocol version of a request after initialization.
     */
    public static final String PROTOCOL_VERSION_HEADER = "MCP-Protocol-Version";

    /**
     * Header carrying the agent identity the Gateway forwards to MCP-enabled services.
     */
    public static final String AGENT_ID_HEADER = "X-Zowe-Agent-Id";

    /**
     * URI of the only resource of the mock server.
     */
    public static final String WHOAMI_RESOURCE_URI = "mcpmock://whoami";

    private static final String JSONRPC_VERSION = "2.0";
    private static final String SERVER_NAME = "apiml-mock-mcp";
    private static final String SERVER_VERSION = "1.0.0";

    private static final String METHOD_INITIALIZE = "initialize";
    private static final String METHOD_PING = "ping";
    private static final String METHOD_TOOLS_LIST = "tools/list";
    private static final String METHOD_TOOLS_CALL = "tools/call";
    private static final String METHOD_RESOURCES_LIST = "resources/list";
    private static final String METHOD_RESOURCES_READ = "resources/read";
    private static final String METHOD_PROMPTS_LIST = "prompts/list";
    private static final String METHOD_PROMPTS_GET = "prompts/get";

    private static final String TOOL_ECHO = "echo";
    private static final String TOOL_WHOAMI = "whoami";
    private static final String TOOL_RESTRICTED = "restricted_tool";
    private static final String TOOL_SSE_ECHO = "sse_echo";
    private static final String PROMPT_GREET = "greet";
    private static final String ARGUMENT_NAME = "name";

    private static final String RESTRICTED_TOOL_TEXT = "restricted_tool executed";
    private static final String DEFAULT_PROMPT_NAME = "world";

    private static final int PARSE_ERROR_CODE = -32700;
    private static final int INVALID_REQUEST_CODE = -32600;
    private static final int METHOD_NOT_FOUND_CODE = -32601;
    private static final int INVALID_PARAMS_CODE = -32602;
    private static final int RESOURCE_NOT_FOUND_CODE = -32002;

    private static final String PARSE_ERROR_MESSAGE = "Parse error";
    private static final String INVALID_REQUEST_MESSAGE = "Invalid Request";
    private static final String METHOD_NOT_FOUND_MESSAGE = "Method not found";

    private static final String FIELD_JSONRPC = "jsonrpc";
    private static final String FIELD_ID = "id";
    private static final String FIELD_METHOD = "method";
    private static final String FIELD_PARAMS = "params";
    private static final String FIELD_RESULT = "result";
    private static final String FIELD_ERROR = "error";
    private static final String FIELD_CODE = "code";
    private static final String FIELD_MESSAGE = "message";
    private static final String FIELD_NAME = "name";
    private static final String FIELD_TITLE = "title";
    private static final String FIELD_DESCRIPTION = "description";
    private static final String FIELD_TYPE = "type";
    private static final String FIELD_TEXT = "text";
    private static final String FIELD_PROPERTIES = "properties";
    private static final String FIELD_REQUIRED = "required";
    private static final String FIELD_TOOLS = "tools";
    private static final String FIELD_INPUT_SCHEMA = "inputSchema";
    private static final String FIELD_ARGUMENTS = "arguments";
    private static final String FIELD_CONTENT = "content";
    private static final String FIELD_RESOURCES = "resources";
    private static final String FIELD_URI = "uri";
    private static final String FIELD_MIME_TYPE = "mimeType";
    private static final String FIELD_CONTENTS = "contents";
    private static final String FIELD_PROMPTS = "prompts";
    private static final String FIELD_MESSAGES = "messages";
    private static final String FIELD_ROLE = "role";
    private static final String FIELD_HEADERS = "headers";
    private static final String FIELD_X_ZOWE_AGENT_ID = "xZoweAgentId";

    private static final String TEXT_TYPE = "text";
    private static final String ROLE_USER = "user";
    private static final String OBJECT_TYPE = "object";
    private static final String STRING_TYPE = "string";
    private static final String EVENT_MESSAGE = "event: message\n";

    /**
     * JSON mapper of the mock server. Private instance on purpose: Spring Boot auto-configures
     * only a Jackson 3 ({@code tools.jackson}) mapper, so no {@code com.fasterxml} ObjectMapper
     * bean is available for injection.
     */
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Set<String> sessions = ConcurrentHashMap.newKeySet();

    public McpMockServer() {
    }

    /**
     * Handles a POST request of the Streamable HTTP transport.
     *
     * @param body                body of the request as text, may be {@code null}
     * @param sessionId           value of the {@code Mcp-Session-Id} header, may be {@code null}
     * @param protocolVersion     value of the {@code MCP-Protocol-Version} header, may be {@code null}
     * @param headerNames         names of the HTTP request headers the mock server received
     * @param agentId             value of the {@code X-Zowe-Agent-Id} header, may be {@code null}
     * @return the HTTP response to write
     */
    public Outcome post(
        String body,
        String sessionId,
        String protocolVersion,
        List<String> headerNames,
        String agentId
    ) {
        if (StringUtils.isBlank(body)) {
            return error(HttpStatus.BAD_REQUEST, PARSE_ERROR_CODE, PARSE_ERROR_MESSAGE, null);
        }
        JsonNode root;
        try {
            root = objectMapper.reader()
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .readValue(body, JsonNode.class);
        } catch (IOException e) {
            return error(HttpStatus.BAD_REQUEST, PARSE_ERROR_CODE, PARSE_ERROR_MESSAGE, null);
        }
        if ((root == null) || !root.isObject()) {
            return invalidRequest(null);
        }
        JsonNode version = root.get(FIELD_JSONRPC);
        if ((version == null) || !version.isTextual() || !JSONRPC_VERSION.equals(version.asText())) {
            return invalidRequest(null);
        }
        JsonNode methodNode = root.get(FIELD_METHOD);
        if ((methodNode == null) || !methodNode.isTextual() || StringUtils.isBlank(methodNode.asText())) {
            return invalidRequest(null);
        }
        JsonNode idNode = root.get(FIELD_ID);
        if ((idNode != null) && !isScalarId(idNode)) {
            return invalidRequest(null);
        }
        String rawId = (idNode == null) ? null : idNode.toString();
        if ((protocolVersion != null) && !PROTOCOL_VERSION.equals(protocolVersion)) {
            return error(HttpStatus.BAD_REQUEST, INVALID_REQUEST_CODE,
                "Unsupported " + PROTOCOL_VERSION_HEADER + " header value", rawId);
        }

        String method = methodNode.asText();
        if (METHOD_INITIALIZE.equals(method)) {
            if (idNode == null) {
                return invalidRequest(null);
            }
            String newSessionId = UUID.randomUUID().toString();
            sessions.add(newSessionId);
            return Outcome.json(HttpStatus.OK, responseDocument(rawId, initializeResult()), newSessionId);
        }

        if (StringUtils.isBlank(sessionId)) {
            return error(HttpStatus.BAD_REQUEST, INVALID_REQUEST_CODE,
                "Missing " + SESSION_ID_HEADER + " header", rawId);
        }
        if (!sessions.contains(sessionId)) {
            return error(HttpStatus.NOT_FOUND, INVALID_REQUEST_CODE, "Session not found", rawId);
        }
        if (idNode == null) {
            return Outcome.empty(HttpStatus.ACCEPTED);
        }
        return dispatch(method, root, rawId, headerNames, agentId);
    }

    /**
     * Handles a DELETE request of the Streamable HTTP transport, which ends the session.
     *
     * @param sessionId value of the {@code Mcp-Session-Id} header, may be {@code null}
     * @return HTTP 204 when the session ended, HTTP 404 for an unknown session, HTTP 400 without
     *     a session ID
     */
    public Outcome delete(String sessionId) {
        if (StringUtils.isBlank(sessionId)) {
            return Outcome.empty(HttpStatus.BAD_REQUEST);
        }
        return Outcome.empty(sessions.remove(sessionId) ? HttpStatus.NO_CONTENT : HttpStatus.NOT_FOUND);
    }

    private Outcome dispatch(
        String method,
        JsonNode root,
        String rawId,
        List<String> headerNames,
        String agentId
    ) {
        switch (method) {
            case METHOD_PING:
                return jsonResult(rawId, objectMapper.createObjectNode());
            case METHOD_TOOLS_LIST:
                return jsonResult(rawId, toolsListResult());
            case METHOD_TOOLS_CALL:
                return toolsCall(root, rawId, headerNames, agentId);
            case METHOD_RESOURCES_LIST:
                return jsonResult(rawId, resourcesListResult());
            case METHOD_RESOURCES_READ:
                return resourcesRead(root, rawId, headerNames, agentId);
            case METHOD_PROMPTS_LIST:
                return jsonResult(rawId, promptsListResult());
            case METHOD_PROMPTS_GET:
                return promptsGet(root, rawId);
            default:
                return error(HttpStatus.OK, METHOD_NOT_FOUND_CODE, METHOD_NOT_FOUND_MESSAGE, rawId);
        }
    }

    private ObjectNode initializeResult() {
        ObjectNode result = objectMapper.createObjectNode();
        result.put("protocolVersion", PROTOCOL_VERSION);
        ObjectNode capabilities = result.putObject("capabilities");
        capabilities.putObject(FIELD_TOOLS).put("listChanged", false);
        ObjectNode resources = capabilities.putObject(FIELD_RESOURCES);
        resources.put("subscribe", false);
        resources.put("listChanged", false);
        capabilities.putObject(FIELD_PROMPTS).put("listChanged", false);
        ObjectNode serverInfo = result.putObject("serverInfo");
        serverInfo.put(FIELD_NAME, SERVER_NAME);
        serverInfo.put("version", SERVER_VERSION);
        result.put("instructions", "Mock MCP server of the Zowe API Mediation Layer integration tests.");
        return result;
    }

    private ObjectNode toolsListResult() {
        ObjectNode result = objectMapper.createObjectNode();
        ArrayNode tools = result.putArray(FIELD_TOOLS);
        tools.add(tool(TOOL_ECHO, "Echo", "Returns the text provided in the text argument.",
            textArgumentSchema("Text to return")));
        tools.add(tool(TOOL_WHOAMI, "Who am I",
            "Returns the names of the HTTP request headers the mock server received and the value of the "
                + AGENT_ID_HEADER + " header.",
            emptySchema()));
        tools.add(tool(TOOL_RESTRICTED, "Restricted tool",
            "Tool with a fixed response; the SAF authorization of the Gateway decides who may call it.",
            emptySchema()));
        tools.add(tool(TOOL_SSE_ECHO, "SSE echo",
            "Returns the text provided in the text argument in a Server-Sent Events response.",
            textArgumentSchema("Text to return in the event stream")));
        return result;
    }

    private ObjectNode tool(String name, String title, String description, ObjectNode inputSchema) {
        ObjectNode tool = objectMapper.createObjectNode();
        tool.put(FIELD_NAME, name);
        tool.put(FIELD_TITLE, title);
        tool.put(FIELD_DESCRIPTION, description);
        tool.set(FIELD_INPUT_SCHEMA, inputSchema);
        return tool;
    }

    private ObjectNode textArgumentSchema(String description) {
        ObjectNode schema = emptySchema();
        ObjectNode text = schema.withObject(FIELD_PROPERTIES).putObject(FIELD_TEXT);
        text.put(FIELD_TYPE, STRING_TYPE);
        text.put(FIELD_DESCRIPTION, description);
        schema.putArray(FIELD_REQUIRED).add(FIELD_TEXT);
        return schema;
    }

    private ObjectNode emptySchema() {
        ObjectNode schema = objectMapper.createObjectNode();
        schema.put(FIELD_TYPE, OBJECT_TYPE);
        schema.putObject(FIELD_PROPERTIES);
        return schema;
    }

    private Outcome toolsCall(
        JsonNode root,
        String rawId,
        List<String> headerNames,
        String agentId
    ) {
        JsonNode params = params(root);
        if (params == null) {
            return error(HttpStatus.OK, INVALID_PARAMS_CODE, "Invalid params: missing params object", rawId);
        }
        JsonNode nameNode = params.get(FIELD_NAME);
        if ((nameNode == null) || !nameNode.isTextual() || StringUtils.isBlank(nameNode.asText())) {
            return error(HttpStatus.OK, INVALID_PARAMS_CODE, "Invalid params: missing tool name", rawId);
        }
        String text = textArgument(params.get(FIELD_ARGUMENTS));
        switch (nameNode.asText()) {
            case TOOL_ECHO:
                return textResult(rawId, text);
            case TOOL_WHOAMI:
                return textResult(rawId, whoamiJson(headerNames, agentId));
            case TOOL_RESTRICTED:
                return textResult(rawId, RESTRICTED_TOOL_TEXT);
            case TOOL_SSE_ECHO:
                return eventStreamResult(rawId, text);
            default:
                return error(HttpStatus.OK, INVALID_PARAMS_CODE, "Invalid params: unknown tool", rawId);
        }
    }

    private ObjectNode resourcesListResult() {
        ObjectNode result = objectMapper.createObjectNode();
        ArrayNode resources = result.putArray(FIELD_RESOURCES);
        ObjectNode resource = objectMapper.createObjectNode();
        resource.put(FIELD_URI, WHOAMI_RESOURCE_URI);
        resource.put(FIELD_NAME, TOOL_WHOAMI);
        resource.put(FIELD_TITLE, "Who am I");
        resource.put(FIELD_DESCRIPTION,
            "Names of the HTTP request headers the mock server received and the value of the "
                + AGENT_ID_HEADER + " header.");
        resource.put(FIELD_MIME_TYPE, MediaType.APPLICATION_JSON_VALUE);
        resources.add(resource);
        return result;
    }

    private Outcome resourcesRead(
        JsonNode root,
        String rawId,
        List<String> headerNames,
        String agentId
    ) {
        JsonNode params = params(root);
        JsonNode uri = (params == null) ? null : params.get(FIELD_URI);
        if ((uri == null) || !uri.isTextual() || StringUtils.isBlank(uri.asText())) {
            return error(HttpStatus.OK, INVALID_PARAMS_CODE, "Invalid params: missing uri", rawId);
        }
        if (!WHOAMI_RESOURCE_URI.equals(uri.asText())) {
            return error(HttpStatus.OK, RESOURCE_NOT_FOUND_CODE, "Resource not found", rawId);
        }
        ObjectNode result = objectMapper.createObjectNode();
        ArrayNode contents = result.putArray(FIELD_CONTENTS);
        ObjectNode content = objectMapper.createObjectNode();
        content.put(FIELD_URI, WHOAMI_RESOURCE_URI);
        content.put(FIELD_MIME_TYPE, MediaType.APPLICATION_JSON_VALUE);
        content.put(FIELD_TEXT, whoamiJson(headerNames, agentId));
        contents.add(content);
        return jsonResult(rawId, result);
    }

    private ObjectNode promptsListResult() {
        ObjectNode result = objectMapper.createObjectNode();
        ArrayNode prompts = result.putArray(FIELD_PROMPTS);
        ObjectNode prompt = objectMapper.createObjectNode();
        prompt.put(FIELD_NAME, PROMPT_GREET);
        prompt.put(FIELD_TITLE, "Greet");
        prompt.put(FIELD_DESCRIPTION, "Greets a person by name.");
        ObjectNode argument = prompt.putArray(FIELD_ARGUMENTS).addObject();
        argument.put(FIELD_NAME, ARGUMENT_NAME);
        argument.put(FIELD_DESCRIPTION, "Name of the person to greet");
        argument.put(FIELD_REQUIRED, true);
        prompts.add(prompt);
        return result;
    }

    private Outcome promptsGet(JsonNode root, String rawId) {
        JsonNode params = params(root);
        JsonNode nameNode = (params == null) ? null : params.get(FIELD_NAME);
        if ((nameNode == null) || !nameNode.isTextual() || StringUtils.isBlank(nameNode.asText())) {
            return error(HttpStatus.OK, INVALID_PARAMS_CODE, "Invalid params: missing prompt name", rawId);
        }
        if (!PROMPT_GREET.equals(nameNode.asText())) {
            return error(HttpStatus.OK, INVALID_PARAMS_CODE, "Invalid params: unknown prompt", rawId);
        }
        JsonNode arguments = params.get(FIELD_ARGUMENTS);
        JsonNode nameArgument = ((arguments == null) || !arguments.isObject()) ? null : arguments.get(ARGUMENT_NAME);
        String name = ((nameArgument == null) || !nameArgument.isTextual())
            ? DEFAULT_PROMPT_NAME : nameArgument.asText();
        ObjectNode result = objectMapper.createObjectNode();
        result.put(FIELD_DESCRIPTION, "Greets a person by name.");
        ObjectNode message = result.putArray(FIELD_MESSAGES).addObject();
        message.put(FIELD_ROLE, ROLE_USER);
        ObjectNode content = message.putObject(FIELD_CONTENT);
        content.put(FIELD_TYPE, TEXT_TYPE);
        content.put(FIELD_TEXT, "Hello, " + name + "!");
        return jsonResult(rawId, result);
    }

    private String whoamiJson(List<String> headerNames, String agentId) {
        ObjectNode whoami = objectMapper.createObjectNode();
        ArrayNode headers = whoami.putArray(FIELD_HEADERS);
        Set<String> names = new TreeSet<>();
        if (headerNames != null) {
            for (String name : headerNames) {
                if (StringUtils.isNotBlank(name)) {
                    names.add(name.toLowerCase(Locale.ROOT));
                }
            }
        }
        names.forEach(headers::add);
        whoami.put(FIELD_X_ZOWE_AGENT_ID, agentId);
        return whoami.toString();
    }

    private Outcome textResult(String rawId, String text) {
        ObjectNode result = objectMapper.createObjectNode();
        ObjectNode content = result.putArray(FIELD_CONTENT).addObject();
        content.put(FIELD_TYPE, TEXT_TYPE);
        content.put(FIELD_TEXT, text);
        return jsonResult(rawId, result);
    }

    private Outcome eventStreamResult(String rawId, String text) {
        ObjectNode result = objectMapper.createObjectNode();
        ObjectNode content = result.putArray(FIELD_CONTENT).addObject();
        content.put(FIELD_TYPE, TEXT_TYPE);
        content.put(FIELD_TEXT, text);
        return Outcome.eventStream(EVENT_MESSAGE + "data: " + responseDocument(rawId, result) + "\n\n");
    }

    private Outcome jsonResult(String rawId, ObjectNode result) {
        return Outcome.json(HttpStatus.OK, responseDocument(rawId, result));
    }

    private String responseDocument(String rawId, ObjectNode result) {
        ObjectNode document = objectMapper.createObjectNode();
        document.put(FIELD_JSONRPC, JSONRPC_VERSION);
        document.set(FIELD_ID, idNode(rawId));
        document.set(FIELD_RESULT, result);
        return document.toString();
    }

    private Outcome invalidRequest(String rawId) {
        return error(HttpStatus.BAD_REQUEST, INVALID_REQUEST_CODE, INVALID_REQUEST_MESSAGE, rawId);
    }

    private Outcome error(HttpStatus status, int code, String message, String rawId) {
        ObjectNode document = objectMapper.createObjectNode();
        document.put(FIELD_JSONRPC, JSONRPC_VERSION);
        document.set(FIELD_ID, idNode(rawId));
        ObjectNode error = document.putObject(FIELD_ERROR);
        error.put(FIELD_CODE, code);
        error.put(FIELD_MESSAGE, message);
        return Outcome.json(status, document.toString());
    }

    private JsonNode idNode(String rawId) {
        if (rawId == null) {
            return NullNode.getInstance();
        }
        try {
            return objectMapper.readTree(rawId);
        } catch (JsonProcessingException e) {
            return NullNode.getInstance();
        }
    }

    private static JsonNode params(JsonNode root) {
        JsonNode params = root.get(FIELD_PARAMS);
        return ((params != null) && params.isObject()) ? params : null;
    }

    private static String textArgument(JsonNode arguments) {
        if ((arguments == null) || !arguments.isObject()) {
            return "";
        }
        JsonNode text = arguments.get(FIELD_TEXT);
        return ((text == null) || !text.isTextual()) ? "" : text.asText();
    }

    private static boolean isScalarId(JsonNode idNode) {
        return idNode.isTextual() || idNode.isNumber() || idNode.isNull();
    }

    /**
     * Outcome of handling one HTTP request of the mock MCP server.
     *
     * @param status      HTTP status of the response
     * @param contentType content type of the response body, {@code null} without a body
     * @param body        body of the response, {@code null} without a body
     * @param sessionId   session ID to issue in the {@code Mcp-Session-Id} header, {@code null}
     *                    when no session was created
     */
    public record Outcome(HttpStatus status, MediaType contentType, String body, String sessionId) {

        static Outcome json(HttpStatus status, String body) {
            return new Outcome(status, MediaType.APPLICATION_JSON, body, null);
        }

        static Outcome json(HttpStatus status, String body, String sessionId) {
            return new Outcome(status, MediaType.APPLICATION_JSON, body, sessionId);
        }

        static Outcome eventStream(String body) {
            return new Outcome(HttpStatus.OK, MediaType.TEXT_EVENT_STREAM, body, null);
        }

        static Outcome empty(HttpStatus status) {
            return new Outcome(status, null, null, null);
        }

    }

}
