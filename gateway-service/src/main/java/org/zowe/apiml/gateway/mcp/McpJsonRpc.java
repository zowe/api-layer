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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;

/**
 * JSON-RPC 2.0 constants and error responses of the MCP Streamable HTTP handling of the Gateway.
 * JSON-RPC error codes are defined once here so that all MCP filters answer consistently.
 */
public final class McpJsonRpc {

    /**
     * Version of the JSON-RPC protocol carried by MCP messages.
     */
    public static final String VERSION = "2.0";

    /**
     * Fields of the JSON-RPC 2.0 envelope, defined once for the whole MCP handling.
     */
    public static final String FIELD_JSONRPC = "jsonrpc";
    public static final String FIELD_METHOD = "method";
    public static final String FIELD_ID = "id";
    public static final String FIELD_RESULT = "result";
    public static final String FIELD_ERROR = "error";

    /**
     * Code and message of the JSON-RPC Parse error.
     */
    public static final int PARSE_ERROR_CODE = -32700;
    public static final String PARSE_ERROR_MESSAGE = "Parse error";

    /**
     * Code and message of the JSON-RPC Invalid Request error.
     */
    public static final int INVALID_REQUEST_CODE = -32600;
    public static final String INVALID_REQUEST_MESSAGE = "Invalid Request";

    /**
     * Code and message of the JSON-RPC Method not found error, used for methods the Gateway
     * does not allow to reach an MCP-enabled service.
     */
    public static final int METHOD_NOT_FOUND_CODE = -32601;
    public static final String METHOD_NOT_FOUND_MESSAGE = "Method not found";

    /**
     * Code and message of the JSON-RPC Invalid params error, used when the parameters of a method
     * invocation are not accepted.
     */
    public static final int INVALID_PARAMS_CODE = -32602;
    public static final String INVALID_PARAMS_MESSAGE = "Invalid params";

    /**
     * Code of the JSON-RPC error answering an MCP request whose target the caller is not
     * allowed to access.
     */
    public static final int ACCESS_DENIED_CODE = -32003;

    /**
     * Code of the JSON-RPC error answering an MCP request rejected by a workload limit of the
     * Gateway (rate or concurrency).
     */
    public static final int LIMIT_EXCEEDED_CODE = -32029;

    /**
     * Code and message of the JSON-RPC Internal error, used when the Gateway fails closed on a
     * response it must not relay unfiltered.
     */
    public static final int INTERNAL_ERROR_CODE = -32603;
    public static final String INTERNAL_ERROR_MESSAGE = "Internal error";

    private static final char[] HEX_DIGITS = "0123456789abcdef".toCharArray();

    private McpJsonRpc() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * Writes a JSON-RPC error response. The body never echoes anything from the request but
     * the id, which must already be a JSON value produced by {@link McpMessageParser}
     * (a string, a number or {@code null}).
     *
     * @param exchange current exchange
     * @param status   HTTP status of the response
     * @param code     JSON-RPC error code
     * @param message  JSON-RPC error message, escaped as a JSON string
     * @param rawId    JSON value of the request id, {@code null} to answer with {@code null}
     * @return completion of the error response
     */
    public static Mono<Void> writeError(
        ServerWebExchange exchange,
        HttpStatus status,
        int code,
        String message,
        String rawId
    ) {
        byte[] body = errorDocument(code, message, rawId).getBytes(StandardCharsets.UTF_8);
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(body)));
    }

    /**
     * Builds the JSON-RPC 2.0 error document. The document never echoes anything from the
     * request but the id, which must already be a JSON value produced by
     * {@link McpMessageParser} (a string, a number or {@code null}).
     *
     * @param code    JSON-RPC error code
     * @param message JSON-RPC error message, escaped as a JSON string
     * @param rawId   JSON value of the request id, {@code null} to answer with {@code null}
     * @return the error document as JSON text
     */
    public static String errorDocument(int code, String message, String rawId) {
        String id = (rawId == null) ? "null" : rawId;
        return "{\"jsonrpc\":\"" + VERSION + "\",\"error\":{\"code\":" + code
            + ",\"message\":\"" + escape(message) + "\"},\"id\":" + id + "}";
    }

    /**
     * Writes a JSON-RPC result response. The document never echoes anything from the request
     * but the id, which must already be a JSON value produced by {@link McpMessageParser}
     * (a string, a number or {@code null}).
     *
     * @param exchange     current exchange
     * @param status       HTTP status of the response
     * @param objectMapper mapper used to serialize the response
     * @param rawId        JSON value of the request id, {@code null} to answer with {@code null}
     * @param result       result of the request
     * @return completion of the response
     */
    public static Mono<Void> writeResult(
        ServerWebExchange exchange,
        HttpStatus status,
        ObjectMapper objectMapper,
        String rawId,
        ObjectNode result
    ) {
        ObjectNode document = objectMapper.createObjectNode();
        document.put(FIELD_JSONRPC, VERSION);
        document.set(FIELD_ID, idNode(objectMapper, rawId));
        document.set(FIELD_RESULT, result);
        byte[] body;
        try {
            body = objectMapper.writeValueAsBytes(document);
        } catch (JsonProcessingException e) {
            return writeEmpty(exchange, HttpStatus.INTERNAL_SERVER_ERROR);
        }
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(body)));
    }

    /**
     * @param objectMapper mapper used to read the id
     * @param rawId        JSON value of the request id, may be {@code null}
     * @return the id as a JSON node, {@code null} when the request has no id
     */
    public static JsonNode idNode(ObjectMapper objectMapper, String rawId) {
        if (rawId == null) {
            return NullNode.getInstance();
        }
        try {
            return objectMapper.readTree(rawId);
        } catch (JsonProcessingException e) {
            return NullNode.getInstance();
        }
    }

    /**
     * Writes an error response without a body.
     *
     * @param exchange current exchange
     * @param status   HTTP status of the response
     * @return completion of the error response
     */
    public static Mono<Void> writeEmpty(ServerWebExchange exchange, HttpStatus status) {
        exchange.getResponse().setStatusCode(status);
        return exchange.getResponse().setComplete();
    }

    private static String escape(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder escaped = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char character = text.charAt(i);
            if (character == '"') {
                escaped.append("\\\"");
            } else if (character == '\\') {
                escaped.append("\\\\");
            } else if (character < 0x20) {
                escaped.append("\\u")
                    .append(HEX_DIGITS[(character >> 12) & 0xF])
                    .append(HEX_DIGITS[(character >> 8) & 0xF])
                    .append(HEX_DIGITS[(character >> 4) & 0xF])
                    .append(HEX_DIGITS[character & 0xF]);
            } else {
                escaped.append(character);
            }
        }
        return escaped.toString();
    }

}
