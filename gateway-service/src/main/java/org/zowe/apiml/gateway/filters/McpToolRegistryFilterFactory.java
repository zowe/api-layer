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
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.reactivestreams.Subscription;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferFactory;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.http.server.reactive.ServerHttpResponseDecorator;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;
import org.zowe.apiml.gateway.mcp.McpJsonRpc;
import org.zowe.apiml.gateway.mcp.McpMessage;
import org.zowe.apiml.gateway.mcp.McpMessageParser;
import org.zowe.apiml.gateway.mcp.McpResponseDecoder;
import org.zowe.apiml.gateway.mcp.McpResponseProperties;
import org.zowe.apiml.gateway.mcp.McpToolRegistry;
import org.zowe.apiml.message.core.MessageService;
import reactor.core.publisher.BaseSubscriber;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Route filter of MCP-enabled services: records the tools of a successful {@code tools/list}
 * response in the {@link McpToolRegistry} and relays the response unchanged.
 * <p>
 * Only successful (2xx) responses with a JSON or Server-Sent Events content type to a
 * {@code tools/list} request are buffered; every other response (for example the streamed
 * Server-Sent Events response of a {@code tools/call}) is relayed as a stream without being
 * inspected. Buffered responses are capped by {@code apiml.mcp.maxResponseBodySize}; a larger
 * response is relayed unchanged and a warning is logged.
 */
@Service
@Slf4j
public class McpToolRegistryFilterFactory extends AbstractGatewayFilterFactory<McpToolRegistryFilterFactory.Config> {

    public static final String NAME = "McpToolRegistryFilterFactory";

    /**
     * Message key of the warning logged when a response of an MCP-enabled service is too large to
     * be inspected.
     */
    public static final String RESPONSE_NOT_INSPECTED_KEY = "org.zowe.apiml.gateway.mcp.responseNotInspected";

    private final McpToolRegistry registry;
    private final McpResponseProperties properties;
    private final MessageService messageService;
    private final McpResponseDecoder decoder;

    public McpToolRegistryFilterFactory(
        McpToolRegistry registry,
        McpResponseProperties properties,
        ObjectMapper objectMapper,
        MessageService messageService
    ) {
        super(Config.class);
        this.registry = registry;
        this.properties = properties;
        this.messageService = messageService;
        this.decoder = new McpResponseDecoder(objectMapper);
    }

    @Override
    public GatewayFilter apply(Config config) {
        String serviceId = (config == null) ? null : config.getServiceId();
        return (exchange, chain) -> {
            McpMessage message = exchange.getAttribute(McpMessage.EXCHANGE_ATTRIBUTE);
            if (StringUtils.isBlank(serviceId) || (message == null) || !message.isRequest()
                || !McpMessageParser.METHOD_TOOLS_LIST.equals(message.method())) {
                return chain.filter(exchange);
            }
            ServerHttpResponseDecorator decorator = new InspectingResponseDecorator(
                exchange.getResponse(), message, serviceId);
            return chain.filter(exchange.mutate().response(decorator).build());
        };
    }

    /**
     * Marks an over-sized response as not inspectable and relays it unchanged.
     *
     * @param serviceId service id of the MCP-enabled service
     * @param limit     configured maximum inspected response body size in bytes
     */
    private void warnNotInspected(String serviceId, int limit) {
        log.warn(messageService.createMessage(RESPONSE_NOT_INSPECTED_KEY, serviceId, String.valueOf(limit))
            .mapToLogMessage());
    }

    private void recordTools(McpMessage message, String serviceId, MediaType contentType, byte[] bytes) {
        try {
            McpResponseDecoder.Decoded decoded = decoder.decode(
                contentType, new String(bytes, StandardCharsets.UTF_8), message.rawId());
            if (!decoded.hasResponse()) {
                log.debug("MCP tools/list response of service '{}' is not decodable", serviceId);
                return;
            }
            JsonNode response = decoded.response();
            if (response.has(McpJsonRpc.FIELD_ERROR) || !response.has(McpJsonRpc.FIELD_RESULT)) {
                log.debug("MCP tools/list response of service '{}' is not successful", serviceId);
                return;
            }
            JsonNode result = response.get(McpJsonRpc.FIELD_RESULT);
            if (result.isObject()) {
                registry.record(serviceId, message.cursor(), result);
            }
        } catch (RuntimeException e) {
            log.debug("MCP tools/list response of service '{}' could not be recorded", serviceId, e);
        }
    }

    private static byte[] copyBytes(List<DataBuffer> buffers) {
        int length = 0;
        for (DataBuffer buffer : buffers) {
            length += buffer.readableByteCount();
        }
        byte[] bytes = new byte[length];
        int offset = 0;
        for (DataBuffer buffer : buffers) {
            int readable = buffer.readableByteCount();
            buffer.read(bytes, offset, readable);
            offset += readable;
        }
        return bytes;
    }

    private static void release(List<DataBuffer> buffers) {
        for (DataBuffer buffer : buffers) {
            DataBufferUtils.release(buffer);
        }
    }

    /**
     * Response decorator that buffers the response up to the configured cap, records its tools and
     * relays the bytes unchanged. On exceeding the cap the already buffered chunks and all further
     * chunks are passed through as they arrive.
     */
    private final class InspectingResponseDecorator extends ServerHttpResponseDecorator {

        private final McpMessage message;
        private final String serviceId;

        private InspectingResponseDecorator(ServerHttpResponse delegate, McpMessage message, String serviceId) {
            super(delegate);
            this.message = message;
            this.serviceId = serviceId;
        }

        @Override
        public Mono<Void> writeWith(org.reactivestreams.Publisher<? extends DataBuffer> body) {
            if (!shouldInspect()) {
                return super.writeWith(body);
            }
            return super.writeWith(inspect(body));
        }

        @Override
        public Mono<Void> writeAndFlushWith(
            org.reactivestreams.Publisher<? extends org.reactivestreams.Publisher<? extends DataBuffer>> body
        ) {
            if (!shouldInspect()) {
                return super.writeAndFlushWith(body);
            }
            return super.writeWith(inspect(Flux.from(body).concatMap(Flux::from)));
        }

        private boolean shouldInspect() {
            HttpStatusCode status = getStatusCode();
            if ((status == null) || !status.is2xxSuccessful()) {
                return false;
            }
            MediaType contentType = getHeaders().getContentType();
            if (contentType == null) {
                return false;
            }
            return contentType.isCompatibleWith(MediaType.APPLICATION_JSON)
                || contentType.isCompatibleWith(MediaType.TEXT_EVENT_STREAM);
        }

        private Flux<DataBuffer> inspect(org.reactivestreams.Publisher<? extends DataBuffer> body) {
            int limit = properties.getMaxResponseBodySize();
            DataBufferFactory bufferFactory = getDelegate().bufferFactory();
            MediaType contentType = getHeaders().getContentType();
            return Flux.create(sink -> {
                List<DataBuffer> buffered = new ArrayList<>();
                long[] total = {0L};
                boolean[] overflow = {false};
                AtomicReference<Subscription> upstream = new AtomicReference<>();
                sink.onRequest(requested -> {
                    Subscription subscription = upstream.get();
                    if (subscription != null) {
                        subscription.request(requested);
                    }
                });
                sink.onCancel(() -> {
                    Subscription subscription = upstream.get();
                    if (subscription != null) {
                        subscription.cancel();
                    }
                    release(buffered);
                    buffered.clear();
                });
                body.subscribe(new BaseSubscriber<DataBuffer>() {

                    @Override
                    protected void hookOnSubscribe(Subscription subscription) {
                        upstream.set(subscription);
                        subscription.request(Long.MAX_VALUE);
                    }

                    @Override
                    protected void hookOnNext(DataBuffer buffer) {
                        if (overflow[0]) {
                            sink.next(buffer);
                            return;
                        }
                        int readable = buffer.readableByteCount();
                        if (total[0] + readable > limit) {
                            overflow[0] = true;
                            warnNotInspected(serviceId, limit);
                            for (DataBuffer held : buffered) {
                                sink.next(held);
                            }
                            buffered.clear();
                            total[0] = 0L;
                            sink.next(buffer);
                            return;
                        }
                        total[0] += readable;
                        buffered.add(buffer);
                    }

                    @Override
                    protected void hookOnComplete() {
                        if (!overflow[0]) {
                            byte[] bytes = copyBytes(buffered);
                            release(buffered);
                            buffered.clear();
                            recordTools(message, serviceId, contentType, bytes);
                            if (bytes.length > 0) {
                                sink.next(bufferFactory.wrap(bytes));
                            }
                        }
                        sink.complete();
                    }

                    @Override
                    protected void hookOnError(Throwable throwable) {
                        release(buffered);
                        buffered.clear();
                        sink.error(throwable);
                    }

                });
            });
        }

    }

    @Data
    @Validated
    public static class Config {

        private String serviceId;

    }

}
