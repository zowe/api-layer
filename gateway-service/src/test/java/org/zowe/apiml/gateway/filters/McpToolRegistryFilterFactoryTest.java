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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpResponse;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.gateway.mcp.McpAuthorizationProperties;
import org.zowe.apiml.gateway.mcp.McpPolicyTestSupport;
import org.zowe.apiml.gateway.mcp.McpAuthorizer;
import org.zowe.apiml.gateway.mcp.McpMessage;
import org.zowe.apiml.gateway.mcp.McpMessageParser;
import org.zowe.apiml.gateway.mcp.McpPinningProperties;
import org.zowe.apiml.gateway.mcp.McpResponseProperties;
import org.zowe.apiml.gateway.mcp.McpTool;
import org.zowe.apiml.gateway.mcp.McpToolPinning;
import org.zowe.apiml.gateway.mcp.McpToolRegistry;
import org.zowe.apiml.message.yaml.YamlMessageService;
import org.zowe.apiml.security.common.auth.saf.SafResourceAccessVerifying;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class McpToolRegistryFilterFactoryTest {

    private static final String PATH = "/mcpservice/mcp";
    private static final String TOOLS_BODY = "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"tools\":["
        + "{\"name\":\"weather\",\"title\":\"Weather\",\"description\":\"Forecast\","
        + "\"inputSchema\":{\"type\":\"object\",\"properties\":{\"city\":{\"type\":\"string\"}}}}]}}";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final McpToolRegistry registry = new McpToolRegistry(objectMapper);

    private JsonNode readTree(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private GatewayFilter filter(int maxResponseBodySize) {
        McpToolRegistryFilterFactory.Config config = new McpToolRegistryFilterFactory.Config();
        config.setServiceId("Service1");
        return new McpToolRegistryFilterFactory(
            registry,
            new McpResponseProperties(maxResponseBodySize),
            objectMapper,
            new YamlMessageService("/gateway-log-messages.yml"),
            new McpAuthorizationProperties(false),
            new McpAuthorizer(mock(SafResourceAccessVerifying.class), "ZOWE", "APIML."),
            new McpToolPinning(McpPinningProperties.defaults(), registry, objectMapper,
                new YamlMessageService("/gateway-log-messages.yml")),
            McpPolicyTestSupport.disabled(new YamlMessageService("/gateway-log-messages.yml"))
        ).apply(config);
    }

    private static McpMessage toolsList(String id, String cursor) {
        return new McpMessage(McpMessage.Kind.REQUEST, McpMessageParser.METHOD_TOOLS_LIST, id, null,
            "session-1", "2025-11-25", cursor);
    }

    private static MockServerWebExchange exchange(McpMessage message) {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.post(PATH).build());
        if (message != null) {
            exchange.getAttributes().put(McpMessage.EXCHANGE_ATTRIBUTE, message);
        }
        return exchange;
    }

    private static GatewayFilterChain writeResponse(HttpStatus status, MediaType contentType, String body) {
        return exchange -> {
            exchange.getResponse().setStatusCode(status);
            exchange.getResponse().getHeaders().setContentType(contentType);
            return exchange.getResponse().writeWith(Mono.just(
                exchange.getResponse().bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8))));
        };
    }

    private static String responseBody(MockServerWebExchange exchange) {
        return ((MockServerHttpResponse) exchange.getResponse()).getBodyAsString().block();
    }

    @Nested
    class WhenToolsListResponseIsRelayed {

        @Test
        void givenJsonToolsListResponse_whenFilterRuns_thenRegistryIsUpdatedAndBodyRelayedUnchanged() {
            MockServerWebExchange exchange = exchange(toolsList("1", null));

            filter(1048576).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, TOOLS_BODY))
                .block();

            assertEquals(TOOLS_BODY, responseBody(exchange));
            Map<String, McpTool> tools = registry.getTools("service1");
            assertEquals(1, tools.size());
            McpTool tool = tools.get("weather");
            assertEquals("Weather", tool.title());
            assertEquals("Forecast", tool.description());
            assertNotNull(tool.lastSeen());
            assertEquals(64, tool.inputSchemaHash().length());
        }

        @Test
        void givenSseToolsListResponse_whenFilterRuns_thenRegistryIsUpdatedAndBodyRelayedUnchanged() {
            String body = "event: message\ndata: " + TOOLS_BODY + "\n\n";
            MockServerWebExchange exchange = exchange(toolsList("1", null));

            filter(1048576).filter(exchange, writeResponse(HttpStatus.OK, MediaType.TEXT_EVENT_STREAM, body))
                .block();

            assertEquals(body, responseBody(exchange));
            assertTrue(registry.getTools("service1").containsKey("weather"));
        }

        @Test
        void givenPaginatedToolsListResponses_whenFilterRuns_thenPagesAreMergedByCursor() {
            String firstPage = "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"tools\":["
                + "{\"name\":\"alpha\",\"inputSchema\":{\"type\":\"object\"}}],\"nextCursor\":\"c1\"}}";
            String secondPage = "{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"tools\":["
                + "{\"name\":\"beta\",\"inputSchema\":{\"type\":\"object\"}}]}}";

            filter(1048576)
                .filter(exchange(toolsList("1", null)),
                    writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, firstPage))
                .block();
            filter(1048576)
                .filter(exchange(toolsList("2", "c1")),
                    writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, secondPage))
                .block();

            Map<String, McpTool> tools = registry.getTools("service1");
            assertEquals(2, tools.size());
            assertTrue(tools.containsKey("alpha"));
            assertTrue(tools.containsKey("beta"));
        }

        @Test
        void givenErrorResponse_whenFilterRuns_thenRegistryIsUnchangedAndBodyRelayed() {
            registry.recordPage("service1", null, readTree("{\"tools\":[{\"name\":\"kept\","
                + "\"inputSchema\":{\"type\":\"object\"}}]}"));
            String errorBody = "{\"jsonrpc\":\"2.0\",\"id\":1,\"error\":{\"code\":-32603,\"message\":\"boom\"}}";
            MockServerWebExchange exchange = exchange(toolsList("1", null));

            filter(1048576).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, errorBody))
                .block();

            assertEquals(errorBody, responseBody(exchange));
            Map<String, McpTool> tools = registry.getTools("service1");
            assertEquals(1, tools.size());
            assertTrue(tools.containsKey("kept"));
        }

        @Test
        void givenErrorStatus_whenFilterRuns_thenResponseIsNotInspected() {
            String errorBody = "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"tools\":[{\"name\":\"weather\"}]}}";
            MockServerWebExchange exchange = exchange(toolsList("1", null));

            filter(1048576)
                .filter(exchange, writeResponse(HttpStatus.UNAUTHORIZED, MediaType.APPLICATION_JSON, errorBody))
                .block();

            assertEquals(errorBody, responseBody(exchange));
            assertTrue(registry.getTools("service1").isEmpty());
        }

        @Test
        void givenResponseOverCap_whenFilterRuns_thenBodyIsRelayedUnchangedWithWarning() {
            LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
            ch.qos.logback.classic.Logger logger = context.getLogger(McpToolRegistryFilterFactory.class);
            Level previousLevel = logger.getLevel();
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.setContext(context);
            appender.start();
            logger.setLevel(Level.WARN);
            logger.addAppender(appender);
            MockServerWebExchange exchange = exchange(toolsList("1", null));
            try {
                filter(64).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, TOOLS_BODY))
                    .block();
            } finally {
                logger.detachAppender(appender);
                logger.setLevel(previousLevel);
            }

            assertEquals(TOOLS_BODY, responseBody(exchange));
            assertTrue(registry.getTools("service1").isEmpty());
            List<ILoggingEvent> warnings = appender.list.stream()
                .filter(event -> event.getLevel() == Level.WARN)
                .toList();
            assertEquals(1, warnings.size(), appender.list.toString());
            assertTrue(warnings.get(0).getFormattedMessage().contains("exceeds"),
                warnings.get(0).getFormattedMessage());
        }

    }

    @Nested
    class WhenResponseIsNotInspected {

        @Test
        void givenToolsCallStreamingResponse_whenFilterRuns_thenFirstChunkReachesClientBeforeUpstreamCompletes() {
            MockServerWebExchange exchange = exchange(new McpMessage(
                McpMessage.Kind.REQUEST, McpMessageParser.METHOD_TOOLS_CALL, "1", "weather", null, null));
            MockServerHttpResponse response = (MockServerHttpResponse) exchange.getResponse();
            List<String> received = Collections.synchronizedList(new ArrayList<>());
            Sinks.Empty<Void> allowSecondChunk = Sinks.empty();
            response.setWriteHandler(body -> Flux.from(body)
                .doOnNext(buffer -> {
                    byte[] bytes = new byte[buffer.readableByteCount()];
                    buffer.read(bytes);
                    DataBufferUtils.release(buffer);
                    received.add(new String(bytes, StandardCharsets.UTF_8));
                    if (received.size() == 1) {
                        allowSecondChunk.tryEmitEmpty();
                    }
                })
                .then());
            DefaultDataBufferFactory factory = DefaultDataBufferFactory.sharedInstance;
            String firstChunk = "data: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\",\"params\":{\"progress\":1}}\n\n";
            String secondChunk = "data: {\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"content\":[]}}\n\n";
            Flux<DataBuffer> upstream = Flux.concat(
                Mono.just(factory.wrap(firstChunk.getBytes(StandardCharsets.UTF_8))),
                Mono.from(allowSecondChunk.asMono()).thenMany(
                    Mono.just(factory.wrap(secondChunk.getBytes(StandardCharsets.UTF_8))))
            );
            GatewayFilterChain chain = ex -> {
                ex.getResponse().setStatusCode(HttpStatus.OK);
                ex.getResponse().getHeaders().setContentType(MediaType.TEXT_EVENT_STREAM);
                return ex.getResponse().writeWith(upstream);
            };

            filter(1048576).filter(exchange, chain).block(Duration.ofSeconds(5));

            assertEquals(2, received.size());
            assertEquals(firstChunk, received.get(0));
            assertEquals(secondChunk, received.get(1));
            assertTrue(registry.getTools("service1").isEmpty());
        }

        @Test
        void givenRequestWithoutParsedMessage_whenFilterRuns_thenChainReceivesUnchangedExchange() {
            MockServerWebExchange exchange = exchange(null);
            String body = "data: {\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"tools\":[]}}\n\n";
            AtomicReference<ServerWebExchange> forwarded = new AtomicReference<>();

            filter(64).filter(exchange, chainExchange -> {
                forwarded.set(chainExchange);
                chainExchange.getResponse().setStatusCode(HttpStatus.OK);
                chainExchange.getResponse().getHeaders().setContentType(MediaType.TEXT_EVENT_STREAM);
                return chainExchange.getResponse().writeWith(Mono.just(
                    chainExchange.getResponse().bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8))));
            }).block();

            // the response decorator is always installed before the Gateway writes the response,
            // so that the response can be inspected; the request is relayed unchanged and the
            // response of a request without a parsed tools/list message passes through untouched
            assertSame(exchange.getRequest(), forwarded.get().getRequest());
            assertNotNull(((MockServerWebExchange) exchange).getResponse());
            assertEquals(body, responseBody(exchange));
            assertTrue(registry.getTools("service1").isEmpty());
        }

        @Test
        void givenToolsListRequestWithoutRegistryServiceId_whenFilterRuns_thenChainReceivesUnchangedExchange() {
            McpToolRegistryFilterFactory.Config config = new McpToolRegistryFilterFactory.Config();
            MockServerWebExchange exchange = exchange(toolsList("1", null));
            AtomicReference<ServerWebExchange> forwarded = new AtomicReference<>();

            new McpToolRegistryFilterFactory(registry, new McpResponseProperties(64), objectMapper,
                new YamlMessageService("/gateway-log-messages.yml"),
                new McpAuthorizationProperties(false),
                new McpAuthorizer(mock(SafResourceAccessVerifying.class), "ZOWE", "APIML."),
                new McpToolPinning(McpPinningProperties.defaults(), registry, objectMapper,
                    new YamlMessageService("/gateway-log-messages.yml")),
                McpPolicyTestSupport.disabled(new YamlMessageService("/gateway-log-messages.yml"))).apply(config)
                .filter(exchange, chainExchange -> {
                    forwarded.set(chainExchange);
                    return chainExchange.getResponse().setComplete();
                }).block();

            assertSame(exchange, forwarded.get());
            assertFalse(registry.getTools("service1").containsKey("weather"));
        }

    }

}
