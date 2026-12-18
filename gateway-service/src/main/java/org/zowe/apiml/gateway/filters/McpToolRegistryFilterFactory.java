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
import org.springframework.core.io.buffer.DataBuffers;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponseDecorator;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.gateway.mcp.McpAgentIdentity;
import org.zowe.apiml.gateway.mcp.McpAuthorizationProperties;
import org.zowe.apiml.gateway.mcp.McpAuthorizer;
import org.zowe.apiml.gateway.mcp.McpJsonRpc;
import org.zowe.apiml.gateway.mcp.McpMessage;
import org.zowe.apiml.gateway.mcp.McpMessageParser;
import org.zowe.apiml.gateway.mcp.McpPolicyEnforcement;
import org.zowe.apiml.gateway.mcp.McpRequestUserId;
import org.zowe.apiml.mcp.McpResponseDecoder;
import org.zowe.apiml.gateway.mcp.McpResponseListFilter;
import org.zowe.apiml.gateway.mcp.McpResponseProperties;
import org.zowe.apiml.gateway.mcp.McpSafProfile;
import org.zowe.apiml.gateway.mcp.McpToolPinning;
import org.zowe.apiml.gateway.mcp.McpToolRegistry;
import org.zowe.apiml.message.core.MessageService;
import reactor.core.publisher.BaseSubscriber;
import reactor.core.publisher.Flux;
import reactor.core.publisher.FluxSink;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Route filter of MCP-enabled services: inspects the list responses of the service
 * ({@code tools/list}, {@code resources/list} and {@code prompts/list}).
 * <p>
 * Every successful response with a JSON or Server-Sent Events content type to a
 * {@code tools/list} request is buffered and its tools are recorded in the
 * {@link McpToolRegistry} from the unfiltered list. When
 * {@code apiml.mcp.authorization.enabled} is off, the response is relayed byte-for-byte; a
 * {@code resources/list} or {@code prompts/list} response is then not even buffered.
 * <p>
 * When {@code apiml.mcp.authorization.enabled} is on, every target the caller would be denied by
 * the {@link McpAuthorizer} is removed from the list before the response reaches the client: the
 * tools of {@code result.tools} (denied by tool name), the resources of
 * {@code result.resources} (denied by {@code uri}) and the prompts of {@code result.prompts}
 * (denied by {@code name}); {@code nextCursor} and all other fields and Server-Sent Events are
 * kept. The SAF access decision is computed once per target per response. When
 * {@code apiml.mcp.policy.enabled} is on, a tool the embedded policy engine hides from a tool
 * list (decision G6 of #5108) is removed from {@code result.tools} of a {@code tools/list}
 * response as well; a resource or prompt list is never filtered by the policy. A successful
 * response the Gateway cannot decode (or one larger than {@code apiml.mcp.maxResponseBodySize})
 * is never relayed unfiltered: it is replaced by the JSON-RPC error
 * {@value McpJsonRpc#INTERNAL_ERROR_CODE} (fail closed, the content type of the response is
 * kept) and a warning is logged.
 * <p>
 * Every other response (for example the streamed Server-Sent Events response of a
 * {@code tools/call}, an error status, or a response to another request) is relayed as a stream
 * without being inspected or buffered.
 * <p>
 * The response is decorated by a filter ordered before
 * {@link NettyWriteResponseFilter#WRITE_RESPONSE_FILTER_ORDER} because the Gateway writes the
 * response body through the exchange present at that filter, so a decorator installed later in
 * the chain would not see the body. The decision whether the response belongs to a list request
 * is therefore taken when the response is written, from the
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
     * Message key of the warning logged when a list response cannot be decoded and the request is
     * answered with a JSON-RPC error instead (fail closed).
     */
    public static final String RESPONSE_NOT_DECODED_KEY = "org.zowe.apiml.gateway.mcp.responseNotDecoded";

    /**
     * Field of a {@code resources/list} result carrying the array of resources.
     */
    static final String FIELD_RESOURCES = "resources";

    /**
     * Field of a {@code prompts/list} result carrying the array of prompts.
     */
    static final String FIELD_PROMPTS = "prompts";

    /**
     * Field of a resource entry carrying its URI.
     */
    static final String FIELD_URI = "uri";

    private final McpToolRegistry registry;
    private final McpResponseProperties properties;
    private final McpAuthorizationProperties authorizationProperties;
    private final McpAuthorizer authorizer;
    private final McpToolPinning pinning;
    private final McpPolicyEnforcement policy;
    private final MessageService messageService;
    private final McpResponseDecoder decoder;

    public McpToolRegistryFilterFactory(
        McpToolRegistry registry,
        McpResponseProperties properties,
        ObjectMapper objectMapper,
        MessageService messageService,
        McpAuthorizationProperties authorizationProperties,
        McpAuthorizer authorizer,
        McpToolPinning pinning,
        McpPolicyEnforcement policy
    ) {
        super(Config.class);
        this.registry = registry;
        this.properties = properties;
        this.authorizationProperties = authorizationProperties;
        this.authorizer = authorizer;
        this.pinning = pinning;
        this.policy = policy;
        this.messageService = messageService;
        this.decoder = new McpResponseDecoder(objectMapper);
    }

    @Override
    public GatewayFilter apply(Config config) {
        String serviceId = (config == null) ? null : config.getServiceId();
        if (StringUtils.isBlank(serviceId)) {
            return (exchange, chain) -> chain.filter(exchange);
        }
        return new InspectingFilter(serviceId, authorizationProperties.isEnabled(), pinning.isEnforce(),
            policy.isEnabled());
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
        private final boolean authorizeTargets;
        private final boolean pinEnforce;
        private final boolean policyEnabled;

        private InspectingFilter(
            String serviceId,
            boolean authorizeTargets,
            boolean pinEnforce,
            boolean policyEnabled
        ) {
            this.serviceId = serviceId;
            this.authorizeTargets = authorizeTargets;
            this.pinEnforce = pinEnforce;
            this.policyEnabled = policyEnabled;
        }

        @Override
        public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
            ServerHttpResponseDecorator decorator = new InspectingResponseDecorator(
                exchange, serviceId, authorizeTargets, pinEnforce, policyEnabled);
            return chain.filter(exchange.mutate().response(decorator).build());
        }

        @Override
        public int getOrder() {
            return NettyWriteResponseFilter.WRITE_RESPONSE_FILTER_ORDER - 1;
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
            DataBuffers.release(buffer);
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
        private final boolean authorizeTargets;
        private final boolean pinEnforce;
        private final boolean policyEnabled;

        private InspectingResponseDecorator(
            ServerWebExchange exchange,
            String serviceId,
            boolean authorizeTargets,
            boolean pinEnforce,
            boolean policyEnabled
        ) {
            super(exchange.getResponse());
            this.exchange = exchange;
            this.serviceId = serviceId;
            this.authorizeTargets = authorizeTargets;
            this.pinEnforce = pinEnforce;
            this.policyEnabled = policyEnabled;
        }

        /**
         * @return {@code true} when the entries of the list response of the kind must be removed
         *     from the response: the target authorization is on, the embedded policy engine is on
         *     and the list is a tools list, or the pinning of the tool definitions is enforced
         *     and the list is a tools list
         */
        private boolean filters(ListedKind kind) {
            return authorizeTargets
                || (((policyEnabled || pinEnforce) && (kind == ListedKind.TOOLS)));
        }

        /**
         * @return the list request of the exchange ({@code tools/list}, {@code resources/list}
         *     or {@code prompts/list}), {@code null} when the response belongs to another
         *     request and must be relayed unchanged
         */
        private McpMessage listMessage() {
            McpMessage message = exchange.getAttribute(McpMessage.EXCHANGE_ATTRIBUTE);
            if ((message == null) || !message.isRequest()
                || (ListedKind.ofMethod(message.method()) == null)) {
                return null;
            }
            return message;
        }

        @Override
        public Mono<Void> writeWith(org.reactivestreams.Publisher<? extends DataBuffer> body) {
            McpMessage message = listMessage();
            if (message == null) {
                return super.writeWith(body);
            }
            ListedKind kind = ListedKind.ofMethod(message.method());
            if (!shouldInspect(kind)) {
                if (!mustFailClosed(kind)) {
                    return super.writeWith(body);
                }
                prepareRewrite();
                return super.writeWith(discardAndFailClosed(message, body));
            }
            if (filters(kind)) {
                prepareRewrite();
            }
            return super.writeWith(inspect(message, kind, body));
        }

        @Override
        public Mono<Void> writeAndFlushWith(
            org.reactivestreams.Publisher<? extends org.reactivestreams.Publisher<? extends DataBuffer>> body
        ) {
            McpMessage message = listMessage();
            if (message == null) {
                return super.writeAndFlushWith(body);
            }
            ListedKind kind = ListedKind.ofMethod(message.method());
            if (!shouldInspect(kind)) {
                if (!mustFailClosed(kind)) {
                    return super.writeAndFlushWith(body);
                }
                prepareRewrite();
                return super.writeWith(discardAndFailClosed(message, Flux.from(body).concatMap(Flux::from)));
            }
            if (filters(kind)) {
                prepareRewrite();
            }
            return super.writeWith(inspect(message, kind, Flux.from(body).concatMap(Flux::from)));
        }

        /**
         * @return {@code true} when the response is a successful JSON or Server-Sent Events
         *     response the Gateway must buffer: a tools list is always inspected (it is recorded
         *     in the registry), a resources or prompts list only when the authorization is on
         */
        private boolean shouldInspect(ListedKind kind) {
            if (!isSuccessful() || !(kind.recorded() || filters(kind))) {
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
        private boolean mustFailClosed(ListedKind kind) {
            return filters(kind) && isSuccessful();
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
                .doOnNext(DataBuffers::release)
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

        private Flux<DataBuffer> inspect(
            McpMessage message,
            ListedKind kind,
            org.reactivestreams.Publisher<? extends DataBuffer> body
        ) {
            return filters(kind) ? inspectAndFilter(message, kind, body) : inspectAndRecord(message, body);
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
                RecordingSubscriber subscriber =
                    new RecordingSubscriber(sink, message, contentType, limit, bufferFactory);
                sink.onRequest(subscriber::requestMore);
                sink.onCancel(subscriber::cancelUpstream);
                body.subscribe(subscriber);
            });
        }

        /**
         * Buffers the chunks of a response up to the configured cap while forwarding the first
         * chunk that would exceed it, the already buffered chunks and every further chunk.
         */
        private final class RecordingSubscriber extends BaseSubscriber<DataBuffer> {

            private final FluxSink<DataBuffer> sink;
            private final McpMessage message;
            private final MediaType contentType;
            private final int limit;
            private final DataBufferFactory bufferFactory;
            private final List<DataBuffer> buffered = new ArrayList<>();
            private final AtomicReference<Subscription> upstream = new AtomicReference<>();
            private long total;
            private boolean overflow;

            private RecordingSubscriber(
                FluxSink<DataBuffer> sink,
                McpMessage message,
                MediaType contentType,
                int limit,
                DataBufferFactory bufferFactory
            ) {
                this.sink = sink;
                this.message = message;
                this.contentType = contentType;
                this.limit = limit;
                this.bufferFactory = bufferFactory;
            }

            private void requestMore(long requested) {
                Subscription subscription = upstream.get();
                if (subscription != null) {
                    subscription.request(requested);
                }
            }

            private void cancelUpstream() {
                Subscription subscription = upstream.get();
                if (subscription != null) {
                    subscription.cancel();
                }
                release(buffered);
                buffered.clear();
            }

            /**
             * Marks the response as not inspectable and relays it unchanged.
             */
            private void warnNotInspected() {
                log.warn(messageService.createMessage(RESPONSE_NOT_INSPECTED_KEY, serviceId, String.valueOf(limit))
                    .mapToLogMessage());
            }

            /**
             * Records the tools of the fully buffered response in the registry.
             */
            private void recordTools(byte[] bytes) {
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
                    if (result.isObject() && registry.recordPage(serviceId, message.cursor(), result)) {
                        pinning.evaluate(serviceId, registry.getTools(serviceId));
                    }
                } catch (RuntimeException e) {
                    log.debug("MCP tools/list response of service '{}' could not be recorded", serviceId, e);
                }
            }

            @Override
            protected void hookOnSubscribe(Subscription subscription) {
                upstream.set(subscription);
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            protected void hookOnNext(DataBuffer buffer) {
                if (overflow) {
                    sink.next(buffer);
                    return;
                }
                int readable = buffer.readableByteCount();
                if (total + readable > limit) {
                    overflow = true;
                    warnNotInspected();
                    passThroughBuffered();
                    sink.next(buffer);
                    return;
                }
                total += readable;
                buffered.add(buffer);
            }

            @Override
            protected void hookOnComplete() {
                if (!overflow) {
                    byte[] bytes = copyBytes(buffered);
                    release(buffered);
                    buffered.clear();
                    recordTools(bytes);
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

            private void passThroughBuffered() {
                for (DataBuffer held : buffered) {
                    sink.next(held);
                }
                buffered.clear();
            }

        }

        /**
         * Buffers the response up to the configured cap and replaces it by the filtered response
         * (or by the fail-closed JSON-RPC error). The body is always fully buffered before the
         * first byte is emitted, so a response the Gateway cannot decode never reaches the client.
         */
        private Flux<DataBuffer> inspectAndFilter(
            McpMessage message,
            ListedKind kind,
            org.reactivestreams.Publisher<? extends DataBuffer> body
        ) {
            int limit = properties.getMaxResponseBodySize();
            DataBufferFactory bufferFactory = getDelegate().bufferFactory();
            MediaType contentType = getHeaders().getContentType();
            return Flux.defer(() -> {
                BufferedBody buffered = new BufferedBody(limit);
                return Flux.from(body)
                    .doOnNext(buffered::add)
                    .then(Mono.fromCallable(() -> filterResponse(message, kind, buffered, contentType))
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
         * targets out of the response relayed to the client.
         *
         * @return bytes of the response to relay: the original bytes when nothing was removed, the
         *     rewritten response document, or the fail-closed JSON-RPC error
         */
        private byte[] filterResponse(
            McpMessage message,
            ListedKind kind,
            BufferedBody buffered,
            MediaType contentType
        ) {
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
                if (kind.recorded() && !response.has(McpJsonRpc.FIELD_ERROR)
                    && (result != null) && result.isObject()
                    && registry.recordPage(serviceId, message.cursor(), result)) {
                    // the registry always sees the unfiltered tools list
                    pinning.evaluate(serviceId, registry.getTools(serviceId));
                }
                String userId = McpRequestUserId.recorded(exchange);
                McpResponseListFilter.Outcome outcome = McpResponseListFilter.filter(
                    response, kind.listField(), kind.nameField(),
                    name -> allowed(kind, name, userId));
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

        /**
         * @return {@code true} when the caller may see the target: it is allowed by the SAF
         *     authorization (when on), a tool is not hidden by the embedded policy engine (when
         *     on) and, for a tool, its definition is pinned (when the pinning is enforced)
         */
        private boolean allowed(ListedKind kind, String name, String userId) {
            if (authorizeTargets && !authorizer.isAllowed(serviceId, kind.safKind(), name, userId)) {
                return false;
            }
            if ((kind == ListedKind.TOOLS) && policyEnabled
                && policy.isHidden(serviceId, name, userId, McpAgentIdentity.recorded(exchange))) {
                return false;
            }
            return !(pinEnforce && (kind == ListedKind.TOOLS)) || pinning.isPinned(serviceId, name);
        }

    }

    /**
     * Kinds of MCP list responses the Gateway inspects. Only a tools list is recorded in the
     * {@link McpToolRegistry}; a resources list is filtered by {@code uri} and a prompts list by
     * {@code name}, both without being recorded.
     */
    private enum ListedKind {

        TOOLS(McpMessageParser.METHOD_TOOLS_LIST, McpToolRegistry.FIELD_TOOLS, McpToolRegistry.FIELD_NAME,
            McpSafProfile.Kind.TOOL, true),
        RESOURCES(McpMessageParser.METHOD_RESOURCES_LIST, FIELD_RESOURCES, FIELD_URI,
            McpSafProfile.Kind.RESOURCE, false),
        PROMPTS(McpMessageParser.METHOD_PROMPTS_LIST, FIELD_PROMPTS, McpToolRegistry.FIELD_NAME,
            McpSafProfile.Kind.PROMPT, false);

        private final String method;
        private final String listField;
        private final String nameField;
        private final McpSafProfile.Kind safKind;
        private final boolean recorded;

        ListedKind(
            String method,
            String listField,
            String nameField,
            McpSafProfile.Kind safKind,
            boolean recorded
        ) {
            this.method = method;
            this.listField = listField;
            this.nameField = nameField;
            this.safKind = safKind;
            this.recorded = recorded;
        }

        /**
         * @param method JSON-RPC method of a request
         * @return kind of the list response to that request, {@code null} for any other method
         */
        static ListedKind ofMethod(String method) {
            for (ListedKind kind : values()) {
                if (kind.method.equals(method)) {
                    return kind;
                }
            }
            return null;
        }

        private String listField() {
            return listField;
        }

        private String nameField() {
            return nameField;
        }

        private McpSafProfile.Kind safKind() {
            return safKind;
        }

        private boolean recorded() {
            return recorded;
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
                DataBuffers.release(buffer);
                return;
            }
            int readable = buffer.readableByteCount();
            if (total + readable > limit) {
                overflow = true;
                release();
                DataBuffers.release(buffer);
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
