/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.filters;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBuffers;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.gateway.mcp.McpJsonRpc;
import org.zowe.apiml.gateway.mcp.McpMessage;
import org.zowe.apiml.gateway.mcp.McpMessageParser;
import org.zowe.apiml.gateway.mcp.McpMessageProperties;
import org.zowe.apiml.gateway.mcp.McpOtelAttributes;
import org.zowe.apiml.gateway.mcp.McpRequestParams;
import org.zowe.apiml.gateway.mcp.McpToolCallArguments;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;

/**
 * Route filter of MCP-enabled services: parses the JSON-RPC 2.0 message carried by POST requests,
 * stores the parsed {@link McpMessage} on the exchange and forwards the body unchanged. GET and
 * DELETE (the SSE stream and session end) pass through unparsed.
 * <p>
 * A body larger than {@code apiml.mcp.maxRequestBodySize} is answered with HTTP 413, a body that
 * is not one JSON-RPC 2.0 message with HTTP 400 and the corresponding JSON-RPC error; neither is
 * forwarded to the service.
 */
@Service
@Slf4j
public class McpMessageFilterFactory extends AbstractGatewayFilterFactory<McpMessageFilterFactory.Config> {

    public static final String NAME = "McpMessageFilterFactory";

    private static final byte[] EMPTY_BODY = new byte[0];

    private final McpMessageProperties properties;
    private final McpMessageParser parser;
    private final ObjectMapper objectMapper;

    public McpMessageFilterFactory(McpMessageProperties properties, ObjectMapper objectMapper) {
        super(Config.class);
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.parser = new McpMessageParser(objectMapper);
    }

    @Override
    public GatewayFilter apply(Config config) {
        return (exchange, chain) -> {
            ServerHttpRequest request = exchange.getRequest();
            if (!HttpMethod.POST.equals(request.getMethod())) {
                return chain.filter(exchange);
            }

            int limit = properties.getMaxRequestBodySize();
            if (request.getHeaders().getContentLength() > limit) {
                return rejectTooLarge(exchange, limit);
            }

            return DataBufferUtils.join(request.getBody(), limit)
                .map(McpMessageFilterFactory::readBytes)
                .defaultIfEmpty(EMPTY_BODY)
                .flatMap(bytes -> filterPost(exchange, chain, bytes))
                .onErrorResume(DataBufferLimitException.class, e -> rejectTooLarge(exchange, limit));
        };
    }

    private Mono<Void> filterPost(ServerWebExchange exchange, GatewayFilterChain chain, byte[] bytes) {
        McpMessageParser.Result result = parser.parse(new String(bytes, StandardCharsets.UTF_8));
        if (!result.isValid()) {
            return rejectInvalid(exchange, result.error());
        }

        ServerHttpRequest request = exchange.getRequest();
        McpMessage message = result.message().withDelivery(
            request.getHeaders().getFirst(McpMessage.SESSION_ID_HEADER),
            request.getHeaders().getFirst(McpMessage.PROTOCOL_VERSION_HEADER)
        );
        exchange.getAttributes().put(McpMessage.EXCHANGE_ATTRIBUTE, message);
        McpOtelAttributes.recordOn(exchange, message);
        if (McpMessageParser.METHOD_TOOLS_CALL.equals(message.method())) {
            recordArguments(exchange, bytes);
        } else {
            recordParams(exchange, bytes);
        }
        log.debug("MCP message parsed: kind={}, method={}", message.kind(), message.method());
        return chain.filter(withBody(exchange, bytes));
    }

    /**
     * Keeps the {@code params.arguments} of a {@code tools/call} request on the exchange for the
     * components that decide about the call (see {@link McpToolCallArguments}).
     */
    private void recordArguments(ServerWebExchange exchange, byte[] bytes) {
        JsonNode arguments = McpToolCallArguments.extract(objectMapper, bytes);
        if (arguments != null) {
            exchange.getAttributes().put(McpToolCallArguments.EXCHANGE_ATTRIBUTE, arguments);
        }
    }

    /**
     * Keeps the {@code params} of a method other than {@code tools/call} on the exchange for the
     * conditions of the embedded policy engine (see {@link McpRequestParams}).
     */
    private void recordParams(ServerWebExchange exchange, byte[] bytes) {
        JsonNode params = McpRequestParams.extract(objectMapper, bytes);
        if (params != null) {
            exchange.getAttributes().put(McpRequestParams.EXCHANGE_ATTRIBUTE, params);
        }
    }

    private Mono<Void> rejectInvalid(ServerWebExchange exchange, McpMessageParser.Error error) {
        if (error == McpMessageParser.Error.PARSE_ERROR) {
            log.debug("Rejected an MCP request with a malformed JSON body");
            return McpJsonRpc.writeError(exchange, HttpStatus.BAD_REQUEST,
                McpJsonRpc.PARSE_ERROR_CODE, McpJsonRpc.PARSE_ERROR_MESSAGE, null);
        }
        log.debug("Rejected an MCP request that is not a single JSON-RPC 2.0 message");
        return McpJsonRpc.writeError(exchange, HttpStatus.BAD_REQUEST,
            McpJsonRpc.INVALID_REQUEST_CODE, McpJsonRpc.INVALID_REQUEST_MESSAGE, null);
    }

    private Mono<Void> rejectTooLarge(ServerWebExchange exchange, int limit) {
        log.debug("Rejected an MCP request body larger than {} bytes", limit);
        return McpJsonRpc.writeEmpty(exchange, HttpStatus.PAYLOAD_TOO_LARGE);
    }

    private static byte[] readBytes(DataBuffer buffer) {
        try {
            byte[] bytes = new byte[buffer.readableByteCount()];
            buffer.read(bytes);
            return bytes;
        } finally {
            DataBuffers.release(buffer);
        }
    }

    private static ServerWebExchange withBody(ServerWebExchange exchange, byte[] bytes) {
        ServerHttpRequest decorated = new ServerHttpRequestDecorator(exchange.getRequest()) {
            @Override
            public Flux<DataBuffer> getBody() {
                return Flux.defer(() -> Flux.just(exchange.getResponse().bufferFactory().wrap(bytes)));
            }
        };
        return exchange.mutate().request(decorated).build();
    }

    @SuppressWarnings("squid:S2094")
    public static class Config {
    }

}
