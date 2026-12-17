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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.core.Authentication;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.gateway.mcp.McpAgentIdentity;
import org.zowe.apiml.gateway.mcp.McpAuthorizer;
import org.zowe.apiml.gateway.mcp.McpAuthorizationProperties;
import org.zowe.apiml.gateway.mcp.McpMessage;
import org.zowe.apiml.gateway.mcp.McpMessageParser;
import org.zowe.apiml.gateway.mcp.McpRequestUserId;
import org.zowe.apiml.message.yaml.YamlMessageService;
import org.zowe.apiml.product.opentelemetry.OtelRequestContext;
import org.zowe.apiml.security.common.auth.saf.SafResourceAccessDummy;
import org.zowe.apiml.security.common.auth.saf.SafResourceAccessVerifying;
import org.zowe.apiml.security.common.auth.saf.UnsupportedResourceClassException;
import reactor.core.publisher.Mono;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class McpAuthorizationFilterFactoryTest {

    private static final String SERVICE_ID = "mcpservice";
    private static final String TOOL = "weather";
    private static final String USER_ID = "USER1";
    private static final String AGENT_ID = "agent-1";
    private static final String PATH = "/mcpservice/mcp";
    private static final String PROFILE = "APIML.MCP.MCPSERVICE.WEATHER";
    private static final String DECISION_ATTRIBUTE = "zowe.apiml.mcp.authorization.decision";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final YamlMessageService messageService = new YamlMessageService("/gateway-log-messages.yml");

    private SafResourceAccessVerifying safResourceAccessVerifying;

    @BeforeEach
    void setUp() {
        safResourceAccessVerifying = mock(SafResourceAccessVerifying.class);
    }

    private McpAuthorizationFilterFactory factory(boolean enabled) {
        return new McpAuthorizationFilterFactory(
            new McpAuthorizationProperties(enabled),
            new McpAuthorizer(safResourceAccessVerifying, "ZOWE", "APIML."),
            messageService
        );
    }

    private GatewayFilter filter(boolean enabled, String serviceId) {
        McpAuthorizationFilterFactory.Config config = new McpAuthorizationFilterFactory.Config();
        config.setServiceId(serviceId);
        return factory(enabled).apply(config);
    }

    private static McpMessage request(String method, String rawId, String toolName) {
        return new McpMessage(McpMessage.Kind.REQUEST, method, rawId, toolName, null, null);
    }

    private static McpMessage toolsCall(String rawId, String toolName) {
        return request(McpMessageParser.METHOD_TOOLS_CALL, rawId, toolName);
    }

    private static MockServerWebExchange exchange(McpMessage message, String userId, String agentId) {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.post(PATH)
            .contentType(MediaType.APPLICATION_JSON)
            .body("{}"));
        if (message != null) {
            exchange.getAttributes().put(McpMessage.EXCHANGE_ATTRIBUTE, message);
        }
        if (userId != null) {
            McpRequestUserId.record(exchange, userId);
        }
        if (agentId != null) {
            McpAgentIdentity.record(exchange, agentId);
        }
        return exchange;
    }

    private static GatewayFilterChain mockChain() {
        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        when(chain.filter(any())).thenReturn(Mono.empty());
        return chain;
    }

    private JsonNode decisionAttributes(MockServerWebExchange exchange) {
        try {
            return objectMapper.readTree(OtelRequestContext.of(exchange).toString());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String decision(MockServerWebExchange exchange) {
        JsonNode attributes = decisionAttributes(exchange);
        assertTrue(attributes.has(DECISION_ATTRIBUTE), attributes.toString());
        return attributes.get(DECISION_ATTRIBUTE).asText();
    }

    private JsonNode responseBody(MockServerWebExchange exchange) {
        try {
            return objectMapper.readTree(exchange.getResponse().getBodyAsString().block());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private List<ILoggingEvent> runAndCaptureInfoLogs(MockServerWebExchange exchange) {
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        ch.qos.logback.classic.Logger logger = context.getLogger(McpAuthorizationFilterFactory.class);
        Level previousLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.setContext(context);
        appender.start();
        logger.setLevel(Level.INFO);
        logger.addAppender(appender);
        try {
            filter(true, SERVICE_ID).filter(exchange, mockChain()).block();
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previousLevel);
        }
        return appender.list.stream().filter(event -> event.getLevel() == Level.INFO).toList();
    }

    @Test
    void givenAllowedToolCall_whenFilterRuns_thenForwardedUnchanged() {
        when(safResourceAccessVerifying.hasSafResourceAccess(any(), eq("ZOWE"), eq(PROFILE), eq("READ")))
            .thenReturn(true);
        MockServerWebExchange exchange = exchange(toolsCall("\"req-1\"", TOOL), USER_ID, AGENT_ID);
        GatewayFilterChain chain = mockChain();

        filter(true, SERVICE_ID).filter(exchange, chain).block();

        verify(chain).filter(exchange);
        verify(safResourceAccessVerifying).hasSafResourceAccess(any(), eq("ZOWE"), eq(PROFILE), eq("READ"));
        org.mockito.ArgumentCaptor<Authentication> authentication =
            org.mockito.ArgumentCaptor.forClass(Authentication.class);
        verify(safResourceAccessVerifying).hasSafResourceAccess(authentication.capture(), eq("ZOWE"), eq(PROFILE), eq("READ"));
        assertEquals(USER_ID, authentication.getValue().getName());
        assertNull(exchange.getResponse().getStatusCode());
        assertEquals("allowed", decision(exchange));
    }

    @Test
    void givenDeniedToolCall_whenFilterRuns_then403JsonRpcErrorAndNotForwarded() {
        when(safResourceAccessVerifying.hasSafResourceAccess(any(), any(), any(), any())).thenReturn(false);
        MockServerWebExchange exchange = exchange(toolsCall("\"req-1\"", TOOL), USER_ID, AGENT_ID);
        GatewayFilterChain chain = mockChain();

        filter(true, SERVICE_ID).filter(exchange, chain).block();

        verify(chain, never()).filter(any());
        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        assertEquals(MediaType.APPLICATION_JSON, exchange.getResponse().getHeaders().getContentType());
        assertEquals(
            "{\"jsonrpc\":\"2.0\",\"error\":{\"code\":-32003,\"message\":\"Access to tool 'weather' is denied\"},\"id\":\"req-1\"}",
            exchange.getResponse().getBodyAsString().block());
        assertEquals("denied", decision(exchange));
    }

    @Test
    void givenDeniedToolCall_whenFilterRuns_thenOneInfoAuditLineWithMessageKey() {
        when(safResourceAccessVerifying.hasSafResourceAccess(any(), any(), any(), any())).thenReturn(false);
        MockServerWebExchange exchange = exchange(toolsCall("\"req-1\"", TOOL), USER_ID, AGENT_ID);

        List<ILoggingEvent> events = runAndCaptureInfoLogs(exchange);

        assertEquals(1, events.size(), events.toString());
        String message = events.get(0).getFormattedMessage();
        assertTrue(message.contains("ZWEAG731"), message);
        assertTrue(message.contains("tool 'weather'"), message);
        assertTrue(message.contains("service 'mcpservice'"), message);
        assertTrue(message.contains("user 'USER1'"), message);
        assertTrue(message.contains("agent id: 'agent-1'"), message);
    }

    @Test
    void givenDeniedToolCallWithoutAgentId_whenFilterRuns_thenAuditLineIsLogged() {
        when(safResourceAccessVerifying.hasSafResourceAccess(any(), any(), any(), any())).thenReturn(false);
        MockServerWebExchange exchange = exchange(toolsCall("42", TOOL), USER_ID, null);

        List<ILoggingEvent> events = runAndCaptureInfoLogs(exchange);

        assertEquals(1, events.size(), events.toString());
        String message = events.get(0).getFormattedMessage();
        assertTrue(message.contains("ZWEAG731"), message);
        assertTrue(message.contains("service 'mcpservice'"), message);
        assertTrue(message.contains("user 'USER1'"), message);
        assertTrue(message.contains("agent id: ''"), message);
        assertEquals(42, responseBody(exchange).get("id").asInt());
    }

    @Test
    void givenDeniedToolCallWithQuotedToolName_whenFilterRuns_thenErrorBodyIsValidJson() {
        when(safResourceAccessVerifying.hasSafResourceAccess(any(), any(), any(), any())).thenReturn(false);
        MockServerWebExchange exchange = exchange(toolsCall("\"req-1\"", "we\"ird\\tool"), USER_ID, AGENT_ID);

        filter(true, SERVICE_ID).filter(exchange, mockChain()).block();

        JsonNode body = responseBody(exchange);
        assertEquals(-32003, body.get("error").get("code").asInt());
        assertEquals("Access to tool 'we\"ird\\tool' is denied", body.get("error").get("message").asText());
        assertEquals("req-1", body.get("id").asText());
    }

    @Test
    void givenDeniedToolsCallNotification_whenFilterRuns_then403WithEmptyBody() {
        when(safResourceAccessVerifying.hasSafResourceAccess(any(), any(), any(), any())).thenReturn(false);
        MockServerWebExchange exchange = exchange(
            new McpMessage(McpMessage.Kind.NOTIFICATION, McpMessageParser.METHOD_TOOLS_CALL, null, TOOL, null, null),
            USER_ID, AGENT_ID);
        GatewayFilterChain chain = mockChain();

        filter(true, SERVICE_ID).filter(exchange, chain).block();

        verify(chain, never()).filter(any());
        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        assertEquals("", exchange.getResponse().getBodyAsString().block());
        assertEquals("denied", decision(exchange));
    }

    @Test
    void givenFailedAuthentication_whenToolsCallRuns_thenForwardedToAuthFailureWithoutSafCall() {
        MockServerWebExchange exchange = exchange(toolsCall("\"req-1\"", TOOL), USER_ID, AGENT_ID);
        exchange.getResponse().getHeaders().add(ApimlConstants.AUTH_FAIL_HEADER, "failed");
        GatewayFilterChain chain = mockChain();

        filter(true, SERVICE_ID).filter(exchange, chain).block();

        verify(chain).filter(exchange);
        verifyNoInteractions(safResourceAccessVerifying);
        assertNull(exchange.getResponse().getStatusCode());
        assertEquals("not_evaluated", decision(exchange));
    }

    @Test
    void givenSwitchOff_whenToolsCallRuns_thenForwardedWithoutSafCall() {
        MockServerWebExchange exchange = exchange(toolsCall("\"req-1\"", TOOL), USER_ID, AGENT_ID);
        GatewayFilterChain chain = mockChain();

        filter(false, SERVICE_ID).filter(exchange, chain).block();

        verify(chain).filter(exchange);
        verifyNoInteractions(safResourceAccessVerifying);
        assertNull(exchange.getResponse().getStatusCode());
        assertEquals("not_evaluated", decision(exchange));
    }

    @Test
    void givenSwitchOff_whenAnonymousToolsCallRuns_thenForwardedWithoutSafCall() {
        MockServerWebExchange exchange = exchange(toolsCall("\"req-1\"", TOOL), null, null);
        GatewayFilterChain chain = mockChain();

        filter(false, SERVICE_ID).filter(exchange, chain).block();

        verify(chain).filter(exchange);
        verifyNoInteractions(safResourceAccessVerifying);
        assertEquals("not_evaluated", decision(exchange));
    }

    @Test
    void givenMethodsOtherThanToolsCall_whenFilterRuns_thenNeverAuthorized() {
        List<String> methods = List.of(
            "initialize", "ping", McpMessageParser.METHOD_TOOLS_LIST,
            "resources/list", "resources/read", "resources/subscribe", "resources/unsubscribe",
            "resources/templates/list", "prompts/list", "prompts/get", "completion/complete",
            "logging/setLevel", "tasks/get", "tasks/list", "tasks/result", "tasks/cancel"
        );
        for (String method : methods) {
            MockServerWebExchange exchange = exchange(request(method, "\"req-1\"", null), USER_ID, AGENT_ID);
            GatewayFilterChain chain = mockChain();

            filter(true, SERVICE_ID).filter(exchange, chain).block();

            verify(chain).filter(exchange);
            assertNull(exchange.getResponse().getStatusCode(), method);
            assertEquals("not_evaluated", decision(exchange), method);
        }
        verifyNoInteractions(safResourceAccessVerifying);
    }

    @Test
    void givenNotificationOfOtherMethod_whenFilterRuns_thenNeverAuthorized() {
        MockServerWebExchange exchange = exchange(
            new McpMessage(McpMessage.Kind.NOTIFICATION, "notifications/initialized", null, null, null, null),
            USER_ID, AGENT_ID);
        GatewayFilterChain chain = mockChain();

        filter(true, SERVICE_ID).filter(exchange, chain).block();

        verify(chain).filter(exchange);
        verifyNoInteractions(safResourceAccessVerifying);
        assertEquals("not_evaluated", decision(exchange));
    }

    @Test
    void givenResponseMessage_whenFilterRuns_thenNeverAuthorized() {
        MockServerWebExchange exchange = exchange(
            new McpMessage(McpMessage.Kind.RESPONSE, null, "7", null, null, null), USER_ID, AGENT_ID);
        GatewayFilterChain chain = mockChain();

        filter(true, SERVICE_ID).filter(exchange, chain).block();

        verify(chain).filter(exchange);
        verifyNoInteractions(safResourceAccessVerifying);
        assertEquals("not_evaluated", decision(exchange));
    }

    @Test
    void givenRequestWithoutParsedMessage_whenFilterRuns_thenForwardedWithoutDecision() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
            MockServerHttpRequest.get(PATH).build());
        GatewayFilterChain chain = mockChain();

        filter(true, SERVICE_ID).filter(exchange, chain).block();

        verify(chain).filter(exchange);
        verifyNoInteractions(safResourceAccessVerifying);
        assertNull(exchange.getAttributes().get(OtelRequestContext.OTEL_CONTEXT),
            "a request without a parsed MCP message must not get an authorization decision attribute");
    }

    @Test
    void givenMissingUserId_whenFilterRuns_then403DeniedWithoutSafCall() {
        MockServerWebExchange exchange = exchange(toolsCall("\"req-1\"", TOOL), null, AGENT_ID);
        GatewayFilterChain chain = mockChain();

        filter(true, SERVICE_ID).filter(exchange, chain).block();

        verify(chain, never()).filter(any());
        verifyNoInteractions(safResourceAccessVerifying);
        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        assertEquals("Access to tool 'weather' is denied", responseBody(exchange).get("error").get("message").asText());
        assertEquals("denied", decision(exchange));
    }

    @Test
    void givenBlankUserId_whenFilterRuns_then403DeniedWithoutSafCall() {
        MockServerWebExchange exchange = exchange(toolsCall("\"req-1\"", TOOL), "  ", AGENT_ID);
        GatewayFilterChain chain = mockChain();

        filter(true, SERVICE_ID).filter(exchange, chain).block();

        verify(chain, never()).filter(any());
        verifyNoInteractions(safResourceAccessVerifying);
        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        assertEquals("denied", decision(exchange));
    }

    @Test
    void givenToolCallWithoutToolName_whenFilterRuns_then403DeniedWithoutSafCall() {
        MockServerWebExchange exchange = exchange(toolsCall("\"req-1\"", null), USER_ID, AGENT_ID);
        GatewayFilterChain chain = mockChain();

        filter(true, SERVICE_ID).filter(exchange, chain).block();

        verify(chain, never()).filter(any());
        verifyNoInteractions(safResourceAccessVerifying);
        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        assertEquals(
            "{\"jsonrpc\":\"2.0\",\"error\":{\"code\":-32003,\"message\":\"Access to tool '' is denied\"},\"id\":\"req-1\"}",
            exchange.getResponse().getBodyAsString().block());
        assertEquals("denied", decision(exchange));
    }

    @Test
    void givenMissingServiceId_whenFilterRuns_then403DeniedWithoutSafCall() {
        MockServerWebExchange exchange = exchange(toolsCall("\"req-1\"", TOOL), USER_ID, AGENT_ID);
        GatewayFilterChain chain = mockChain();

        filter(true, null).filter(exchange, chain).block();

        verify(chain, never()).filter(any());
        verifyNoInteractions(safResourceAccessVerifying);
        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        assertEquals("denied", decision(exchange));
    }

    @Test
    void givenTooLongToolName_whenFilterRuns_then403DeniedWithoutSafCall() {
        MockServerWebExchange exchange = exchange(toolsCall("\"req-1\"", "a".repeat(233)), USER_ID, AGENT_ID);
        GatewayFilterChain chain = mockChain();

        filter(true, SERVICE_ID).filter(exchange, chain).block();

        verify(chain, never()).filter(any());
        verifyNoInteractions(safResourceAccessVerifying);
        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        assertEquals("denied", decision(exchange));
    }

    @Test
    void givenSafException_whenFilterRuns_then403Denied() {
        when(safResourceAccessVerifying.hasSafResourceAccess(any(), any(), any(), any()))
            .thenThrow(new RuntimeException("SAF failure"));
        MockServerWebExchange exchange = exchange(toolsCall("\"req-1\"", TOOL), USER_ID, AGENT_ID);
        GatewayFilterChain chain = mockChain();

        filter(true, SERVICE_ID).filter(exchange, chain).block();

        verify(chain, never()).filter(any());
        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        assertEquals("Access to tool 'weather' is denied", responseBody(exchange).get("error").get("message").asText());
        assertEquals("denied", decision(exchange));
    }

    @Test
    void givenUnsupportedResourceClass_whenFilterRuns_then403Denied() {
        when(safResourceAccessVerifying.hasSafResourceAccess(any(), any(), any(), any()))
            .thenThrow(new UnsupportedResourceClassException("ZOWE", "unsupported"));
        MockServerWebExchange exchange = exchange(toolsCall("\"req-1\"", TOOL), USER_ID, AGENT_ID);
        GatewayFilterChain chain = mockChain();

        filter(true, SERVICE_ID).filter(exchange, chain).block();

        verify(chain, never()).filter(any());
        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        assertEquals("denied", decision(exchange));
    }

    @Test
    void givenDummyProvider_whenToolsCallRuns_thenListedUserIsForwardedAndUnlistedUserDenied() throws Exception {
        McpAuthorizationFilterFactory factory = new McpAuthorizationFilterFactory(
            new McpAuthorizationProperties(true),
            new McpAuthorizer(new SafResourceAccessDummy(), "ZOWE", "APIML."),
            messageService
        );
        McpAuthorizationFilterFactory.Config config = new McpAuthorizationFilterFactory.Config();
        config.setServiceId(SERVICE_ID);

        MockServerWebExchange allowed = exchange(toolsCall("\"req-1\"", TOOL), "USER1", AGENT_ID);
        GatewayFilterChain allowedChain = mockChain();
        factory.apply(config).filter(allowed, allowedChain).block();

        verify(allowedChain).filter(allowed);
        assertNull(allowed.getResponse().getStatusCode());
        assertEquals("allowed", decision(allowed));

        MockServerWebExchange denied = exchange(toolsCall("\"req-2\"", TOOL), "USER2", AGENT_ID);
        GatewayFilterChain deniedChain = mockChain();
        factory.apply(config).filter(denied, deniedChain).block();

        verify(deniedChain, never()).filter(any());
        assertEquals(HttpStatus.FORBIDDEN, denied.getResponse().getStatusCode());
        assertEquals("denied", decision(denied));
    }

}
