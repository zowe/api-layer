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
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.bucket4j.TimeMeter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.gateway.mcp.McpAgentIdentity;
import org.zowe.apiml.gateway.mcp.McpAuditLog;
import org.zowe.apiml.gateway.mcp.McpAuditProperties;
import org.zowe.apiml.gateway.mcp.McpAuthorizationDenials;
import org.zowe.apiml.gateway.mcp.McpAuthorizationProperties;
import org.zowe.apiml.gateway.mcp.McpAuthorizer;
import org.zowe.apiml.gateway.mcp.McpJsonRpc;
import org.zowe.apiml.gateway.mcp.McpLimitRejections;
import org.zowe.apiml.gateway.mcp.McpLimitsProperties;
import org.zowe.apiml.gateway.mcp.McpMessage;
import org.zowe.apiml.gateway.mcp.McpMessageParser;
import org.zowe.apiml.gateway.mcp.McpRequestUserId;
import org.zowe.apiml.gateway.mcp.McpWorkloadLimiter;
import org.zowe.apiml.message.yaml.YamlMessageService;
import org.zowe.apiml.product.opentelemetry.OtelRequestContext;
import org.zowe.apiml.security.common.auth.saf.SafResourceAccessVerifying;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The route filter enforcing the per-tool workload limits of a {@code tools/call} of an
 * MCP-enabled service. The filter runs after the SAF authorization: a denied call never reaches
 * it. Time is driven by a manual meter, so the tests do not wait for a bucket to refill.
 */
class McpLimitsFilterFactoryTest {

    private static final String SERVICE_ID = "mcpservice";
    private static final String TOOL = "weather";
    private static final String OTHER_TOOL = "forecast";
    private static final String USER_ID = "USER1";
    private static final String AGENT_ID = "agent-1";
    private static final String PATH = "/mcpservice/mcp";
    private static final String RESPONSE_BODY = "{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"content\":[]}}";
    private static final String LIMIT_ATTRIBUTE = "zowe.apiml.mcp.limit";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final YamlMessageService messageService = new YamlMessageService("/gateway-log-messages.yml");
    private final ManualTimeMeter timeMeter = new ManualTimeMeter();

    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        logs = new ListAppender<>();
        logs.start();
        loggers().forEach(logger -> logger.addAppender(logs));
    }

    @AfterEach
    void tearDown() {
        loggers().forEach(logger -> logger.detachAppender(logs));
    }

    private static List<Logger> loggers() {
        return List.of(
            (Logger) LoggerFactory.getLogger(McpLimitRejections.class),
            (Logger) LoggerFactory.getLogger(McpAuthorizationDenials.class)
        );
    }

    private McpWorkloadLimiter limiter(boolean enabled, int callsPerMinute, int maxConcurrentCalls) {
        return new McpWorkloadLimiter(
            new McpLimitsProperties(enabled, callsPerMinute, maxConcurrentCalls), messageService, timeMeter);
    }

    private GatewayFilter filter(McpWorkloadLimiter limiter) {
        McpLimitsFilterFactory.Config config = new McpLimitsFilterFactory.Config();
        config.setServiceId(SERVICE_ID);
        return new McpLimitsFilterFactory(limiter, messageService, new McpAuditLog(McpAuditProperties.defaults()))
            .apply(config);
    }

    private static McpMessage toolsCall(String rawId, String toolName) {
        return new McpMessage(McpMessage.Kind.REQUEST, McpMessageParser.METHOD_TOOLS_CALL, rawId, toolName,
            "session-1", null);
    }

    private static McpMessage message(String method, String rawId, String toolName) {
        return new McpMessage(McpMessage.Kind.REQUEST, method, rawId, toolName, "session-1", null);
    }

    private static MockServerWebExchange exchange(McpMessage message, String userId, String agentId) {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.post(PATH)
            .contentType(MediaType.APPLICATION_JSON)
            .body("{\"jsonrpc\":\"2.0\"}"));
        if (message != null) {
            exchange.getAttributes().put(McpMessage.EXCHANGE_ATTRIBUTE, message);
        }
        if (userId != null) {
            McpRequestUserId.recordOn(exchange, userId);
        }
        if (agentId != null) {
            McpAgentIdentity.record(exchange, agentId);
        }
        return exchange;
    }

    private static GatewayFilterChain chain() {
        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        when(chain.filter(any())).thenReturn(Mono.empty());
        return chain;
    }

    private static GatewayFilterChain writing(String body) {
        return exchange -> {
            exchange.getResponse().setStatusCode(HttpStatus.OK);
            exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            return exchange.getResponse().writeWith(Mono.just(exchange.getResponse().bufferFactory().wrap(bytes)));
        };
    }

    private JsonNode responseBody(MockServerWebExchange exchange) {
        try {
            return objectMapper.readTree(exchange.getResponse().getBodyAsString().block());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String limitAttribute(MockServerWebExchange exchange) {
        try {
            JsonNode attributes = objectMapper.readTree(OtelRequestContext.of(exchange).toString());
            return attributes.has(LIMIT_ATTRIBUTE) ? attributes.get(LIMIT_ATTRIBUTE).asText() : null;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private List<String> auditLines() {
        return logs.list.stream()
            .filter(event -> event.getLevel() == Level.INFO)
            .map(ILoggingEvent::getFormattedMessage)
            .toList();
    }

    private void assertRejected(MockServerWebExchange exchange, String expectedLimit, String expectedRetryAfter,
                                String expectedId) {
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, exchange.getResponse().getStatusCode());
        assertEquals(expectedRetryAfter, exchange.getResponse().getHeaders().getFirst(HttpHeaders.RETRY_AFTER));
        JsonNode body = responseBody(exchange);
        assertEquals(McpJsonRpc.VERSION, body.get(McpJsonRpc.FIELD_JSONRPC).asText());
        assertEquals(McpJsonRpc.LIMIT_EXCEEDED_CODE, body.get(McpJsonRpc.FIELD_ERROR).get("code").asInt());
        assertTrue(body.get(McpJsonRpc.FIELD_ERROR).get("message").asText().contains(expectedLimit),
            body.toString());
        assertEquals(expectedId, body.get(McpJsonRpc.FIELD_ID).asText());
    }

    @Test
    void givenAllowedToolsCall_whenLimitIsFree_thenTheRequestIsForwarded() {
        McpWorkloadLimiter limiter = limiter(true, 1, 10);
        MockServerWebExchange exchange = exchange(toolsCall("7", TOOL), USER_ID, AGENT_ID);
        GatewayFilterChain chain = chain();

        filter(limiter).filter(exchange, chain).block();

        verifyForwarded(chain, exchange);
        assertNull(limitAttribute(exchange));
        assertEquals(List.of(), auditLines());
    }

    private static void verifyForwarded(GatewayFilterChain chain, MockServerWebExchange exchange) {
        org.mockito.Mockito.verify(chain).filter(any());
        assertNull(exchange.getResponse().getStatusCode());
        assertNull(exchange.getResponse().getHeaders().getFirst(HttpHeaders.RETRY_AFTER));
    }

    @Test
    void givenExhaustedRateBucket_whenToolsCall_thenRejectedWith429RetryAfterAndAuditLine() {
        McpWorkloadLimiter limiter = limiter(true, 1, 10);
        GatewayFilter filter = filter(limiter);
        filter.filter(exchange(toolsCall("1", TOOL), USER_ID, AGENT_ID), chain()).block();

        MockServerWebExchange rejected = exchange(toolsCall("7", TOOL), USER_ID, AGENT_ID);
        GatewayFilterChain chain = chain();
        filter.filter(rejected, chain).block();

        assertRejected(rejected, "rate", "60", "7");
        assertEquals("rate", limitAttribute(rejected));
        org.mockito.Mockito.verify(chain, org.mockito.Mockito.never()).filter(any());
        List<String> audit = auditLines();
        assertEquals(1, audit.size(), audit.toString());
        assertTrue(audit.get(0).contains(TOOL), audit.toString());
        assertTrue(audit.get(0).contains(SERVICE_ID), audit.toString());
        assertTrue(audit.get(0).contains(USER_ID), audit.toString());
        assertTrue(audit.get(0).contains(AGENT_ID), audit.toString());
        assertTrue(audit.get(0).contains("rate"), audit.toString());
    }

    @Test
    void givenExhaustedRateBucket_whenToolsCallWithoutUserAndAgent_thenAuditLineShowsDash() {
        McpWorkloadLimiter limiter = limiter(true, 1, 10);
        GatewayFilter filter = filter(limiter);
        filter.filter(exchange(toolsCall("1", TOOL), null, null), chain()).block();

        MockServerWebExchange rejected = exchange(toolsCall("7", TOOL), null, null);
        filter.filter(rejected, chain()).block();

        assertRejected(rejected, "rate", "60", "7");
        String audit = auditLines().get(0);
        assertTrue(audit.contains("user '-'"), audit);
        assertTrue(audit.contains("agent id: '-'"), audit);
    }

    @Test
    void givenExhaustedConcurrencySlots_whenToolsCall_thenRejectedWithRetryAfterOne() {
        McpWorkloadLimiter limiter = limiter(true, 10, 1);
        GatewayFilter filter = filter(limiter);
        Sinks.Empty<Void> pending = Sinks.empty();
        Disposable first = filter.filter(exchange(toolsCall("1", TOOL), USER_ID, AGENT_ID),
            request -> pending.asMono()).subscribe();

        MockServerWebExchange rejected = exchange(toolsCall("7", TOOL), USER_ID, AGENT_ID);
        GatewayFilterChain chain = chain();
        filter.filter(rejected, chain).block();

        assertRejected(rejected, "concurrency", "1", "7");
        assertEquals("concurrency", limitAttribute(rejected));
        org.mockito.Mockito.verify(chain, org.mockito.Mockito.never()).filter(any());
        assertTrue(auditLines().get(0).contains("concurrency"), auditLines().toString());
        first.dispose();
    }

    @Test
    void givenSlowResponse_whenItCompletes_thenTheConcurrencySlotIsReleased() {
        McpWorkloadLimiter limiter = limiter(true, 10, 1);
        GatewayFilter filter = filter(limiter);
        Sinks.Empty<Void> pending = Sinks.empty();
        Disposable first = filter.filter(exchange(toolsCall("1", TOOL), USER_ID, AGENT_ID),
            request -> pending.asMono()).subscribe();
        assertRejected(filterAndExchange(filter, limiter), "concurrency", "1", "2");

        pending.tryEmitEmpty();
        first.dispose();

        MockServerWebExchange next = exchange(toolsCall("3", TOOL), USER_ID, AGENT_ID);
        GatewayFilterChain chain = chain();
        filter.filter(next, chain).block();
        verifyForwarded(chain, next);
    }

    private MockServerWebExchange filterAndExchange(GatewayFilter filter, McpWorkloadLimiter limiter) {
        MockServerWebExchange rejected = exchange(toolsCall("2", TOOL), USER_ID, AGENT_ID);
        filter.filter(rejected, chain()).block();
        return rejected;
    }

    @Test
    void givenFailingResponse_whenItErrors_thenTheConcurrencySlotIsReleased() {
        McpWorkloadLimiter limiter = limiter(true, 10, 1);
        GatewayFilter filter = filter(limiter);
        MockServerWebExchange failing = exchange(toolsCall("1", TOOL), USER_ID, AGENT_ID);
        filter.filter(failing, request -> Mono.error(new IllegalStateException("backend failed")))
            .onErrorResume(error -> Mono.empty())
            .block();

        MockServerWebExchange next = exchange(toolsCall("2", TOOL), USER_ID, AGENT_ID);
        GatewayFilterChain chain = chain();
        filter.filter(next, chain).block();

        verifyForwarded(chain, next);
    }

    @Test
    void givenCancelledResponse_whenTheClientGoesAway_thenTheConcurrencySlotIsReleased() {
        McpWorkloadLimiter limiter = limiter(true, 10, 1);
        GatewayFilter filter = filter(limiter);
        Sinks.Empty<Void> pending = Sinks.empty();
        Disposable first = filter.filter(exchange(toolsCall("1", TOOL), USER_ID, AGENT_ID),
            request -> pending.asMono()).subscribe();
        assertRejected(filterAndExchange(filter, limiter), "concurrency", "1", "2");

        first.dispose();

        MockServerWebExchange next = exchange(toolsCall("3", TOOL), USER_ID, AGENT_ID);
        GatewayFilterChain chain = chain();
        filter.filter(next, chain).block();
        verifyForwarded(chain, next);
    }

    @Test
    void givenSseStream_whenItIsStillOpen_thenTheSlotIsHeldUntilTheStreamEnds() {
        McpWorkloadLimiter limiter = limiter(true, 10, 1);
        GatewayFilter filter = filter(limiter);
        Sinks.Many<DataBuffer> stream = Sinks.many().unicast().onBackpressureBuffer();
        GatewayFilterChain sseChain = exchange -> {
            exchange.getResponse().setStatusCode(HttpStatus.OK);
            exchange.getResponse().getHeaders().setContentType(MediaType.TEXT_EVENT_STREAM);
            DataBufferFactory factory = exchange.getResponse().bufferFactory();
            stream.tryEmitNext(factory.wrap("data: {\"jsonrpc\":\"2.0\",\"id\":1}\n\n"
                .getBytes(StandardCharsets.UTF_8)));
            return exchange.getResponse().writeWith(stream.asFlux());
        };
        Disposable first = filter.filter(exchange(toolsCall("1", TOOL), USER_ID, AGENT_ID), sseChain).subscribe();

        assertRejected(filterAndExchange(filter, limiter), "concurrency", "1", "2");

        stream.tryEmitComplete();
        first.dispose();

        MockServerWebExchange next = exchange(toolsCall("3", TOOL), USER_ID, AGENT_ID);
        GatewayFilterChain chain = chain();
        filter.filter(next, chain).block();
        verifyForwarded(chain, next);
    }

    @Test
    void givenSwitchOff_whenToolsCallRepeatedly_thenTheResponseIsByteIdenticalAndNoLimitIsApplied() {
        McpWorkloadLimiter limiter = limiter(false, 1, 1);
        GatewayFilter filter = filter(limiter);

        MockServerWebExchange expected = exchange(toolsCall("7", TOOL), USER_ID, AGENT_ID);
        writing(RESPONSE_BODY).filter(expected).block();

        for (int attempt = 0; attempt < 3; attempt++) {
            MockServerWebExchange exchange = exchange(toolsCall("7", TOOL), USER_ID, AGENT_ID);
            filter.filter(exchange, writing(RESPONSE_BODY)).block();

            assertEquals(HttpStatus.OK, exchange.getResponse().getStatusCode());
            assertArrayEquals(expected.getResponse().getBodyAsString().block().getBytes(StandardCharsets.UTF_8),
                exchange.getResponse().getBodyAsString().block().getBytes(StandardCharsets.UTF_8));
            assertEquals(expected.getResponse().getHeaders().getContentType(),
                exchange.getResponse().getHeaders().getContentType());
            assertNull(exchange.getResponse().getHeaders().getFirst(HttpHeaders.RETRY_AFTER));
            assertNull(limitAttribute(exchange));
        }
        assertEquals(List.of(), auditLines());
    }

    @Test
    void givenNonToolsCallMethods_whenTheRateBucketIsExhausted_thenTheyAreNeverLimited() {
        McpWorkloadLimiter limiter = limiter(true, 1, 1);
        GatewayFilter filter = filter(limiter);
        filter.filter(exchange(toolsCall("1", TOOL), USER_ID, AGENT_ID), writing(RESPONSE_BODY)).block();
        assertRejected(filterAndExchange(filter, limiter), "rate", "60", "2");

        for (String method : List.of(McpMessageParser.METHOD_TOOLS_LIST,
            McpMessageParser.METHOD_RESOURCES_READ, McpMessageParser.METHOD_PROMPTS_GET,
            McpMessageParser.METHOD_COMPLETION_COMPLETE)) {
            MockServerWebExchange exchange = exchange(message(method, "3", null), USER_ID, AGENT_ID);
            GatewayFilterChain chain = writing(RESPONSE_BODY);
            filter.filter(exchange, chain).block();

            assertEquals(HttpStatus.OK, exchange.getResponse().getStatusCode(), method);
            assertEquals(RESPONSE_BODY, exchange.getResponse().getBodyAsString().block(), method);
            assertNull(limitAttribute(exchange), method);
        }
    }

    @Test
    void givenToolsCallOfAnotherTool_whenOneToolIsExhausted_thenTheOtherToolIsNotLimited() {
        McpWorkloadLimiter limiter = limiter(true, 1, 1);
        GatewayFilter filter = filter(limiter);
        filter.filter(exchange(toolsCall("1", TOOL), USER_ID, AGENT_ID), writing(RESPONSE_BODY)).block();

        MockServerWebExchange other = exchange(toolsCall("2", OTHER_TOOL), USER_ID, AGENT_ID);
        GatewayFilterChain chain = writing(RESPONSE_BODY);
        filter.filter(other, chain).block();

        assertEquals(HttpStatus.OK, other.getResponse().getStatusCode());
        assertEquals(RESPONSE_BODY, other.getResponse().getBodyAsString().block());
    }

    @Test
    void givenSafDeniedCall_whenAuthorizationFilterRejects_thenNothingIsConsumed() {
        McpWorkloadLimiter limiter = limiter(true, 2, 2);
        GatewayFilter limitsFilter = filter(limiter);
        SafResourceAccessVerifying saf = mock(SafResourceAccessVerifying.class);
        when(saf.hasSafResourceAccess(any(), any(), any(), any())).thenReturn(false);
        McpAuthorizationFilterFactory.Config config = new McpAuthorizationFilterFactory.Config();
        config.setServiceId(SERVICE_ID);
        GatewayFilter authorizationFilter = new McpAuthorizationFilterFactory(
            new McpAuthorizationProperties(true), new McpAuthorizer(saf, "ZOWE", "APIML."), messageService,
            new McpAuditLog(McpAuditProperties.defaults()))
            .apply(config);

        for (int denied = 0; denied < 3; denied++) {
            MockServerWebExchange exchange = exchange(toolsCall(String.valueOf(denied), TOOL), USER_ID, AGENT_ID);
            authorizationFilter.filter(exchange,
                request -> limitsFilter.filter(request, writing(RESPONSE_BODY))).block();
            assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        }

        when(saf.hasSafResourceAccess(any(), any(), any(), any())).thenReturn(true);
        for (int allowed = 0; allowed < 2; allowed++) {
            MockServerWebExchange exchange = exchange(toolsCall("9", TOOL), USER_ID, AGENT_ID);
            authorizationFilter.filter(exchange,
                request -> limitsFilter.filter(request, writing(RESPONSE_BODY))).block();
            assertEquals(HttpStatus.OK, exchange.getResponse().getStatusCode(),
                "A SAF denied call must not consume a rate token or a concurrency slot");
        }
    }

    @Test
    void givenFailedAuthentication_whenMcpAuthFailureWillAnswer_thenTheCallIsNotLimited() {
        McpWorkloadLimiter limiter = limiter(true, 1, 1);
        GatewayFilter filter = filter(limiter);
        MockServerWebExchange exchange = exchange(toolsCall("7", TOOL), USER_ID, AGENT_ID);
        exchange.getResponse().getHeaders().set(ApimlConstants.AUTH_FAIL_HEADER, "failed");
        GatewayFilterChain chain = chain();
        filter.filter(exchange, chain).block();

        org.mockito.Mockito.verify(chain).filter(any());
        assertNull(limitAttribute(exchange));

        MockServerWebExchange next = exchange(toolsCall("8", TOOL), USER_ID, AGENT_ID);
        filter.filter(next, writing(RESPONSE_BODY)).block();
        MockServerWebExchange rejected = exchange(toolsCall("9", TOOL), USER_ID, AGENT_ID);
        filter.filter(rejected, writing(RESPONSE_BODY)).block();
        assertRejected(rejected, "rate", "60", "9");
    }

    @Test
    void givenNotificationToolsCall_whenTheRateBucketIsExhausted_thenRejectedWithoutABody() {
        McpWorkloadLimiter limiter = limiter(true, 1, 10);
        GatewayFilter filter = filter(limiter);
        filter.filter(exchange(toolsCall("1", TOOL), USER_ID, AGENT_ID), chain()).block();

        McpMessage notification = new McpMessage(McpMessage.Kind.NOTIFICATION, McpMessageParser.METHOD_TOOLS_CALL,
            null, TOOL, "session-1", null);
        MockServerWebExchange rejected = exchange(notification, USER_ID, AGENT_ID);
        filter.filter(rejected, chain()).block();

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, rejected.getResponse().getStatusCode());
        assertEquals("60", rejected.getResponse().getHeaders().getFirst(HttpHeaders.RETRY_AFTER));
        assertEquals("", rejected.getResponse().getBodyAsString().block());
        assertEquals("rate", limitAttribute(rejected));
    }

    @Test
    void givenRefilledBucket_whenTheWindowPasses_thenTheNextCallIsForwarded() {
        McpWorkloadLimiter limiter = limiter(true, 1, 10);
        GatewayFilter filter = filter(limiter);
        filter.filter(exchange(toolsCall("1", TOOL), USER_ID, AGENT_ID), writing(RESPONSE_BODY)).block();
        assertRejected(filterAndExchange(filter, limiter), "rate", "60", "2");

        timeMeter.advance(Duration.ofSeconds(60));

        MockServerWebExchange next = exchange(toolsCall("3", TOOL), USER_ID, AGENT_ID);
        filter.filter(next, writing(RESPONSE_BODY)).block();
        assertEquals(HttpStatus.OK, next.getResponse().getStatusCode());
        assertEquals(RESPONSE_BODY, next.getResponse().getBodyAsString().block());
    }

    @Test
    void givenToolsCallWithoutToolName_whenLimitsAreOn_thenTheCallIsNotLimited() {
        McpWorkloadLimiter limiter = limiter(true, 1, 1);
        GatewayFilter filter = filter(limiter);
        MockServerWebExchange exchange = exchange(toolsCall("7", " "), USER_ID, AGENT_ID);
        GatewayFilterChain chain = chain();

        filter.filter(exchange, chain).block();

        verifyForwarded(chain, exchange);
        MockServerWebExchange next = exchange(toolsCall("8", TOOL), USER_ID, AGENT_ID);
        filter.filter(next, writing(RESPONSE_BODY)).block();
        assertEquals(HttpStatus.OK, next.getResponse().getStatusCode(),
            "The unnamed call must not have consumed the token of the tool");
    }

    private static final class ManualTimeMeter implements TimeMeter {

        private long nanos;

        @Override
        public long currentTimeNanos() {
            return nanos;
        }

        @Override
        public boolean isWallClockBased() {
            return false;
        }

        private void advance(Duration duration) {
            nanos += duration.toNanos();
        }

    }

}
