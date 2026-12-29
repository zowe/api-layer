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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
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
import org.zowe.apiml.gateway.mcp.McpLimitRejections;
import org.zowe.apiml.gateway.mcp.McpLimitsProperties;
import org.zowe.apiml.gateway.mcp.McpMessage;
import org.zowe.apiml.gateway.mcp.McpMessageParser;
import org.zowe.apiml.gateway.mcp.McpPinningProperties;
import org.zowe.apiml.gateway.mcp.McpRequestUserId;
import org.zowe.apiml.gateway.mcp.McpToolCallArguments;
import org.zowe.apiml.gateway.mcp.McpToolPinning;
import org.zowe.apiml.gateway.mcp.McpToolRegistry;
import org.zowe.apiml.gateway.mcp.McpWorkloadLimiter;
import org.zowe.apiml.message.yaml.YamlMessageService;
import org.zowe.apiml.security.common.auth.saf.SafResourceAccessVerifying;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The audit line of the MCP {@code tools/call} requests on the MCP routes (decision G3 of #5108):
 * exactly one INFO line on the dedicated logger {@value McpAuditLog#LOGGER_NAME} for an allowed
 * call and for each denial of SAF, pinning and the workload limits, the redacted arguments, and no
 * line at all — with the denial lines of the controls unchanged — when
 * {@code apiml.mcp.audit.arguments.enabled} is false.
 */
class McpToolCallAuditTest {

    private static final String SERVICE_ID = "mcpservice";
    private static final String TOOL = "weather";
    private static final String USER_ID = "USER1";
    private static final String AGENT_ID = "agent-1";
    private static final String PATH = "/mcpservice/mcp";
    private static final String JWT = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ1c2VyMSJ9.c2lnbmF0dXJlLXNlY3JldA";
    private static final String ARGUMENTS = "{\"city\":\"Prague\",\"password\":\"marker-password\","
        + "\"nested\":{\"api_key\":\"marker-key\"},\"note\":\"" + JWT + "\"}";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final YamlMessageService messageService = new YamlMessageService("/gateway-log-messages.yml");
    private final McpToolRegistry registry = new McpToolRegistry(objectMapper);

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
            (Logger) LoggerFactory.getLogger(McpAuditLog.LOGGER_NAME),
            (Logger) LoggerFactory.getLogger(McpAuthorizationDenials.class),
            (Logger) LoggerFactory.getLogger(McpLimitRejections.class),
            (Logger) LoggerFactory.getLogger(McpToolPinning.class)
        );
    }

    private static McpAuditLog audit(boolean enabled) {
        return new McpAuditLog(new McpAuditProperties(enabled, McpAuditProperties.DEFAULT_REDACT_KEYS,
            McpAuditProperties.DEFAULT_MAX_VALUE_LENGTH, McpAuditProperties.DEFAULT_MAX_LENGTH));
    }

    private static McpMessage toolsCall(String rawId) {
        return new McpMessage(McpMessage.Kind.REQUEST, McpMessageParser.METHOD_TOOLS_CALL, rawId, TOOL,
            "session-1", null);
    }

    private static JsonNode json(String text) {
        try {
            return new ObjectMapper().readTree(text);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static MockServerWebExchange exchange(McpMessage message, String arguments) {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.post(PATH)
            .contentType(MediaType.APPLICATION_JSON)
            .body("{\"jsonrpc\":\"2.0\"}"));
        if (message != null) {
            exchange.getAttributes().put(McpMessage.EXCHANGE_ATTRIBUTE, message);
        }
        McpRequestUserId.recordOn(exchange, USER_ID);
        McpAgentIdentity.record(exchange, AGENT_ID);
        if (arguments != null) {
            exchange.getAttributes().put(McpToolCallArguments.EXCHANGE_ATTRIBUTE, json(arguments));
        }
        return exchange;
    }

    private List<ILoggingEvent> auditEvents() {
        return logs.list.stream()
            .filter(event -> McpAuditLog.LOGGER_NAME.equals(event.getLoggerName()))
            .toList();
    }

    private List<String> auditLines() {
        return auditEvents().stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private List<String> controlLines() {
        return logs.list.stream()
            .filter(event -> !McpAuditLog.LOGGER_NAME.equals(event.getLoggerName()))
            .map(ILoggingEvent::getFormattedMessage)
            .toList();
    }

    private McpAuditFilterFactory auditFilter(McpAuditLog auditLog) {
        McpAuditFilterFactory.Config config = new McpAuditFilterFactory.Config();
        config.setServiceId(SERVICE_ID);
        return new McpAuditFilterFactory(auditLog, messageService);
    }

    private McpAuthorizationFilterFactory authorizationFilter(McpAuditLog auditLog, boolean safAllows) {
        SafResourceAccessVerifying saf = mock(SafResourceAccessVerifying.class);
        when(saf.hasSafResourceAccess(any(), any(), any(), any())).thenReturn(safAllows);
        return new McpAuthorizationFilterFactory(new McpAuthorizationProperties(true),
            new McpAuthorizer(saf, "ZOWE", "APIML."), messageService, auditLog);
    }

    private McpAuditFilterFactory.Config auditConfig() {
        McpAuditFilterFactory.Config config = new McpAuditFilterFactory.Config();
        config.setServiceId(SERVICE_ID);
        return config;
    }

    private McpPinningFilterFactory.Config pinningConfig() {
        McpPinningFilterFactory.Config config = new McpPinningFilterFactory.Config();
        config.setServiceId(SERVICE_ID);
        return config;
    }

    private McpLimitsFilterFactory.Config limitsConfig() {
        McpLimitsFilterFactory.Config config = new McpLimitsFilterFactory.Config();
        config.setServiceId(SERVICE_ID);
        return config;
    }

    private McpAuthorizationFilterFactory.Config authorizationConfig() {
        McpAuthorizationFilterFactory.Config config = new McpAuthorizationFilterFactory.Config();
        config.setServiceId(SERVICE_ID);
        return config;
    }

    /**
     * Runs the chain of the controls of an MCP route in the order of {@code RouteLocator}:
     * SAF authorization, pinning, workload limits and the audit filter.
     *
     * @return number of requests forwarded to the service
     */
    private int runChain(McpAuditLog auditLog, boolean safAllows, McpToolPinning pinning, McpWorkloadLimiter limiter,
                         MockServerWebExchange exchange) {
        GatewayFilter authorization = authorizationFilter(auditLog, safAllows).apply(authorizationConfig());
        GatewayFilter pinningFilter = new McpPinningFilterFactory(pinning, messageService, auditLog)
            .apply(pinningConfig());
        GatewayFilter limits = new McpLimitsFilterFactory(limiter, messageService, auditLog).apply(limitsConfig());
        GatewayFilter audit = auditFilter(auditLog).apply(auditConfig());
        AtomicInteger forwarded = new AtomicInteger();
        GatewayFilterChain tail = request -> {
            forwarded.incrementAndGet();
            return Mono.empty();
        };

        authorization.filter(exchange, afterAuthorization -> pinningFilter.filter(afterAuthorization,
            afterPinning -> limits.filter(afterPinning,
                afterLimits -> audit.filter(afterLimits, tail)))).block();
        return forwarded.get();
    }

    private McpToolPinning pinning(String mode) {
        return new McpToolPinning(new McpPinningProperties(mode, null, false), registry, objectMapper, messageService);
    }

    private McpWorkloadLimiter limiter(boolean enabled, int callsPerMinute) {
        return new McpWorkloadLimiter(new McpLimitsProperties(enabled, callsPerMinute, 10), messageService);
    }

    @Test
    void givenPinStatusesAndLimits_whenReasonsAreBuilt_thenTheyNameTheControl() {
        assertEquals("pinning:changed", McpAuditLog.pinningReason(McpToolPinning.PinStatus.CHANGED));
        assertEquals("pinning:unpinned", McpAuditLog.pinningReason(McpToolPinning.PinStatus.UNPINNED));
        assertEquals("pinning:never_listed", McpAuditLog.pinningReason(McpToolPinning.PinStatus.NEVER_LISTED));
        assertEquals("pinning:-", McpAuditLog.pinningReason(null));
        assertEquals("limit:rate", McpAuditLog.limitReason(McpWorkloadLimiter.LIMIT_RATE));
        assertEquals("limit:concurrency", McpAuditLog.limitReason(McpWorkloadLimiter.LIMIT_CONCURRENCY));
        assertEquals("limit:-", McpAuditLog.limitReason(null));
    }

    @Test
    void givenToolsCallAllowed_whenAuditEnabled_thenOneInfoLineOnTheAuditLoggerCarriesTheRedactedArguments() {
        MockServerWebExchange exchange = exchange(toolsCall("7"), ARGUMENTS);
        AtomicInteger forwarded = new AtomicInteger();

        auditFilter(audit(true)).apply(auditConfig()).filter(exchange, request -> {
            forwarded.incrementAndGet();
            return Mono.empty();
        }).block();

        assertEquals(1, forwarded.get());
        assertEquals(1, auditEvents().size(), auditLines().toString());
        ILoggingEvent event = auditEvents().get(0);
        assertEquals(Level.INFO, event.getLevel());
        assertEquals(McpAuditLog.LOGGER_NAME, event.getLoggerName());
        String line = event.getFormattedMessage();
        assertTrue(line.contains("ZWEAG740"), line);
        assertTrue(line.contains("tool '" + TOOL + "'"), line);
        assertTrue(line.contains("service '" + SERVICE_ID + "'"), line);
        assertTrue(line.contains("user '" + USER_ID + "'"), line);
        assertTrue(line.contains("agent id: '" + AGENT_ID + "'"), line);
        assertTrue(line.contains("decision 'allowed'"), line);
        assertTrue(line.contains("reason '-'"), line);
        assertTrue(line.contains("\"city\":\"Prague\""), line);
        assertTrue(line.contains("\"password\":\"***\""), line);
        assertTrue(line.contains("\"api_key\":\"***\""), line);
        assertTrue(line.contains("\"note\":\"***\""), line);
        assertFalse(line.contains("marker-"), line);
        assertFalse(line.contains(JWT), line);
    }

    @Test
    void givenToolsCallWithoutArguments_whenAuditEnabled_thenTheLineCarriesOnlyTheTypeMissing() {
        auditFilter(audit(true)).apply(auditConfig())
            .filter(exchange(toolsCall("7"), null), request -> Mono.empty()).block();

        assertEquals(1, auditLines().size(), auditLines().toString());
        assertTrue(auditLines().get(0).contains("arguments: {\"type\":\"missing\"}"), auditLines().get(0));
    }

    @Test
    void givenToolsCallWithArgumentsNotAnObject_whenAuditEnabled_thenTheLineCarriesOnlyTheType() {
        auditFilter(audit(true)).apply(auditConfig())
            .filter(exchange(toolsCall("7"), "[\"marker-array\"]"), request -> Mono.empty()).block();

        assertEquals(1, auditLines().size(), auditLines().toString());
        String line = auditLines().get(0);
        assertTrue(line.contains("arguments: {\"type\":\"array\"}"), line);
        assertFalse(line.contains("marker-array"), line);
    }

    @Test
    void givenToolsCallAllowed_whenAuditDisabled_thenNoAuditLineIsWritten() {
        AtomicInteger forwarded = new AtomicInteger();

        auditFilter(audit(false)).apply(auditConfig()).filter(exchange(toolsCall("7"), ARGUMENTS), request -> {
            forwarded.incrementAndGet();
            return Mono.empty();
        }).block();

        assertEquals(1, forwarded.get(), "the request must be forwarded unchanged");
        assertTrue(logs.list.isEmpty(), logs.list.toString());
    }

    @Test
    void givenMethodOtherThanToolsCall_whenAuditEnabled_thenNoAuditLineIsWritten() {
        McpMessage toolsList = new McpMessage(McpMessage.Kind.REQUEST, McpMessageParser.METHOD_TOOLS_LIST,
            "7", null, "session-1", null);

        auditFilter(audit(true)).apply(auditConfig())
            .filter(exchange(toolsList, ARGUMENTS), request -> Mono.empty()).block();

        assertTrue(logs.list.isEmpty(), logs.list.toString());
    }

    @Test
    void givenFailedAuthentication_whenAuditEnabled_thenNoAuditLineIsWritten() {
        MockServerWebExchange exchange = exchange(toolsCall("7"), ARGUMENTS);
        exchange.getResponse().getHeaders().set(ApimlConstants.AUTH_FAIL_HEADER, "true");

        auditFilter(audit(true)).apply(auditConfig()).filter(exchange, request -> Mono.empty()).block();

        assertTrue(logs.list.isEmpty(), logs.list.toString());
    }

    @Test
    void givenToolsCallAllowedByEveryControl_whenAuditEnabled_thenExactlyOneAuditLineIsWritten() {
        MockServerWebExchange exchange = exchange(toolsCall("7"), ARGUMENTS);

        int forwarded = runChain(audit(true), true, pinning("off"), limiter(false, 60), exchange);

        assertEquals(1, forwarded);
        assertEquals(1, auditLines().size(), auditLines().toString());
        String line = auditLines().get(0);
        assertTrue(line.contains("decision 'allowed'"), line);
        assertTrue(line.contains("reason '-'"), line);
        assertFalse(line.contains("marker-"), line);
    }

    @Test
    void givenToolsCallDeniedBySaf_whenAuditEnabled_thenExactlyOneAuditLineNamesTheSafReason() {
        MockServerWebExchange exchange = exchange(toolsCall("7"), ARGUMENTS);

        int forwarded = runChain(audit(true), false, pinning("off"), limiter(false, 60), exchange);

        assertEquals(0, forwarded, "a denied call must never reach the service");
        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        assertEquals(1, auditLines().size(), auditLines().toString());
        String line = auditLines().get(0);
        assertTrue(line.contains("decision 'denied'"), line);
        assertTrue(line.contains("reason 'saf'"), line);
        assertTrue(line.contains("\"password\":\"***\""), line);
        assertFalse(line.contains("marker-"), line);
        assertEquals(1, controlLines().stream().filter(text -> text.contains("ZWEAG731")).count(),
            controlLines().toString());
    }

    @Test
    void givenToolsCallDeniedByPinning_whenAuditEnabled_thenExactlyOneAuditLineNamesThePinningReason() {
        MockServerWebExchange exchange = exchange(toolsCall("7"), ARGUMENTS);

        int forwarded = runChain(audit(true), true, pinning("enforce"), limiter(false, 60), exchange);

        assertEquals(0, forwarded, "a denied call must never reach the service");
        assertEquals(1, auditLines().size(), auditLines().toString());
        String line = auditLines().get(0);
        assertTrue(line.contains("decision 'denied'"), line);
        assertTrue(line.contains("reason 'pinning:never_listed'"), line);
        assertFalse(line.contains("marker-"), line);
        assertEquals(1, controlLines().stream().filter(text -> text.contains("ZWEAG738")).count(),
            controlLines().toString());
    }

    @Test
    void givenToolsCallRejectedByLimit_whenAuditEnabled_thenExactlyOneAuditLineNamesTheLimitReason() {
        McpWorkloadLimiter limiter = limiter(true, 1);

        int allowed = runChain(audit(true), true, pinning("off"), limiter, exchange(toolsCall("7"), ARGUMENTS));
        assertEquals(1, allowed);
        assertEquals(1, auditLines().size(), auditLines().toString());
        assertTrue(auditLines().get(0).contains("decision 'allowed'"), auditLines().get(0));

        MockServerWebExchange rejected = exchange(toolsCall("8"), ARGUMENTS);
        int forwarded = runChain(audit(true), true, pinning("off"), limiter, rejected);

        assertEquals(0, forwarded, "a limited call must never reach the service");
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, rejected.getResponse().getStatusCode());
        assertEquals(2, auditLines().size(), auditLines().toString());
        String line = auditLines().get(1);
        assertTrue(line.contains("decision 'denied'"), line);
        assertTrue(line.contains("reason 'limit:rate'"), line);
        assertEquals(1, controlLines().stream().filter(text -> text.contains("ZWEAG735")).count(),
            controlLines().toString());
    }

    @Test
    void givenAuditDisabled_whenToolsCallAllowedOrDenied_thenNoAuditLineAndTheDenialLinesAreUnchanged() {
        int forwarded = runChain(audit(false), true, pinning("off"), limiter(false, 60),
            exchange(toolsCall("7"), ARGUMENTS));

        assertEquals(1, forwarded);
        assertTrue(auditEvents().isEmpty(), logs.list.toString());

        runChain(audit(false), false, pinning("off"), limiter(false, 60), exchange(toolsCall("8"), ARGUMENTS));
        List<String> withoutAudit = controlLines();

        tearDown();
        setUp();
        runChain(audit(true), false, pinning("off"), limiter(false, 60), exchange(toolsCall("8"), ARGUMENTS));
        List<String> withAudit = controlLines();

        assertEquals(1, withoutAudit.stream().filter(text -> text.contains("ZWEAG731")).count(),
            withoutAudit.toString());
        assertEquals(withoutAudit, withAudit,
            "the denial lines of the controls must not change with the audit switch on");
    }

}
