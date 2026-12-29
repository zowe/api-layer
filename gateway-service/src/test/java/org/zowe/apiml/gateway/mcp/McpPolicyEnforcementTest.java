/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.mcp;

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
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.zowe.apiml.message.yaml.YamlMessageService;
import org.zowe.apiml.product.opentelemetry.OtelRequestContext;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The shared enforcement of the embedded policy engine (decision G6 of #5108): the decision
 * message, the OTel attributes, the INFO audit line and the audit line of the argument logging,
 * the denial response and the visibility of a tool in a tool list.
 */
class McpPolicyEnforcementTest {

    private static final String SERVICE_ID = "mcpservice";
    private static final String USER_ID = "ALICE";
    private static final String AGENT_ID = "bot1";
    private static final String RULE_DENIED_KEY = "ZWEAG749";

    private static final String POLICY = """
        version: 1
        defaultEffect: allow
        rules:
          - id: deny-weather
            effect: deny
            match:
              service: mcpservice
              tool: weather
          - id: deny-admin-heavy
            effect: deny
            match:
              tool: admin
            when:
              - pointer: /heavy
                equals: "true"
          - id: deny-resource
            effect: deny
            match:
              method: resources/read
            when:
              - pointer: /uri
                prefix: secret
        """;

    private static final String POLICY_DENY_BY_DEFAULT = """
        version: 1
        defaultEffect: deny
        """;

    private static final String POLICY_WHEN_ABSENT = """
        version: 1
        defaultEffect: allow
        rules:
          - id: deny-admin-absent
            effect: deny
            match:
              service: mcpservice
              tool: admin
            when:
              - pointer: /admin
                absent: true
        """;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final YamlMessageService messageService = new YamlMessageService("/gateway-log-messages.yml");
    private final List<Path> files = new ArrayList<>();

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
        for (Path file : files) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                // the temporary policy files are removed on a best effort basis
            }
        }
    }

    private static List<Logger> loggers() {
        return List.of(
            (Logger) LoggerFactory.getLogger(McpAuthorizationDenials.class),
            (Logger) LoggerFactory.getLogger(McpAuditLog.LOGGER_NAME)
        );
    }

    private String policyFile(String content) {
        try {
            Path file = Files.createTempFile("mcp-policy", ".yml");
            Files.writeString(file, content);
            files.add(file);
            return file.toString();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private McpPolicyEnforcement enforcement(boolean enabled, String policyContent, boolean auditEnabled) {
        return enforcement(enabled, policyContent,
            new McpAuditLog(new McpAuditProperties(auditEnabled, McpAuditProperties.DEFAULT_REDACT_KEYS,
                McpAuditProperties.DEFAULT_MAX_VALUE_LENGTH, McpAuditProperties.DEFAULT_MAX_LENGTH)));
    }

    private McpPolicyEnforcement enforcement(boolean enabled, String policyContent, McpAuditLog auditLog) {
        McpPolicyEngine engine = new McpPolicyEngine(
            new McpPolicyProperties(enabled, (policyContent == null) ? null : policyFile(policyContent)),
            messageService);
        return new McpPolicyEnforcement(engine, messageService, auditLog);
    }

    private McpAuditLog audit(boolean enabled) {
        return new McpAuditLog(new McpAuditProperties(enabled, McpAuditProperties.DEFAULT_REDACT_KEYS,
            McpAuditProperties.DEFAULT_MAX_VALUE_LENGTH, McpAuditProperties.DEFAULT_MAX_LENGTH));
    }

    private static JsonNode json(String text) {
        try {
            return new ObjectMapper().readTree(text);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static MockServerWebExchange exchange() {
        return MockServerWebExchange.from(MockServerHttpRequest.post("/mcpservice/mcp")
            .contentType(MediaType.APPLICATION_JSON)
            .body("{\"jsonrpc\":\"2.0\"}"));
    }

    private String attribute(MockServerWebExchange exchange, String name) {
        try {
            JsonNode attributes = objectMapper.readTree(OtelRequestContext.of(exchange).toString());
            return attributes.has(name) ? attributes.get(name).asText() : null;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private List<String> lines(Level level) {
        return logs.list.stream()
            .filter(event -> event.getLevel() == level)
            .map(ILoggingEvent::getFormattedMessage)
            .toList();
    }

    private List<String> auditLines() {
        return logs.list.stream()
            .filter(event -> McpAuditLog.LOGGER_NAME.equals(event.getLoggerName()))
            .map(ILoggingEvent::getFormattedMessage)
            .toList();
    }

    @Test
    void givenSwitchOff_whenToolListIsChecked_thenNothingIsHiddenAndNothingIsRecorded() {
        McpPolicyEnforcement policy = enforcement(false, POLICY, audit(false));
        MockServerWebExchange exchange = exchange();

        assertFalse(policy.isEnabled());
        assertFalse(policy.isHidden(SERVICE_ID, "weather", USER_ID, AGENT_ID));
        assertNull(attribute(exchange, OtelRequestContext.OTEL_ATTRIBUTE_MCP_POLICY_RULE));
        assertNull(attribute(exchange, OtelRequestContext.OTEL_ATTRIBUTE_MCP_POLICY_DECISION));
        assertTrue(logs.list.isEmpty(), logs.list.toString());
    }

    @Test
    void givenDenyByRule_whenDecided_thenOtelAndMessageNameTheRule() {
        McpPolicyEnforcement policy = enforcement(true, POLICY, audit(false));
        MockServerWebExchange exchange = exchange();

        McpPolicyDecision decision = policy.decideCall(exchange, SERVICE_ID, McpMessageParser.METHOD_TOOLS_CALL,
            "weather", USER_ID, AGENT_ID, json("{}"));

        assertTrue(decision.isDeny());
        assertEquals("denied by policy rule deny-weather", McpPolicyEnforcement.denialMessage(decision));
        assertEquals("policy:deny-weather", McpAuditLog.policyReason(decision));
        assertEquals("deny-weather", attribute(exchange, OtelRequestContext.OTEL_ATTRIBUTE_MCP_POLICY_RULE));
        assertEquals(McpAuthorizationDenials.DECISION_DENIED,
            attribute(exchange, OtelRequestContext.OTEL_ATTRIBUTE_MCP_POLICY_DECISION));
        assertTrue(logs.list.isEmpty(), logs.list.toString());
    }

    @Test
    void givenAllowedCall_whenDecided_thenOtelRecordsTheDecidingRuleAsAllowed() {
        McpPolicyEnforcement policy = enforcement(true, POLICY, audit(false));
        MockServerWebExchange exchange = exchange();

        McpPolicyDecision decision = policy.decideCall(exchange, SERVICE_ID, McpMessageParser.METHOD_TOOLS_CALL,
            "forecast", USER_ID, AGENT_ID, json("{}"));

        assertFalse(decision.isDeny());
        assertNull(decision.ruleId());
        assertEquals("default", McpPolicyEnforcement.ruleLabel(decision));
        assertEquals("default", attribute(exchange, OtelRequestContext.OTEL_ATTRIBUTE_MCP_POLICY_RULE));
        assertEquals(McpAuthorizationDenials.DECISION_ALLOWED,
            attribute(exchange, OtelRequestContext.OTEL_ATTRIBUTE_MCP_POLICY_DECISION));
    }

    @Test
    void givenDenyByDefaultPolicy_whenDecided_thenOtelAndMessageNameTheDefaultPolicy() {
        McpPolicyEnforcement policy = enforcement(true, POLICY_DENY_BY_DEFAULT, audit(false));
        MockServerWebExchange exchange = exchange();

        McpPolicyDecision decision = policy.decideCall(exchange, SERVICE_ID, McpMessageParser.METHOD_TOOLS_CALL,
            "forecast", USER_ID, AGENT_ID, json("{}"));

        assertTrue(decision.isDeny());
        assertNull(decision.ruleId());
        assertEquals("default", McpPolicyEnforcement.ruleLabel(decision));
        assertEquals("denied by default policy", McpPolicyEnforcement.denialMessage(decision));
        assertEquals("policy:default", McpAuditLog.policyReason(decision));
        assertEquals("default", attribute(exchange, OtelRequestContext.OTEL_ATTRIBUTE_MCP_POLICY_RULE));
        assertEquals(McpAuthorizationDenials.DECISION_DENIED,
            attribute(exchange, OtelRequestContext.OTEL_ATTRIBUTE_MCP_POLICY_DECISION));
    }

    @Test
    void givenUnconditionalDenyRule_whenToolVisibilityIsChecked_thenTheToolIsHidden() {
        McpPolicyEnforcement policy = enforcement(true, POLICY, audit(false));

        assertTrue(policy.isHidden(SERVICE_ID, "weather", USER_ID, AGENT_ID));
        assertFalse(policy.isHidden(SERVICE_ID, "forecast", USER_ID, AGENT_ID));
    }

    @Test
    void givenConditionalDenyRule_whenToolVisibilityIsChecked_thenTheToolStaysListed() {
        McpPolicyEnforcement policy = enforcement(true, POLICY, audit(false));

        assertFalse(policy.isHidden(SERVICE_ID, "admin", USER_ID, AGENT_ID));
    }

    @Test
    void givenAbsentConditionDenyRule_whenToolVisibilityAndCallsAreDecided_thenTheToolStaysListedAndOnlyCallsWithoutThePointerAreDenied() {
        McpPolicyEnforcement policy = enforcement(true, POLICY_WHEN_ABSENT, audit(false));

        assertFalse(policy.isHidden(SERVICE_ID, "admin", USER_ID, AGENT_ID),
            "the when condition matches the no-arguments evaluation, but a conditional deny keeps the tool listed");

        MockServerWebExchange withoutPointer = exchange();
        McpPolicyDecision denied = policy.decideCall(withoutPointer, SERVICE_ID,
            McpMessageParser.METHOD_TOOLS_CALL, "admin", USER_ID, AGENT_ID, json("{}"));
        assertTrue(denied.isDeny());
        assertEquals("deny-admin-absent", denied.ruleId());
        assertEquals("denied by policy rule deny-admin-absent", McpPolicyEnforcement.denialMessage(denied));
        assertEquals("deny-admin-absent", attribute(withoutPointer, OtelRequestContext.OTEL_ATTRIBUTE_MCP_POLICY_RULE));

        MockServerWebExchange withPointer = exchange();
        McpPolicyDecision allowed = policy.decideCall(withPointer, SERVICE_ID,
            McpMessageParser.METHOD_TOOLS_CALL, "admin", USER_ID, AGENT_ID, json("{\"admin\":\"ops\"}"));
        assertFalse(allowed.isDeny());
        assertEquals("default", attribute(withPointer, OtelRequestContext.OTEL_ATTRIBUTE_MCP_POLICY_RULE));
    }

    @Test
    void givenDenyByDefaultPolicy_whenToolVisibilityIsChecked_thenTheToolStaysListed() {
        McpPolicyEnforcement policy = enforcement(true, POLICY_DENY_BY_DEFAULT, audit(false));

        assertFalse(policy.isHidden(SERVICE_ID, "forecast", USER_ID, AGENT_ID));
    }

    @Test
    void givenInvalidPolicyFile_whenToolVisibilityIsChecked_thenTheToolStaysListedAndEveryCallIsDenied() {
        McpPolicyEnforcement policy = enforcement(true, "version: 1\nrules: not-a-list\n", audit(false));
        MockServerWebExchange exchange = exchange();

        McpPolicyDecision decision = policy.decideCall(exchange, SERVICE_ID, McpMessageParser.METHOD_TOOLS_CALL,
            "weather", USER_ID, AGENT_ID, json("{}"));

        assertTrue(decision.isDeny());
        assertEquals("denied by default policy", McpPolicyEnforcement.denialMessage(decision));
        assertFalse(policy.isHidden(SERVICE_ID, "weather", USER_ID, AGENT_ID));
    }

    @Test
    void givenUnconditionalDenyRuleOfAnotherService_whenToolVisibilityIsChecked_thenTheToolStaysListed() {
        McpPolicyEnforcement policy = enforcement(true, POLICY, audit(false));

        assertFalse(policy.isHidden("otherservice", "weather", USER_ID, AGENT_ID));
    }

    @Test
    void givenDenyByRule_whenDenied_then403JsonRpcAuditLineOtelAndArgumentAuditAreWritten() {
        McpPolicyEnforcement policy = enforcement(true, POLICY, audit(true));
        McpMessage message = new McpMessage(McpMessage.Kind.REQUEST, McpMessageParser.METHOD_TOOLS_CALL, "7",
            "weather", "session-1", null);
        MockServerWebExchange exchange = exchange();
        McpRequestUserId.recordOn(exchange, USER_ID);
        McpAgentIdentity.record(exchange, AGENT_ID);
        McpPolicyDecision decision = policy.decideCall(exchange, SERVICE_ID, McpMessageParser.METHOD_TOOLS_CALL,
            "weather", USER_ID, AGENT_ID, json("{\"city\":\"Prague\",\"password\":\"marker-password\"}"));

        policy.deny(exchange, message, McpPolicyEnforcement.targetKind(message),
            McpPolicyEnforcement.targetName(message), SERVICE_ID, USER_ID, AGENT_ID,
            json("{\"city\":\"Prague\",\"password\":\"marker-password\"}"), decision).block();

        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        assertEquals(MediaType.APPLICATION_JSON, exchange.getResponse().getHeaders().getContentType());
        JsonNode body = json(exchange.getResponse().getBodyAsString().block());
        assertEquals(McpJsonRpc.VERSION, body.get(McpJsonRpc.FIELD_JSONRPC).asText(), body.toString());
        assertEquals(McpJsonRpc.ACCESS_DENIED_CODE, body.at("/error/code").asInt(), body.toString());
        assertEquals("denied by policy rule deny-weather", body.at("/error/message").asText());
        assertEquals(7, body.get("id").asInt());
        assertEquals(McpAuthorizationDenials.DECISION_DENIED,
            attribute(exchange, OtelRequestContext.OTEL_ATTRIBUTE_MCP_AUTHORIZATION_DECISION));
        assertEquals("deny-weather", attribute(exchange, OtelRequestContext.OTEL_ATTRIBUTE_MCP_POLICY_RULE));
        assertEquals(McpAuthorizationDenials.DECISION_DENIED,
            attribute(exchange, OtelRequestContext.OTEL_ATTRIBUTE_MCP_POLICY_DECISION));

        List<String> info = lines(Level.INFO);
        assertEquals(2, info.size(), info.toString());
        List<String> control = info.stream().filter(line -> line.contains(RULE_DENIED_KEY)).toList();
        assertEquals(1, control.size(), info.toString());
        assertTrue(control.get(0).contains("MCP tool 'weather' of service 'mcpservice' denied for user 'ALICE'"),
            control.get(0));
        assertTrue(control.get(0).contains("(agent id: 'bot1')"), control.get(0));
        assertTrue(control.get(0).contains("denied by policy rule deny-weather"), control.get(0));

        List<String> auditLines = auditLines();
        assertEquals(1, auditLines.size(), auditLines.toString());
        assertTrue(auditLines.get(0).contains("decision 'denied'"), auditLines.get(0));
        assertTrue(auditLines.get(0).contains("reason 'policy:deny-weather'"), auditLines.get(0));
        assertTrue(auditLines.get(0).contains("\"password\":\"***\""), auditLines.get(0));
        assertFalse(auditLines.get(0).contains("marker-password"), auditLines.get(0));
    }

    @Test
    void givenDeniedNotification_whenDenied_then403WithoutBodyAndTheAuditLinesAreWritten() {
        McpPolicyEnforcement policy = enforcement(true, POLICY, audit(false));
        McpMessage notification = new McpMessage(McpMessage.Kind.NOTIFICATION,
            McpMessageParser.METHOD_TOOLS_CALL, null, "weather", "session-1", null);
        MockServerWebExchange exchange = exchange();
        McpPolicyDecision decision = policy.decideCall(exchange, SERVICE_ID, McpMessageParser.METHOD_TOOLS_CALL,
            "weather", USER_ID, AGENT_ID, json("{}"));

        policy.deny(exchange, notification, McpPolicyEnforcement.targetKind(notification),
            McpPolicyEnforcement.targetName(notification), SERVICE_ID, USER_ID, AGENT_ID,
            json("{}"), decision).block();

        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        assertEquals("", exchange.getResponse().getBodyAsString().block());
        assertEquals(1, lines(Level.INFO).size(), logs.list.toString());
        assertTrue(auditLines().isEmpty(), auditLines().toString());
    }

    @Test
    void givenDeniedResourceRead_whenDenied_thenTheResourceIsNamedAndNoArgumentAuditIsWritten() {
        McpPolicyEnforcement policy = enforcement(true, POLICY, audit(true));
        McpMessage message = new McpMessage(McpMessage.Kind.REQUEST, McpMessageParser.METHOD_RESOURCES_READ, "7",
            null, "session-1", null, null, new McpTarget(McpSafProfile.Kind.RESOURCE, "secret://vault"));
        MockServerWebExchange exchange = exchange();
        McpRequestUserId.recordOn(exchange, USER_ID);
        JsonNode params = json("{\"uri\":\"secret://vault\"}");
        McpPolicyDecision decision = policy.decideCall(exchange, SERVICE_ID, McpMessageParser.METHOD_RESOURCES_READ,
            message.target().name(), USER_ID, null, params);

        assertTrue(decision.isDeny());
        policy.deny(exchange, message, McpPolicyEnforcement.targetKind(message),
            McpPolicyEnforcement.targetName(message), SERVICE_ID, USER_ID, null, null, decision).block();

        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        JsonNode body = json(exchange.getResponse().getBodyAsString().block());
        assertEquals("denied by policy rule deny-resource", body.at("/error/message").asText());
        List<String> info = lines(Level.INFO);
        assertEquals(1, info.size(), info.toString());
        assertTrue(info.get(0).contains("MCP resource 'secret://vault' of service 'mcpservice' denied for user 'ALICE'"),
            info.get(0));
        assertTrue(info.get(0).contains("denied by policy rule deny-resource"), info.get(0));
        assertTrue(auditLines().isEmpty(), auditLines().toString());
        assertEquals("deny-resource", attribute(exchange, OtelRequestContext.OTEL_ATTRIBUTE_MCP_POLICY_RULE));
    }

    @Test
    void givenMethodWithoutTarget_whenTargetIsLookedUp_thenTheRequestAndMethodAreNamed() {
        McpMessage toolsList = new McpMessage(McpMessage.Kind.REQUEST, McpMessageParser.METHOD_TOOLS_LIST, "7",
            null, "session-1", null);

        assertEquals(McpPolicyEnforcement.REQUEST_LABEL, McpPolicyEnforcement.targetKind(toolsList));
        assertEquals(McpMessageParser.METHOD_TOOLS_LIST, McpPolicyEnforcement.targetName(toolsList));
    }

    @Test
    void givenAuditDisabled_whenDenied_thenOnlyTheDenialLineIsWritten() {
        McpPolicyEnforcement policy = enforcement(true, POLICY, audit(false));
        McpMessage message = new McpMessage(McpMessage.Kind.REQUEST, McpMessageParser.METHOD_TOOLS_CALL, "7",
            "weather", "session-1", null);
        MockServerWebExchange exchange = exchange();
        McpPolicyDecision decision = policy.decideCall(exchange, SERVICE_ID, McpMessageParser.METHOD_TOOLS_CALL,
            "weather", USER_ID, AGENT_ID, json("{}"));

        policy.deny(exchange, message, McpPolicyEnforcement.targetKind(message),
            McpPolicyEnforcement.targetName(message), SERVICE_ID, USER_ID, AGENT_ID, json("{}"), decision).block();

        assertEquals(1, lines(Level.INFO).size(), logs.list.toString());
        assertTrue(auditLines().isEmpty(), auditLines().toString());
    }

    @Test
    void givenEvaluationFails_whenDecided_thenTheCallIsDeniedByDefaultPolicyAndTheToolIsHidden() {
        McpPolicyEngine engine = mock(McpPolicyEngine.class);
        when(engine.isEnabled()).thenReturn(true);
        when(engine.evaluate(any(), any(), any(), any(), any(), any()))
            .thenThrow(new IllegalStateException("unexpected evaluation failure"));
        McpPolicyEnforcement policy = new McpPolicyEnforcement(engine, messageService, audit(false));
        MockServerWebExchange exchange = exchange();

        McpPolicyDecision decision = policy.decideCall(exchange, SERVICE_ID, McpMessageParser.METHOD_TOOLS_CALL,
            "weather", USER_ID, AGENT_ID, json("{}"));

        assertTrue(decision.isDeny());
        assertEquals("denied by default policy", McpPolicyEnforcement.denialMessage(decision));
        assertEquals("default", attribute(exchange, OtelRequestContext.OTEL_ATTRIBUTE_MCP_POLICY_RULE));
        assertEquals(McpAuthorizationDenials.DECISION_DENIED,
            attribute(exchange, OtelRequestContext.OTEL_ATTRIBUTE_MCP_POLICY_DECISION));
        assertTrue(policy.isHidden(SERVICE_ID, "weather", USER_ID, AGENT_ID),
            "a tool whose visibility cannot be decided must be omitted (fail closed)");
        assertTrue(logs.list.isEmpty(), "the failure is logged at debug level only: " + logs.list.toString());
    }

    @Test
    void givenRequestBodyWithParams_whenExtracted_thenParamsObjectIsRecordedOnTheExchange() {
        MockServerWebExchange exchange = exchange();

        JsonNode params = McpRequestParams.extract(objectMapper,
            "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"resources/read\",\"params\":{\"uri\":\"secret://x\"}}"
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        exchange.getAttributes().put(McpRequestParams.EXCHANGE_ATTRIBUTE, params);

        assertEquals("secret://x", McpRequestParams.recorded(exchange).get("uri").asText());
        assertNull(McpRequestParams.extract(objectMapper,
            "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/list\"}".getBytes()));
    }

}
