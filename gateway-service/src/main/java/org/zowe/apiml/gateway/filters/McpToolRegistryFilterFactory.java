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
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.NettyWriteResponseFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferFactory;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponseDecorator;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.gateway.mcp.McpAuthorizationProperties;
import org.zowe.apiml.gateway.mcp.McpAuthorizer;
import org.zowe.apiml.gateway.mcp.McpJsonRpc;
import org.zowe.apiml.gateway.mcp.McpMessage;
import org.zowe.apiml.gateway.mcp.McpMessageParser;
import org.zowe.apiml.gateway.mcp.McpRequestUserId;
import org.zowe.apiml.gateway.mcp.McpResponseDecoder;
import org.zowe.apiml.gateway.mcp.McpResponseListFilter;
import org.zowe.apiml.gateway.mcp.McpResponseProperties;
import org.zowe.apiml.gateway.mcp.McpSafProfile;
import org.zowe.apiml.gateway.mcp.McpToolRegistry;
import org.zowe.apiml.message.core.MessageService;
import reactor.core.publisher.BaseSubscriber;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Route filter of MCP-enabled services: inspects the {@code tools/list} responses of the service.
 * <p>
 * Every successful response with a JSON or Server-Sent Events content type to a
 * {@code tools/list} request is buffered and its tools are recorded in the
 * {@link McpToolRegistry} from the unfiltered list. When
 * {@code apiml.mcp.authorization.enabled} is off, the response is relayed byte-for-byte.
 * <p>
 * When {@code apiml.mcp.authorization.enabled} is on, every tool the caller would be denied by
 * the {@link McpAuthorizer} is removed from {@code result.tools} before the response reaches the
 * client; {@code nextCursor} and all other fields and Server-Sent Events are kept. The SAF access
 * decision is computed once per tool per response. A successful response the Gateway cannot
 * decode (or one larger than {@code apiml.mcp.maxResponseBodySize}) is never relayed unfiltered:
 * it is replaced by the JSON-RPC error {@value McpJsonRpc#INTERNAL_ERROR_CODE} (fail closed, the
 * content type of the response is kept) and a warning is logged.
 * <p>
 * Every other response (for example the streamed Server-Sent Events response of a
 * {@code tools/call}, an error status, or a response to another request) is relayed as a stream
 * without being inspected or buffered.
 * <p>
 * The response is decorated by a filter ordered before
 * {@link NettyWriteResponseFilter#WRITE_RESPONSE_FILTER_ORDER} because the Gateway writes the
 * response body through the exchange present at that filter, so a decorator installed later in
 * the chain would not see the body. The decision whether the response belongs to a
 * {@code tools/list} request is therefore taken when the response is written, from the
 * {@link McpMessage} recorded on the exchange by {@link McpMessageFilterFactory}.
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

    /**
     * Message key of the warning logged when a {@code tools/list} response cannot be decoded and
     * the request is answered with a JSON-RPC error instead (fail closed).
     */
    public static final String RESPONSE_NOT_DECODED_KEY = "org.zowe.apiml.gateway.mcp.responseNotDecoded";

    private final McpToolRegistry registry;
    private final McpResponseProperties properties;
    private final McpAuthorizationProperties authorizationProperties;
    private final McpAuthorizer authorizer;
    private final MessageService messageService;
    private final McpResponseDecoder decoder;

    public McpToolRegistryFilterFactory(
        McpToolRegistry registry,
        McpResponseProperties properties,
        ObjectMapper objectMapper,
        MessageService messageService,
        McpAuthorizationProperties authorizationProperties,
        McpAuthorizer authorizer
    ) {
        super(Config.class);
        this.registry = registry;
        this.properties = properties;
        this.authorizationProperties = authorizationProperties;
        this.authorizer = authorizer;
        this.messageService = messageService;
        this.decoder = new McpResponseDecoder(objectMapper);
    }

    @Override
    public GatewayFilter apply(Config config) {
        String serviceId = (config == null) ? null : config.getServiceId();
        if (StringUtils.isBlank(serviceId)) {
            return (exchange, chain) -> chain.filter(exchange);
        }
        return new InspectingFilter(serviceId, authorizationProperties.isEnabled());
    }

    /**
     * Routes the response of the exchange through the
     * {@link InspectingResponseDecorator}. The filter runs before
     * {@link NettyWriteResponseFilter#WRITE_RESPONSE_FILTER_ORDER} so that the body written to the
     * client passes through the decorator; everything else is decided when the response is
     * written.
     */
    private final class InspectingFilter implements GatewayFilter, Ordered {

        private final String serviceId;
        private final boolean filterTools;

        private InspectingFilter(String serviceId, boolean filterTools) {
            this.serviceId = serviceId;
            this.filterTools = filterTools;
        }

        @Override
        public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
            ServerHttpResponseDecorator decorator = new InspectingResponseDecorator(
                exchange, serviceId, filterTools);
            return chain.filter(exchange.mutate().response(decorator).build());
        }

        @Override
        public int getOrder() {
            return NettyWriteResponseFilter.WRITE_RESPONSE_FILTER_ORDER - 1;
        }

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
     * Builds the fail-closed answer replacing a response that must not be relayed unfiltered: the
     * JSON-RPC error document, wrapped into a single Server-Sent Events event when the response
     * is an event stream so that the client keeps reading a valid stream.
     *
     * @param contentType content type of the replaced response
     * @param rawId       JSON value of the request id, {@code null} to answer with {@code null}
     * @return body of the error answer
     */
    static byte[] failClosedBody(MediaType contentType, String rawId) {
        String document = McpJsonRpc.errorDocument(
            McpJsonRpc.INTERNAL_ERROR_CODE, McpJsonRpc.INTERNAL_ERROR_MESSAGE, rawId);
        String body = ((contentType != null) && contentType.isCompatibleWith(MediaType.TEXT_EVENT_STREAM))
            ? "data: " + document + "\n\n"
            : document;
        return body.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Response decorator that buffers a {@code tools/list} response up to the configured cap,
     * records its tools and either relays the bytes unchanged or, when tool authorization is on,
     * filters the denied tools out of the response. On exceeding the cap of an uninspected
     * response the already buffered chunks and all further chunks are passed through as they
     * arrive; when the response is filtered, the over-sized response fails closed instead. A
     * response to another request is relayed unchanged without being buffered.
     */
    private final class InspectingResponseDecorator extends ServerHttpResponseDecorator {

        private final ServerWebExchange exchange;
        private final String serviceId;
        private final boolean filterTools;

        private InspectingResponseDecorator(
            ServerWebExchange exchange,
            String serviceId,
            boolean filterTools
        ) {
            super(exchange.getResponse());
            this.exchange = exchange;
            this.serviceId = serviceId;
            this.filterTools = filterTools;
        }

        /**
         * @return the {@code tools/list} request of the exchange, {@code null} when the response
         *     belongs to another request and must be relayed unchanged
         */
        private McpMessage toolsListMessage() {
            McpMessage message = exchange.getAttribute(McpMessage.EXCHANGE_ATTRIBUTE);
            if ((message == null) || !message.isRequest()
                || !McpMessageParser.METHOD_TOOLS_LIST.equals(message.method())) {
                return null;
            }
            return message;
        }

        @Override
        public Mono<Void> writeWith(org.reactivestreams.Publisher<? extends DataBuffer> body) {
            McpMessage message = toolsListMessage();
            if (message == null) {
                return super.writeWith(body);
            }
            if (!shouldInspect()) {
                if (!mustFailClosed()) {
                    return super.writeWith(body);
                }
                prepareRewrite();
                return super.writeWith(discardAndFailClosed(message, body));
            }
            if (filterTools) {
                prepareRewrite();
            }
            return super.writeWith(inspect(message, body));
        }

        @Override
        public Mono<Void> writeAndFlushWith(
            org.reactivestreams.Publisher<? extends org.reactivestreams.Publisher<? extends DataBuffer>> body
        ) {
            McpMessage message = toolsListMessage();
            if (message == null) {
                return super.writeAndFlushWith(body);
            }
            if (!shouldInspect()) {
                if (!mustFailClosed()) {
                    return super.writeAndFlushWith(body);
                }
                prepareRewrite();
                return super.writeWith(discardAndFailClosed(message, Flux.from(body).concatMap(Flux::from)));
            }
            if (filterTools) {
                prepareRewrite();
            }
            return super.writeWith(inspect(message, Flux.from(body).concatMap(Flux::from)));
        }

        private boolean shouldInspect() {
            if (!isSuccessful()) {
                return false;
            }
            MediaType contentType = getHeaders().getContentType();
            if (contentType == null) {
                return false;
            }
            return contentType.isCompatibleWith(MediaType.APPLICATION_JSON)
                || contentType.isCompatibleWith(MediaType.TEXT_EVENT_STREAM);
        }

        private boolean isSuccessful() {
            HttpStatusCode status = getStatusCode();
            return (status != null) && status.is2xxSuccessful();
        }

        /**
         * @return {@code true} when the successful response carries no MCP body the Gateway could
         *     decode, so it must be replaced by the JSON-RPC error instead of being relayed
         */
        private boolean mustFailClosed() {
            return filterTools && isSuccessful();
        }

        /**
         * Removes the content length of the upstream response because the body relayed to the
         * client may be rewritten by the filtering. Must be called before the response is written.
         */
        private void prepareRewrite() {
            getDelegate().getHeaders().remove(HttpHeaders.CONTENT_LENGTH);
        }

        private Flux<DataBuffer> discardAndFailClosed(
            McpMessage message,
            org.reactivestreams.Publisher<? extends DataBuffer> body
        ) {
            MediaType contentType = getHeaders().getContentType();
            DataBufferFactory bufferFactory = getDelegate().bufferFactory();
            return Flux.from(body)
                .doOnNext(DataBufferUtils::release)
                .then(Mono.fromSupplier(() -> bufferFactory.wrap(failClosed(message, contentType))))
                .flux();
        }

        /**
         * Logs the warning and returns the fail-closed answer of a response the Gateway could not
         * decode.
         */
        private byte[] failClosed(McpMessage message, MediaType contentType) {
            log.warn(messageService.createMessage(RESPONSE_NOT_DECODED_KEY,
                message.method(), serviceId).mapToLogMessage());
            return failClosedBody(contentType, message.rawId());
        }

        private Flux<DataBuffer> inspect(McpMessage message, org.reactivestreams.Publisher<? extends DataBuffer> body) {
            return filterTools ? inspectAndFilter(message, body) : inspectAndRecord(message, body);
        }

        /**
         * Buffers the response up to the configured cap, records its tools and relays the bytes
         * unchanged. On exceeding the cap the already buffered chunks and all further chunks are
         * passed through as they arrive.
         */
        private Flux<DataBuffer> inspectAndRecord(
            McpMessage message,
            org.reactivestreams.Publisher<? extends DataBuffer> body
        ) {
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

        /**
         * Buffers the response up to the configured cap and replaces it by the filtered response
         * (or by the fail-closed JSON-RPC error). The body is always fully buffered before the
         * first byte is emitted, so a response the Gateway cannot decode never reaches the client.
         */
        private Flux<DataBuffer> inspectAndFilter(
            McpMessage message,
            org.reactivestreams.Publisher<? extends DataBuffer> body
        ) {
            int limit = properties.getMaxResponseBodySize();
            DataBufferFactory bufferFactory = getDelegate().bufferFactory();
            MediaType contentType = getHeaders().getContentType();
            return Flux.defer(() -> {
                BufferedBody buffered = new BufferedBody(limit);
                return Flux.from(body)
                    .doOnNext(buffered::add)
                    .then(Mono.fromCallable(() -> filterResponse(message, buffered, contentType))
                        .subscribeOn(Schedulers.boundedElastic()))
                    .flatMapMany(bytes -> {
                        if (bytes.length == 0) {
                            return Flux.empty();
                        }
                        return Flux.just(bufferFactory.wrap(bytes));
                    })
                    .doFinally(signal -> buffered.release());
            });
        }

        /**
         * Records the unfiltered tools of the response in the registry, then filters the denied
         * tools out of the response relayed to the client.
         *
         * @return bytes of the response to relay: the original bytes when nothing was removed, the
         *     rewritten response document, or the fail-closed JSON-RPC error
         */
        private byte[] filterResponse(McpMessage message, BufferedBody buffered, MediaType contentType) {
            if (buffered.isOverflow()) {
                return failClosed(message, contentType);
            }
            byte[] bytes = buffered.bytes();
            try {
                McpResponseDecoder.Decoded decoded = decoder.decode(
                    contentType, new String(bytes, StandardCharsets.UTF_8), message.rawId());
                if (!decoded.hasResponse()) {
                    return failClosed(message, contentType);
                }
                JsonNode response = decoded.response();
                JsonNode result = response.get(McpJsonRpc.FIELD_RESULT);
                if (!response.has(McpJsonRpc.FIELD_ERROR) && (result != null) && result.isObject()) {
                    // the registry always sees the unfiltered list
                    registry.record(serviceId, message.cursor(), result);
                }
                String userId = McpRequestUserId.recorded(exchange);
                McpResponseListFilter.Outcome outcome = McpResponseListFilter.filter(
                    response, McpToolRegistry.FIELD_TOOLS, McpToolRegistry.FIELD_NAME,
                    name -> authorizer.isAllowed(serviceId, McpSafProfile.Kind.TOOL, name, userId));
                if (outcome.isUndecodable()) {
                    return failClosed(message, contentType);
                }
                if (!outcome.isRewritten()) {
                    return bytes;
                }
                return decoded.encode(outcome.response()).getBytes(StandardCharsets.UTF_8);
            } catch (RuntimeException e) {
                return failClosed(message, contentType);
            }
        }

    }

    /**
     * Body of a response buffered up to the configured cap.
     */
    private static final class BufferedBody {

        private final int limit;
        private final List<DataBuffer> buffers = new ArrayList<>();
        private long total;
        private boolean overflow;

        private BufferedBody(int limit) {
            this.limit = limit;
        }

        /**
         * Adds a chunk when it fits into the cap, otherwise marks the body as overflowing and
         * discards every chunk (including this one).
         */
        private void add(DataBuffer buffer) {
            if (overflow) {
                DataBufferUtils.release(buffer);
                return;
            }
            int readable = buffer.readableByteCount();
            if (total + readable > limit) {
                overflow = true;
                release();
                DataBufferUtils.release(buffer);
                return;
            }
            total += readable;
            buffers.add(buffer);
        }

        private boolean isOverflow() {
            return overflow;
        }

        /**
         * @return copy of the buffered bytes in a single array; releases the buffered chunks
         */
        private byte[] bytes() {
            byte[] bytes = copyBytes(buffers);
            release();
            return bytes;
        }

        private void release() {
            McpToolRegistryFilterFactory.release(buffers);
            buffers.clear();
            total = 0L;
        }

    }

    @Data
    @Validated
    public static class Config {

        private String serviceId;

    }

}
