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
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.gateway.mcp.McpMessage;
import org.zowe.apiml.gateway.mcp.McpMessageProperties;
import org.zowe.apiml.gateway.mcp.McpRequestParams;
import org.zowe.apiml.gateway.mcp.McpToolCallArguments;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class McpMessageFilterFactoryTest {

    private static final String PATH = "/mcpservice/mcp";
    private static final String PARSE_ERROR_BODY =
        "{\"jsonrpc\":\"2.0\",\"error\":{\"code\":-32700,\"message\":\"Parse error\"},\"id\":null}";
    private static final String INVALID_REQUEST_BODY =
        "{\"jsonrpc\":\"2.0\",\"error\":{\"code\":-32600,\"message\":\"Invalid Request\"},\"id\":null}";

    private GatewayFilter filter(int maxRequestBodySize) {
        return new McpMessageFilterFactory(
            new McpMessageProperties(maxRequestBodySize, ""),
            new ObjectMapper()
        ).apply(new McpMessageFilterFactory.Config());
    }

    private static GatewayFilterChain chainCapturing(ArgumentCaptor<ServerWebExchange> captor) {
        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        when(chain.filter(captor.capture())).thenReturn(Mono.empty());
        return chain;
    }

    private static byte[] readBody(ServerWebExchange exchange) {
        DataBuffer buffer = DataBufferUtils.join(exchange.getRequest().getBody()).block();
        byte[] bytes = new byte[buffer.readableByteCount()];
        buffer.read(bytes);
        DataBufferUtils.release(buffer);
        return bytes;
    }

    @Nested
    class WhenPostCarriesMessage {

        @Test
        void givenToolsCallRequest_whenFilterRuns_thenBodyForwardedByteIdenticalAndMessageStored() {
            String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"weather\",\"arguments\":{\"city\":\"Zürich ☀\"}}}";
            byte[] expectedBytes = body.getBytes(StandardCharsets.UTF_8);
            AtomicInteger originalBodySubscriptions = new AtomicInteger();
            // Netty request bodies are consumed once by the filter: a second subscription of the
            // original publisher must fail, so the forwarded exchange has to carry the cached body.
            Flux<DataBuffer> consumedOnceBody = Flux.defer(() -> {
                if (originalBodySubscriptions.incrementAndGet() > 1) {
                    return Flux.error(new IllegalStateException("the original request body was subscribed again"));
                }
                return Flux.just(DefaultDataBufferFactory.sharedInstance.wrap(expectedBytes));
            });
            MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post(PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(McpMessage.SESSION_ID_HEADER, "session-1")
                    .header(McpMessage.PROTOCOL_VERSION_HEADER, "2025-11-25")
                    .body(consumedOnceBody)
            );
            ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
            GatewayFilterChain chain = chainCapturing(captor);

            filter(1048576).filter(exchange, chain).block();

            verify(chain, times(1)).filter(any());
            ServerWebExchange forwarded = captor.getValue();
            assertNotSame(exchange.getRequest(), forwarded.getRequest(),
                "the forwarded request must be decorated with the cached body");
            assertEquals(1, originalBodySubscriptions.get(),
                "the original request body must be subscribed exactly once");
            assertArrayEquals(expectedBytes, readBody(forwarded));
            assertEquals(MediaType.APPLICATION_JSON,
                MediaType.parseMediaType(forwarded.getRequest().getHeaders().getFirst(HttpHeaders.CONTENT_TYPE)));
            assertEquals(exchange.getRequest().getHeaders().getContentLength(),
                forwarded.getRequest().getHeaders().getContentLength());

            McpMessage message = forwarded.getAttribute(McpMessage.EXCHANGE_ATTRIBUTE);
            assertEquals(new McpMessage(McpMessage.Kind.REQUEST, "tools/call", "1", "weather", "session-1", "2025-11-25"),
                message);
            assertNull(exchange.getResponse().getStatusCode());
        }

        @Test
        void givenToolsCallRequest_whenFilterRuns_thenArgumentsAreRecordedOnExchange() {
            String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"weather\",\"arguments\":{\"city\":\"Zürich\",\"token\":\"secret\"}}}";
            MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post(PATH).contentType(MediaType.APPLICATION_JSON).body(body));
            ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);

            filter(1048576).filter(exchange, chainCapturing(captor)).block();

            JsonNode arguments = McpToolCallArguments.recorded(captor.getValue());
            assertEquals("Zürich", arguments.get("city").asText());
            assertEquals("secret", arguments.get("token").asText());
        }

        @Test
        void givenToolsCallRequestWithoutArguments_whenFilterRuns_thenNoArgumentsAreRecorded() {
            String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"weather\"}}";
            MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post(PATH).contentType(MediaType.APPLICATION_JSON).body(body));
            ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);

            filter(1048576).filter(exchange, chainCapturing(captor)).block();

            assertNull(McpToolCallArguments.recorded(captor.getValue()));
        }

        @Test
        void givenToolsListRequest_whenFilterRuns_thenNoArgumentsAreRecorded() {
            String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\","
                + "\"params\":{\"arguments\":{\"city\":\"Zürich\"}}}";
            MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post(PATH).contentType(MediaType.APPLICATION_JSON).body(body));
            ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);

            filter(1048576).filter(exchange, chainCapturing(captor)).block();

            assertNull(McpToolCallArguments.recorded(captor.getValue()));
        }

        @Test
        void givenResourcesReadRequest_whenFilterRuns_thenParamsAreRecordedOnExchange() {
            String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"resources/read\","
                + "\"params\":{\"uri\":\"secret://vault\"}}";
            MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post(PATH).contentType(MediaType.APPLICATION_JSON).body(body));
            ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);

            filter(1048576).filter(exchange, chainCapturing(captor)).block();

            JsonNode params = McpRequestParams.recorded(captor.getValue());
            assertEquals("secret://vault", params.get("uri").asText());
            assertNull(McpToolCallArguments.recorded(captor.getValue()));
        }

        @Test
        void givenToolsCallRequest_whenFilterRuns_thenNoParamsAreRecordedOnExchange() {
            String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"weather\",\"arguments\":{\"city\":\"Prague\"}}}";
            MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post(PATH).contentType(MediaType.APPLICATION_JSON).body(body));
            ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);

            filter(1048576).filter(exchange, chainCapturing(captor)).block();

            assertNull(McpRequestParams.recorded(captor.getValue()));
            JsonNode arguments = McpToolCallArguments.recorded(captor.getValue());
            assertEquals("Prague", arguments.get("city").asText());
        }

        @Test
        void givenNotification_whenFilterRuns_thenStoredAsNotificationWithoutSessionHeaders() {
            MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post(PATH).body("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}"));
            ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);

            filter(1048576).filter(exchange, chainCapturing(captor)).block();

            McpMessage message = captor.getValue().getAttribute(McpMessage.EXCHANGE_ATTRIBUTE);
            assertEquals(McpMessage.Kind.NOTIFICATION, message.kind());
            assertEquals("notifications/initialized", message.method());
            assertNull(message.rawId());
            assertNull(message.sessionId());
            assertNull(message.protocolVersion());
        }

        @Test
        void givenResponse_whenFilterRuns_thenStoredAsResponseAndForwarded() {
            String body = "{\"jsonrpc\":\"2.0\",\"id\":\"c-1\",\"result\":{\"tools\":[]}}";
            MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post(PATH).body(body));
            ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);

            filter(1048576).filter(exchange, chainCapturing(captor)).block();

            McpMessage message = captor.getValue().getAttribute(McpMessage.EXCHANGE_ATTRIBUTE);
            assertEquals(McpMessage.Kind.RESPONSE, message.kind());
            assertEquals("\"c-1\"", message.rawId());
            assertArrayEquals(body.getBytes(StandardCharsets.UTF_8), readBody(captor.getValue()));
        }

        @Test
        void givenBodyExactlyAtLimit_whenFilterRuns_thenForwarded() {
            String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}";
            MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post(PATH).body(body));
            ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
            GatewayFilterChain chain = chainCapturing(captor);

            filter(body.length()).filter(exchange, chain).block();

            verify(chain, times(1)).filter(any());
            assertArrayEquals(body.getBytes(StandardCharsets.UTF_8), readBody(captor.getValue()));
        }

    }

    @Nested
    class WhenPostIsRejected {

        @Test
        void givenMalformedJson_whenFilterRuns_then400ParseErrorAndNotForwarded() {
            MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post(PATH).body("{\"jsonrpc\":\"2.0\","));

            assertRejected(exchange, HttpStatus.BAD_REQUEST, PARSE_ERROR_BODY);
        }

        @Test
        void givenEmptyBody_whenFilterRuns_then400ParseErrorAndNotForwarded() {
            MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post(PATH).body(""));

            assertRejected(exchange, HttpStatus.BAD_REQUEST, PARSE_ERROR_BODY);
        }

        @Test
        void givenBatchArray_whenFilterRuns_then400InvalidRequestAndNotForwarded() {
            MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post(PATH).body(
                    "[{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"},"
                        + "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"ping\"}]"));

            assertRejected(exchange, HttpStatus.BAD_REQUEST, INVALID_REQUEST_BODY);
        }

        @Test
        void givenMissingJsonRpc_whenFilterRuns_then400InvalidRequestAndNotForwarded() {
            MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post(PATH).body("{\"id\":1,\"method\":\"ping\"}"));

            assertRejected(exchange, HttpStatus.BAD_REQUEST, INVALID_REQUEST_BODY);
        }

        @Test
        void givenBodyOverLimit_whenFilterRuns_then413AndNotForwarded() {
            String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}";
            MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post(PATH).body(body));
            GatewayFilterChain chain = mockChain();

            filter(10).filter(exchange, chain).block();

            verify(chain, never()).filter(any());
            assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, exchange.getResponse().getStatusCode());
            assertEquals("", exchange.getResponse().getBodyAsString().block());
            assertNull(exchange.getAttribute(McpMessage.EXCHANGE_ATTRIBUTE));
        }

        @Test
        void givenStreamedBodyWithoutContentLengthOverLimit_whenFilterRuns_then413AndNotForwarded() {
            byte[] chunk = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}".getBytes(StandardCharsets.UTF_8);
            MockServerHttpRequest request = MockServerHttpRequest.post(PATH)
                .body(Flux.just(
                    DefaultDataBufferFactory.sharedInstance.wrap(chunk),
                    DefaultDataBufferFactory.sharedInstance.wrap(chunk)
                ));
            MockServerWebExchange exchange = MockServerWebExchange.from(request);
            assertNull(exchange.getRequest().getHeaders().get(HttpHeaders.CONTENT_LENGTH),
                "the streamed body must not carry a content length so that the streamed limit is exercised");

            filter(chunk.length).filter(exchange, mockChain()).block();

            assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, exchange.getResponse().getStatusCode());
            assertEquals("", exchange.getResponse().getBodyAsString().block());
            assertNull(exchange.getAttribute(McpMessage.EXCHANGE_ATTRIBUTE));
        }

        @Test
        void givenDeclaredContentLengthOverLimit_whenFilterRuns_then413WithoutReadingBody() {
            AtomicBoolean bodyRead = new AtomicBoolean();
            MockServerHttpRequest request = MockServerHttpRequest.post(PATH)
                .header(HttpHeaders.CONTENT_LENGTH, "2048")
                .body(Flux.defer(() -> {
                    bodyRead.set(true);
                    return Flux.error(new IllegalStateException("body must not be read"));
                }));
            MockServerWebExchange exchange = MockServerWebExchange.from(request);
            GatewayFilterChain chain = mockChain();

            filter(1024).filter(exchange, chain).block();

            assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, exchange.getResponse().getStatusCode());
            assertEquals("", exchange.getResponse().getBodyAsString().block());
            assertNull(exchange.getAttribute(McpMessage.EXCHANGE_ATTRIBUTE));
            verify(chain, never()).filter(any());
            assertEquals(false, bodyRead.get(), "the body must not be read when the declared length is over the limit");
        }

        private void assertRejected(MockServerWebExchange exchange, HttpStatus status, String responseBody) {
            // the limit fits the request in all cases but the String content-length of the batch
            GatewayFilter filter = filter(1024);
            GatewayFilterChain chain = mockChain();

            filter.filter(exchange, chain).block();

            verify(chain, never()).filter(any());
            assertEquals(status, exchange.getResponse().getStatusCode());
            assertEquals(responseBody, exchange.getResponse().getBodyAsString().block());
            assertNull(exchange.getAttribute(McpMessage.EXCHANGE_ATTRIBUTE));
            if (status == HttpStatus.BAD_REQUEST) {
                assertEquals(MediaType.APPLICATION_JSON, exchange.getResponse().getHeaders().getContentType());
            }
        }

    }

    @Nested
    class WhenMethodIsNotPost {

        @Test
        void givenGet_whenFilterRuns_thenPassThroughWithoutReadingBody() {
            assertPassThroughWithoutReadingBody(HttpMethod.GET);
        }

        @Test
        void givenDelete_whenFilterRuns_thenPassThroughWithoutReadingBody() {
            assertPassThroughWithoutReadingBody(HttpMethod.DELETE);
        }

        @Test
        void givenPut_whenFilterRuns_thenPassThroughUnparsed() {
            assertPassThroughWithoutReadingBody(HttpMethod.PUT);
        }

        private void assertPassThroughWithoutReadingBody(HttpMethod method) {
            AtomicBoolean bodyRead = new AtomicBoolean();
            Flux<DataBuffer> failingBody = Flux.defer(() -> {
                bodyRead.set(true);
                return Flux.<DataBuffer>error(new IllegalStateException("body must not be read"));
            });
            MockServerHttpRequest request = MockServerHttpRequest.method(method, PATH)
                .body(failingBody);
            MockServerWebExchange exchange = MockServerWebExchange.from(request);
            GatewayFilterChain chain = mockChain();

            filter(10).filter(exchange, chain).block();

            verify(chain, times(1)).filter(exchange);
            assertEquals(false, bodyRead.get(), "a non-POST body must not be read");
            assertNull(exchange.getAttribute(McpMessage.EXCHANGE_ATTRIBUTE));
        }

    }

    private static GatewayFilterChain mockChain() {
        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        when(chain.filter(any())).thenReturn(Mono.empty());
        return chain;
    }

}
