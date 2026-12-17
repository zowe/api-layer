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
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.zowe.apiml.gateway.mcp.McpMessage;
import org.zowe.apiml.gateway.mcp.McpMessageProperties;
import org.zowe.apiml.message.core.Message;
import org.zowe.apiml.message.yaml.YamlMessageService;
import reactor.core.publisher.Mono;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class McpMethodAllowListFilterFactoryTest {

    private static final String PATH = "/mcpservice/mcp";

    private final YamlMessageService messageService = new YamlMessageService("/gateway-log-messages.yml");

    private GatewayFilter filter(String allowedMethods) {
        return new McpMethodAllowListFilterFactory(
            new McpMessageProperties(McpMessageProperties.DEFAULT_MAX_REQUEST_BODY_SIZE, allowedMethods),
            messageService
        ).apply(new McpMethodAllowListFilterFactory.Config());
    }

    private static MockServerWebExchange postExchange(McpMessage message) {
        MockServerWebExchange exchange =
            MockServerWebExchange.from(MockServerHttpRequest.post(PATH).build());
        if (message != null) {
            exchange.getAttributes().put(McpMessage.EXCHANGE_ATTRIBUTE, message);
        }
        return exchange;
    }

    private static McpMessage request(String method, String rawId) {
        return new McpMessage(McpMessage.Kind.REQUEST, method, rawId, null, null, null);
    }

    private static GatewayFilterChain mockChain() {
        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        when(chain.filter(any())).thenReturn(Mono.empty());
        return chain;
    }

    @Nested
    class WhenMethodIsAllowed {

        @Test
        void givenAllowedRequest_whenFilterRuns_thenForwarded() {
            MockServerWebExchange exchange = postExchange(request("tools/call", "7"));
            GatewayFilterChain chain = mockChain();

            filter("").filter(exchange, chain).block();

            verify(chain).filter(exchange);
            assertNull(exchange.getResponse().getStatusCode());
        }

        @Test
        void givenDefaultList_whenEverySpecClientMethodArrives_thenAllPass() {
            for (String method : McpMessageProperties.DEFAULT_ALLOWED_METHODS) {
                MockServerWebExchange exchange = postExchange(request(method, "1"));
                GatewayFilterChain chain = mockChain();

                filter("").filter(exchange, chain).block();

                verify(chain).filter(exchange);
                assertNull(exchange.getResponse().getStatusCode(), method);
            }
        }

        @Test
        void givenAllowedNotification_whenFilterRuns_thenForwarded() {
            MockServerWebExchange exchange = postExchange(
                new McpMessage(McpMessage.Kind.NOTIFICATION, "notifications/initialized", null, null, null, null));
            GatewayFilterChain chain = mockChain();

            filter("").filter(exchange, chain).block();

            verify(chain).filter(exchange);
            assertNull(exchange.getResponse().getStatusCode());
        }

        @Test
        void givenResponse_whenFilterRuns_thenAlwaysPasses() {
            MockServerWebExchange exchange = postExchange(
                new McpMessage(McpMessage.Kind.RESPONSE, null, "5", null, null, null));
            GatewayFilterChain chain = mockChain();

            filter("tools/list").filter(exchange, chain).block();

            verify(chain).filter(exchange);
            assertNull(exchange.getResponse().getStatusCode());
        }

        @Test
        void givenGetWithoutParsedMessage_whenFilterRuns_thenPasses() {
            MockServerWebExchange exchange =
                MockServerWebExchange.from(MockServerHttpRequest.get(PATH).build());
            GatewayFilterChain chain = mockChain();

            filter("").filter(exchange, chain).block();

            verify(chain).filter(exchange);
            assertNull(exchange.getResponse().getStatusCode());
        }

        @Test
        void givenNarrowedList_whenListedMethodArrives_thenPasses() {
            MockServerWebExchange exchange = postExchange(request("tools/list", "2"));
            GatewayFilterChain chain = mockChain();

            filter("tools/list").filter(exchange, chain).block();

            verify(chain).filter(exchange);
            assertNull(exchange.getResponse().getStatusCode());
        }

    }

    @Nested
    class WhenMethodIsNotAllowed {

        @Test
        void givenNotAllowedRequest_whenFilterRuns_then403MethodNotFoundWithId() {
            MockServerWebExchange exchange = postExchange(request("sampling/createMessage", "\"req-1\""));
            GatewayFilterChain chain = mockChain();

            filter("").filter(exchange, chain).block();

            verify(chain, never()).filter(any());
            assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
            assertEquals(MediaType.APPLICATION_JSON, exchange.getResponse().getHeaders().getContentType());
            assertEquals(
                "{\"jsonrpc\":\"2.0\",\"error\":{\"code\":-32601,\"message\":\"Method not found\"},\"id\":\"req-1\"}",
                exchange.getResponse().getBodyAsString().block());
        }

        @Test
        void givenNotAllowedRequestWithNumberId_whenFilterRuns_thenIdIsEchoedVerbatim() {
            MockServerWebExchange exchange = postExchange(request("tools/unknown", "42"));
            GatewayFilterChain chain = mockChain();

            filter("").filter(exchange, chain).block();

            assertEquals(
                "{\"jsonrpc\":\"2.0\",\"error\":{\"code\":-32601,\"message\":\"Method not found\"},\"id\":42}",
                exchange.getResponse().getBodyAsString().block());
        }

        @Test
        void givenNotAllowedNotification_whenFilterRuns_then403WithEmptyBody() {
            MockServerWebExchange exchange = postExchange(
                new McpMessage(McpMessage.Kind.NOTIFICATION, "notifications/unknown", null, null, null, null));
            GatewayFilterChain chain = mockChain();

            filter("").filter(exchange, chain).block();

            verify(chain, never()).filter(any());
            assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
            assertEquals("", exchange.getResponse().getBodyAsString().block());
            assertNull(exchange.getResponse().getHeaders().getContentType());
        }

        @Test
        void givenNarrowedList_whenNonListedMethodArrives_thenRejected() {
            GatewayFilterChain chain = mockChain();
            MockServerWebExchange toolsCall = postExchange(request("tools/call", "3"));
            MockServerWebExchange initialized = postExchange(
                new McpMessage(McpMessage.Kind.NOTIFICATION, "notifications/initialized", null, null, null, null));

            filter("tools/list").filter(toolsCall, chain).block();
            filter("tools/list").filter(initialized, chain).block();

            verify(chain, never()).filter(any());
            assertEquals(HttpStatus.FORBIDDEN, toolsCall.getResponse().getStatusCode());
            assertEquals(
                "{\"jsonrpc\":\"2.0\",\"error\":{\"code\":-32601,\"message\":\"Method not found\"},\"id\":3}",
                toolsCall.getResponse().getBodyAsString().block());
            assertEquals(HttpStatus.FORBIDDEN, initialized.getResponse().getStatusCode());
            assertEquals("", initialized.getResponse().getBodyAsString().block());
        }

        @Test
        void givenPostWithoutParsedMessage_whenFilterRuns_thenFailClosed() {
            MockServerWebExchange exchange = postExchange(null);
            GatewayFilterChain chain = mockChain();

            filter("").filter(exchange, chain).block();

            verify(chain, never()).filter(any());
            assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
            assertEquals(
                "{\"jsonrpc\":\"2.0\",\"error\":{\"code\":-32601,\"message\":\"Method not found\"},\"id\":null}",
                exchange.getResponse().getBodyAsString().block());
        }

        @Test
        void givenNotAllowedMethod_whenFilterRuns_thenMethodLoggedAtDebugOnlyWithMessageKey() {
            Message message = messageService.createMessage(
                McpMethodAllowListFilterFactory.METHOD_NOT_ALLOWED_KEY, "tools/delete");
            assertEquals("ZWEAG729", message.getMessageTemplate().getNumber());
            assertTrue(message.getConvertedText().contains("tools/delete"), message.getConvertedText());

            LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
            ch.qos.logback.classic.Logger logger = context.getLogger(McpMethodAllowListFilterFactory.class);
            Level previousLevel = logger.getLevel();
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.setContext(context);
            appender.start();
            logger.setLevel(Level.DEBUG);
            logger.addAppender(appender);
            try {
                filter("").filter(postExchange(request("tools/delete", "9")), mockChain()).block();
            } finally {
                logger.detachAppender(appender);
                logger.setLevel(previousLevel);
            }

            List<ILoggingEvent> events = List.copyOf(appender.list);
            assertEquals(1, events.size(), events.toString());
            assertEquals(Level.DEBUG, events.get(0).getLevel());
            assertTrue(events.get(0).getFormattedMessage().contains("ZWEAG729"), events.get(0).getFormattedMessage());
            assertTrue(events.get(0).getFormattedMessage().contains("tools/delete"));
        }

    }

}
