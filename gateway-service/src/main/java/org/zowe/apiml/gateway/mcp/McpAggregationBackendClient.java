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
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.mcp.ConditionalOnMcpEnabled;
import org.zowe.apiml.mcp.McpResponseDecoder;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Calls the backend MCP servers of the aggregated MCP endpoint. Every call goes through the
 * Gateway's own route (loopback to the Gateway's external URL plus the backend
 * {@code apiml.mcp.path}) carrying the credential of the originating client, so the
 * authentication scheme, the allow-list, the per-tool SAF authorization, the list filtering, the
 * OTel attributes and the audit of the MCP-enabled services apply unchanged.
 * <p>
 * Only the loopback request carries the credential; the Gateway never connects to a backend
 * instance directly. Bodies of the responses that are inspected ({@code initialize},
 * {@code tools/list}) are limited by {@code apiml.mcp.maxResponseBodySize}; the response of a
 * {@code tools/call} is relayed as a stream without buffering it, so Server-Sent Events stay
 * streaming.
 */
@Slf4j
@ConditionalOnMcpEnabled
@Component
public class McpAggregationBackendClient {

    private static final String ACCEPT = MediaType.APPLICATION_JSON_VALUE + ", " + MediaType.TEXT_EVENT_STREAM_VALUE;
    private static final String FIELD_PARAMS = "params";
    private static final String FIELD_CURSOR = "cursor";
    private static final String FIELD_NEXT_CURSOR = "nextCursor";
    private static final String FIELD_NAME = "name";
    private static final String FIELD_TOOLS = "tools";
    private static final String FIELD_RESULT = McpJsonRpc.FIELD_RESULT;
    private static final String FIELD_CAPABILITIES = "capabilities";
    private static final String FIELD_CLIENT_INFO = "clientInfo";
    private static final String FIELD_PROTOCOL_VERSION = "protocolVersion";
    private static final String FIELD_VERSION = "version";
    private static final int INTERNAL_ID = 1;
    private static final int MAX_PAGES = 100;
    private static final byte[] EMPTY_BODY = new byte[0];

    private final WebClient client;
    private final McpProperties mcpProperties;
    private final McpAggregationProperties aggregationProperties;
    private final McpResponseProperties responseProperties;
    private final ObjectMapper objectMapper;
    private final McpResponseDecoder decoder;

    public McpAggregationBackendClient(
        @Qualifier("webClientClientCert") WebClient webClient,
        McpProperties mcpProperties,
        McpAggregationProperties aggregationProperties,
        McpResponseProperties responseProperties,
        ObjectMapper objectMapper
    ) {
        this.mcpProperties = mcpProperties;
        this.aggregationProperties = aggregationProperties;
        this.responseProperties = responseProperties;
        this.objectMapper = objectMapper;
        this.decoder = new McpResponseDecoder(objectMapper);
        this.client = webClient.mutate()
            .codecs(configurer -> configurer.defaultCodecs().maxInMemorySize(responseProperties.getMaxResponseBodySize()))
            .build();
    }

    /**
     * Opens a backend session: sends {@code initialize}, keeps the {@code Mcp-Session-Id} the
     * backend assigned and acknowledges it with {@code notifications/initialized}.
     *
     * @param backend       backend MCP server
     * @param credentials   credential of the originating client
     * @param clientVersion version reported in {@code clientInfo.version}
     * @return the backend {@code Mcp-Session-Id}, empty when the backend assigned none
     */
    public Mono<String> initialize(McpAggregationBackend backend, HttpHeaders credentials, String clientVersion) {
        ObjectNode request = objectMapper.createObjectNode();
        request.put(McpJsonRpc.FIELD_JSONRPC, McpJsonRpc.VERSION);
        request.put(McpJsonRpc.FIELD_ID, INTERNAL_ID);
        request.put(McpJsonRpc.FIELD_METHOD, McpAggregationController.METHOD_INITIALIZE);
        ObjectNode params = request.putObject(FIELD_PARAMS);
        params.put(FIELD_PROTOCOL_VERSION, McpAggregationController.PROTOCOL_VERSION);
        params.putObject(FIELD_CAPABILITIES);
        ObjectNode clientInfo = params.putObject(FIELD_CLIENT_INFO);
        clientInfo.put(FIELD_NAME, McpAggregationController.SERVER_NAME);
        clientInfo.put(FIELD_VERSION,
            StringUtils.defaultIfBlank(clientVersion, McpAggregationController.UNKNOWN_VERSION));

        return post(backend, credentials, null, serialize(request))
            .flatMap(response -> {
                if (!response.statusCode().is2xxSuccessful()) {
                    return Mono.error(new BackendException("initialize answered HTTP "
                        + response.statusCode().value()));
                }
                String sessionId = StringUtils.defaultString(
                    response.headers().getFirst(McpMessage.SESSION_ID_HEADER));
                return acknowledge(backend, credentials, sessionId).thenReturn(sessionId);
            });
    }

    /**
     * Lists the tools of one backend MCP server: requests every page (following
     * {@code result.nextCursor}) and returns the tools with their names prefixed by
     * {@code <serviceId><separator>} so that tools of different services never collide.
     *
     * @param backend     backend MCP server
     * @param sessionId   backend {@code Mcp-Session-Id}, may be blank
     * @param credentials credential of the originating client
     * @return all tools of the backend in one list
     */
    public Mono<List<JsonNode>> listTools(McpAggregationBackend backend, String sessionId, HttpHeaders credentials) {
        return listPage(backend, sessionId, credentials, null, 1, new ArrayList<>(), 0);
    }

    private Mono<List<JsonNode>> listPage(
        McpAggregationBackend backend,
        String sessionId,
        HttpHeaders credentials,
        String cursor,
        int page,
        List<JsonNode> collected,
        int collectedBytes
    ) {
        if (page > MAX_PAGES) {
            return Mono.error(new BackendException("tools/list exceeded " + MAX_PAGES + " pages"));
        }
        return post(backend, credentials, sessionId, serialize(toolsListRequest(cursor)))
            .flatMap(response -> {
                if (!response.statusCode().is2xxSuccessful()) {
                    return Mono.error(new BackendException("tools/list answered HTTP "
                        + response.statusCode().value()));
                }
                int totalBytes = collectedBytes + response.body().length;
                if (totalBytes > responseProperties.getMaxResponseBodySize()) {
                    return Mono.error(new BackendException("tools/list response exceeds the response body limit"));
                }
                McpResponseDecoder.Decoded decoded = decoder.decode(
                    response.headers().getContentType(),
                    new String(response.body(), StandardCharsets.UTF_8),
                    String.valueOf(INTERNAL_ID)
                );
                if (!decoded.hasResponse()) {
                    return Mono.error(new BackendException("tools/list answered no JSON-RPC response"));
                }
                JsonNode result = decoded.response().get(FIELD_RESULT);
                if ((result == null) || !result.isObject()) {
                    return Mono.error(new BackendException("tools/list answered no result object"));
                }
                addTools(backend, result.get(FIELD_TOOLS), collected);
                JsonNode nextCursor = result.get(FIELD_NEXT_CURSOR);
                if ((nextCursor == null) || !nextCursor.isTextual() || StringUtils.isBlank(nextCursor.asText())) {
                    return Mono.just(List.copyOf(collected));
                }
                return listPage(backend, sessionId, credentials, nextCursor.asText(), page + 1, collected, totalBytes);
            });
    }

    private void addTools(McpAggregationBackend backend, JsonNode tools, List<JsonNode> collected) {
        if ((tools == null) || !tools.isArray()) {
            return;
        }
        for (JsonNode tool : tools) {
            if (!(tool instanceof ObjectNode objectTool)) {
                continue;
            }
            JsonNode name = objectTool.get(FIELD_NAME);
            if ((name == null) || !name.isTextual() || StringUtils.isBlank(name.asText())) {
                continue;
            }
            ObjectNode copy = objectTool.deepCopy();
            copy.put(FIELD_NAME,
                backend.serviceId() + aggregationProperties.getSeparator() + name.asText());
            collected.add(copy);
        }
    }

    private ObjectNode toolsListRequest(String cursor) {
        ObjectNode request = objectMapper.createObjectNode();
        request.put(McpJsonRpc.FIELD_JSONRPC, McpJsonRpc.VERSION);
        request.put(McpJsonRpc.FIELD_ID, INTERNAL_ID);
        request.put(McpJsonRpc.FIELD_METHOD, McpMessageParser.METHOD_TOOLS_LIST);
        ObjectNode params = request.putObject(FIELD_PARAMS);
        if (StringUtils.isNotBlank(cursor)) {
            params.put(FIELD_CURSOR, cursor);
        }
        return request;
    }

    private Mono<Void> acknowledge(McpAggregationBackend backend, HttpHeaders credentials, String sessionId) {
        ObjectNode notification = objectMapper.createObjectNode();
        notification.put(McpJsonRpc.FIELD_JSONRPC, McpJsonRpc.VERSION);
        notification.put(McpJsonRpc.FIELD_METHOD, McpAggregationController.METHOD_NOTIFICATIONS_INITIALIZED);
        return post(backend, credentials, sessionId, serialize(notification))
            .flatMap(response -> response.statusCode().is2xxSuccessful()
                ? Mono.<Void>empty()
                : Mono.error(new BackendException("notifications/initialized answered HTTP "
                    + response.statusCode().value())));
    }

    /**
     * Relays a {@code tools/call} request to a backend MCP server. The response (HTTP status,
     * content type and body) is streamed to the client without buffering, so a JSON answer and a
     * Server-Sent Events stream are relayed as they arrive.
     *
     * @param exchange    exchange of the aggregated request the response is written to
     * @param backend     backend MCP server
     * @param sessionId   backend {@code Mcp-Session-Id}, may be blank
     * @param credentials credential of the originating client
     * @param body        JSON-RPC request with the tool name of the backend
     * @return completion of the relayed response
     */
    public Mono<Void> callTool(
        ServerWebExchange exchange,
        McpAggregationBackend backend,
        String sessionId,
        HttpHeaders credentials,
        byte[] body
    ) {
        return client.post()
            .uri(uri(backend))
            .headers(headers -> applyHeaders(headers, credentials, sessionId, true))
            .bodyValue(body)
            .exchangeToMono(upstream -> {
                ServerHttpResponse downstream = exchange.getResponse();
                downstream.setStatusCode(upstream.statusCode());
                MediaType contentType = upstream.headers().contentType().orElse(null);
                if (contentType != null) {
                    downstream.getHeaders().setContentType(contentType);
                }
                return downstream.writeWith(upstream.bodyToFlux(DataBuffer.class));
            });
    }

    /**
     * Ends a backend session (best effort).
     *
     * @param backend     backend MCP server
     * @param sessionId   backend {@code Mcp-Session-Id}, may be blank
     * @param credentials credential of the originating client
     * @return completion of the DELETE call
     */
    public Mono<Void> endSession(McpAggregationBackend backend, String sessionId, HttpHeaders credentials) {
        if (StringUtils.isBlank(sessionId)) {
            return Mono.empty();
        }
        return client.delete()
            .uri(uri(backend))
            .headers(headers -> applyHeaders(headers, credentials, sessionId, false))
            .exchangeToMono(response -> response.bodyToMono(byte[].class).defaultIfEmpty(EMPTY_BODY)
                .flatMap(bytes -> response.statusCode().is2xxSuccessful()
                    ? Mono.<Void>empty()
                    : Mono.error(new BackendException("DELETE answered HTTP " + response.statusCode().value()))));
    }

    private Mono<BufferedResponse> post(
        McpAggregationBackend backend,
        HttpHeaders credentials,
        String sessionId,
        byte[] body
    ) {
        return client.post()
            .uri(uri(backend))
            .headers(headers -> applyHeaders(headers, credentials, sessionId, true))
            .bodyValue(body)
            .exchangeToMono(response -> response.bodyToMono(byte[].class)
                .defaultIfEmpty(EMPTY_BODY)
                .map(bytes -> new BufferedResponse(
                    response.statusCode(), response.headers().asHttpHeaders(), bytes)));
    }

    private String uri(McpAggregationBackend backend) {
        return mcpProperties.getBaseUrl() + backend.path();
    }

    private static void applyHeaders(
        HttpHeaders headers,
        HttpHeaders credentials,
        String sessionId,
        boolean post
    ) {
        headers.addAll(credentials);
        if (post) {
            headers.set(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE);
        }
        headers.set(HttpHeaders.ACCEPT, ACCEPT);
        headers.set(McpMessage.PROTOCOL_VERSION_HEADER, McpAggregationController.PROTOCOL_VERSION);
        if (StringUtils.isNotBlank(sessionId)) {
            headers.set(McpMessage.SESSION_ID_HEADER, sessionId);
        }
    }

    private byte[] serialize(JsonNode document) {
        try {
            return objectMapper.writeValueAsBytes(document);
        } catch (IOException e) {
            throw new BackendException("Cannot serialize a JSON-RPC message for a backend MCP server");
        }
    }

    /**
     * Response of a backend MCP server whose body was read to be inspected.
     */
    private record BufferedResponse(HttpStatusCode statusCode, HttpHeaders headers, byte[] body) {

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof BufferedResponse that)) {
                return false;
            }
            return Objects.equals(statusCode, that.statusCode)
                && Objects.equals(headers, that.headers)
                && Arrays.equals(body, that.body);
        }

        @Override
        public int hashCode() {
            return (31 * Objects.hash(statusCode, headers)) + Arrays.hashCode(body);
        }

        @Override
        public String toString() {
            return "BufferedResponse[statusCode=" + statusCode + ", headers=" + headers
                + ", body=" + Arrays.toString(body) + "]";
        }

    }

    /**
     * Failure of a call to a backend MCP server. The message carries only the failing step and
     * an HTTP status or a limit, never a token, an argument or a body.
     */
    static class BackendException extends RuntimeException {

        BackendException(String message) {
            super(message);
        }

    }

}
