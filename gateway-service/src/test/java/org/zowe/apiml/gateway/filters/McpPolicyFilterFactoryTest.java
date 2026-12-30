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
import org.zowe.apiml.gateway.mcp.McpJsonRpc;
import org.zowe.apiml.gateway.mcp.McpMessage;
import org.zowe.apiml.gateway.mcp.McpMessageParser;
import org.zowe.apiml.gateway.mcp.McpPolicyEngine;
import org.zowe.apiml.gateway.mcp.McpPolicyEnforcement;
import org.zowe.apiml.gateway.mcp.McpPolicyProperties;
import org.zowe.apiml.gateway.mcp.McpRequestParams;
import org.zowe.apiml.gateway.mcp.McpRequestUserId;
import org.zowe.apiml.gateway.mcp.McpSafProfile;
import org.zowe.apiml.gateway.mcp.McpTarget;
import org.zowe.apiml.gateway.mcp.McpToolCallArguments;
import org.zowe.apiml.message.yaml.YamlMessageService;
import org.zowe.apiml.product.opentelemetry.OtelRequestContext;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The route filter enforcing the embedded policy engine (decision G6 of #5108) on the MCP
 * requests of an MCP-enabled service: the denial of a {@code tools/call} and of another
 * allow-listed method with HTTP 403 and JSON-RPC error {@code -32003}, the INFO audit line, the
 * audit line of the argument logging, the OTel attributes and the unchanged forwarding when the
 * switch is off.
 */
class McpPolicyFilterFactoryTest {

    private static final String SERVICE_ID = "mcpservice";
    private static final String USER_ID = "ALICE";
    private static final String AGENT_ID = "bot1";
    private static final String PATH = "/mcpservice/mcp";
    private static final String RULE_DENIED_KEY = "ZWEAG749";
    private static final String POLICY_RULE_ATTRIBUTE = OtelRequestContext.OTEL_ATTRIBUTE_MCP_POLICY_RULE;
    private static final String POLICY_DECISION_ATTRIBUTE = OtelRequestContext.OTEL_ATTRIBUTE_MCP_POLICY_DECISION;
    private static final String AUTHORIZATION_ATTRIBUTE =
        OtelRequestContext.OTEL_ATTRIBUTE_MCP_AUTHORIZATION_DECISION;
    private static final String RESPONSE = "{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"content\":[]}}";
    private static final String ARGUMENTS = "{\"city\":\"Prague\",\"password\":\"marker-password\"}";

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
              method: tools/call
              tool: admin
            when:
              - pointer: /heavy
                equals: "true"
          - id: deny-secret-resource
            effect: deny
            match:
              method: resources/read
              tool: secret://vault
        """;

    private static final String POLICY_DENY_BY_DEFAULT = """
        version: 1
        defaultEffect: deny
        """;

    private static final String POLICY_DENY_PING = """
        version: 1
        defaultEffect: allow
        rules:
          - id: deny-ping
            effect: deny
            match:
              method: ping
        """;

    private static final String POLICY_WHEN_ABSENT = """
        version: 1
        defaultEffect: allow
        rules:
          - id: deny-admin-absent
            effect: deny
            match:
              method: tools/call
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
            (Logger) LoggerFactory.getLogger(McpAuditLog.LOGGER_NAME),
            (Logger) LoggerFactory.getLogger(McpPolicyEngine.class)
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

    private GatewayFilter filter(boolean enabled, String policyContent, boolean auditEnabled) {
        McpPolicyEngine engine = new McpPolicyEngine(
            new McpPolicyProperties(enabled, (policyContent == null) ? null : policyFile(policyContent)),
            messageService);
        McpAuditLog auditLog = new McpAuditLog(new McpAuditProperties(auditEnabled,
            McpAuditProperties.DEFAULT_REDACT_KEYS, McpAuditProperties.DEFAULT_MAX_VALUE_LENGTH,
            McpAuditProperties.DEFAULT_MAX_LENGTH));
        McpPolicyFilterFactory.Config config = new McpPolicyFilterFactory.Config();
        config.setServiceId(SERVICE_ID);
        return new McpPolicyFilterFactory(new McpPolicyEnforcement(engine, messageService, auditLog)).apply(config);
    }

    private static McpMessage toolsCall(String rawId, String toolName) {
        return new McpMessage(McpMessage.Kind.REQUEST, McpMessageParser.METHOD_TOOLS_CALL, rawId, toolName,
            "session-1", null);
    }

    private static McpMessage resourcesRead(String rawId, String uri) {
        return new McpMessage(McpMessage.Kind.REQUEST, McpMessageParser.METHOD_RESOURCES_READ, rawId, null,
            "session-1", null, null, new McpTarget(McpSafProfile.Kind.RESOURCE, uri));
    }

    private static McpMessage ping(String rawId) {
        return new McpMessage(McpMessage.Kind.REQUEST, "ping", rawId, null, "session-1", null);
    }

    private static MockServerWebExchange exchange(McpMessage message) {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.post(PATH)
            .contentType(MediaType.APPLICATION_JSON)
            .body("{\"jsonrpc\":\"2.0\"}"));
        if (message != null) {
            exchange.getAttributes().put(McpMessage.EXCHANGE_ATTRIBUTE, message);
        }
        McpRequestUserId.recordOn(exchange, USER_ID);
        McpAgentIdentity.record(exchange, AGENT_ID);
        return exchange;
    }

    private JsonNode arguments(MockServerWebExchange exchange, String arguments) {
        try {
            JsonNode node = objectMapper.readTree(arguments);
            exchange.getAttributes().put(McpToolCallArguments.EXCHANGE_ATTRIBUTE, node);
            return node;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private JsonNode params(MockServerWebExchange exchange, String params) {
        try {
            JsonNode node = objectMapper.readTree(params);
            exchange.getAttributes().put(McpRequestParams.EXCHANGE_ATTRIBUTE, node);
            return node;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static GatewayFilterChain chain(AtomicReference<MockServerWebExchange> forwarded) {
        return exchange -> {
            if (forwarded != null) {
                forwarded.set((MockServerWebExchange) exchange);
            }
            exchange.getResponse().setStatusCode(HttpStatus.OK);
            exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
            return exchange.getResponse().writeWith(Mono.just(exchange.getResponse().bufferFactory()
                .wrap(RESPONSE.getBytes(StandardCharsets.UTF_8))));
        };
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

    private String attribute(MockServerWebExchange exchange, String name) {
        try {
            JsonNode attributes = objectMapper.readTree(OtelRequestContext.of(exchange).toString());
            return attributes.has(name) ? attributes.get(name).asText() : null;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private JsonNode json(MockServerWebExchange exchange) {
        try {
            return objectMapper.readTree(exchange.getResponse().getBodyAsString().block());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void givenPolicyOff_whenToolCall_thenRequestIsForwardedUnchangedWithoutPolicyAttributesOrLogs() {
        MockServerWebExchange exchange = exchange(toolsCall("7", "weather"));
        arguments(exchange, ARGUMENTS);
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter(false, POLICY, true).filter(exchange, chain(forwarded)).block();

        assertNotNull(forwarded.get(), "the request must be forwarded");
        assertEquals(HttpStatus.OK, exchange.getResponse().getStatusCode());
        assertEquals(RESPONSE, exchange.getResponse().getBodyAsString().block());
        assertNull(attribute(exchange, POLICY_RULE_ATTRIBUTE));
        assertNull(attribute(exchange, POLICY_DECISION_ATTRIBUTE));
        assertNull(attribute(exchange, AUTHORIZATION_ATTRIBUTE));
        assertTrue(logs.list.isEmpty(), logs.list.toString());
    }

    @Test
    void givenPolicyDeniesToolCall_whenFilterRuns_thenDeniedWith403JsonRpcAuditAndOtel() {
        MockServerWebExchange exchange = exchange(toolsCall("7", "weather"));
        arguments(exchange, ARGUMENTS);
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter(true, POLICY, true).filter(exchange, chain(forwarded)).block();

        assertNull(forwarded.get(), "the denied request must never be forwarded");
        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        assertEquals(MediaType.APPLICATION_JSON, exchange.getResponse().getHeaders().getContentType());
        JsonNode body = json(exchange);
        assertEquals(McpJsonRpc.VERSION, body.get(McpJsonRpc.FIELD_JSONRPC).asText(), body.toString());
        assertEquals(McpJsonRpc.ACCESS_DENIED_CODE, body.at("/error/code").asInt(), body.toString());
        assertEquals("denied by policy rule deny-weather", body.at("/error/message").asText());
        assertEquals(7, body.get(McpJsonRpc.FIELD_ID).asInt());

        assertEquals("deny-weather", attribute(exchange, POLICY_RULE_ATTRIBUTE));
        assertEquals(McpAuthorizationDenials.DECISION_DENIED, attribute(exchange, POLICY_DECISION_ATTRIBUTE));
        assertEquals(McpAuthorizationDenials.DECISION_DENIED, attribute(exchange, AUTHORIZATION_ATTRIBUTE));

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
    void givenPolicyAllowsToolCall_whenFilterRuns_thenRequestIsForwardedAndOtelRecordsTheDecision() {
        MockServerWebExchange exchange = exchange(toolsCall("7", "forecast"));
        arguments(exchange, "{}");
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter(true, POLICY, true).filter(exchange, chain(forwarded)).block();

        assertNotNull(forwarded.get(), "the allowed request must be forwarded");
        assertEquals(RESPONSE, exchange.getResponse().getBodyAsString().block());
        assertEquals("default", attribute(exchange, POLICY_RULE_ATTRIBUTE));
        assertEquals(McpAuthorizationDenials.DECISION_ALLOWED, attribute(exchange, POLICY_DECISION_ATTRIBUTE));
        assertNull(attribute(exchange, AUTHORIZATION_ATTRIBUTE));
        assertTrue(logs.list.isEmpty(), logs.list.toString());
    }

    @Test
    void givenConditionalDenyRule_whenTheArgumentsMatch_thenTheCallIsDenied() {
        MockServerWebExchange exchange = exchange(toolsCall("7", "admin"));
        arguments(exchange, "{\"heavy\":true}");
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter(true, POLICY, false).filter(exchange, chain(forwarded)).block();

        assertNull(forwarded.get(), "the call must never be forwarded");
        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        assertEquals("denied by policy rule deny-admin-heavy", json(exchange).at("/error/message").asText());
        assertEquals("deny-admin-heavy", attribute(exchange, POLICY_RULE_ATTRIBUTE));
        assertEquals(1, lines(Level.INFO).size(), logs.list.toString());
    }

    @Test
    void givenConditionalDenyRule_whenTheArgumentsDoNotMatch_thenTheCallIsForwarded() {
        MockServerWebExchange exchange = exchange(toolsCall("7", "admin"));
        arguments(exchange, "{\"heavy\":false}");
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter(true, POLICY, false).filter(exchange, chain(forwarded)).block();

        assertNotNull(forwarded.get(), "the call must be forwarded");
        assertEquals(RESPONSE, exchange.getResponse().getBodyAsString().block());
        assertEquals(McpAuthorizationDenials.DECISION_ALLOWED, attribute(exchange, POLICY_DECISION_ATTRIBUTE));
        assertTrue(logs.list.isEmpty(), logs.list.toString());
    }

    @Test
    void givenAbsentConditionDenyRule_whenToolCallWithoutThePointer_thenDenied403WithTheMessage() {
        MockServerWebExchange exchange = exchange(toolsCall("7", "admin"));
        arguments(exchange, "{\"other\":true}");
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter(true, POLICY_WHEN_ABSENT, false).filter(exchange, chain(forwarded)).block();

        assertNull(forwarded.get(), "the denied call must never be forwarded");
        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        JsonNode body = json(exchange);
        assertEquals(McpJsonRpc.ACCESS_DENIED_CODE, body.at("/error/code").asInt(), body.toString());
        assertEquals("denied by policy rule deny-admin-absent", body.at("/error/message").asText());
        assertEquals(7, body.get(McpJsonRpc.FIELD_ID).asInt());
        assertEquals("deny-admin-absent", attribute(exchange, POLICY_RULE_ATTRIBUTE));
        assertEquals(1, lines(Level.INFO).size(), logs.list.toString());
    }

    @Test
    void givenAbsentConditionDenyRule_whenToolCallCarriesThePointer_thenForwarded() {
        MockServerWebExchange exchange = exchange(toolsCall("7", "admin"));
        arguments(exchange, "{\"admin\":\"ops\"}");
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter(true, POLICY_WHEN_ABSENT, false).filter(exchange, chain(forwarded)).block();

        assertNotNull(forwarded.get(), "the call carrying the pointer must be forwarded");
        assertEquals(RESPONSE, exchange.getResponse().getBodyAsString().block());
        assertEquals(McpAuthorizationDenials.DECISION_ALLOWED, attribute(exchange, POLICY_DECISION_ATTRIBUTE));
        assertTrue(logs.list.isEmpty(), logs.list.toString());
    }

    @Test
    void givenDenyByDefaultPolicy_whenToolCall_thenDeniedByDefaultPolicy() {
        MockServerWebExchange exchange = exchange(toolsCall("7", "weather"));
        arguments(exchange, "{}");
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter(true, POLICY_DENY_BY_DEFAULT, true).filter(exchange, chain(forwarded)).block();

        assertNull(forwarded.get());
        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        assertEquals("denied by default policy", json(exchange).at("/error/message").asText());
        assertEquals("default", attribute(exchange, POLICY_RULE_ATTRIBUTE));
        assertEquals(McpAuthorizationDenials.DECISION_DENIED, attribute(exchange, POLICY_DECISION_ATTRIBUTE));
        List<String> auditLines = auditLines();
        assertEquals(1, auditLines.size(), auditLines.toString());
        assertTrue(auditLines.get(0).contains("reason 'policy:default'"), auditLines.get(0));
        assertTrue(lines(Level.INFO).stream().anyMatch(line -> line.contains("denied by default policy")),
            logs.list.toString());
    }

    @Test
    void givenInvalidPolicyFile_whenToolCall_thenEveryCallIsDeniedByDefaultPolicy() {
        MockServerWebExchange exchange = exchange(toolsCall("7", "forecast"));
        arguments(exchange, "{}");
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter(true, "version: 1\nrules: not-a-list\n", false).filter(exchange, chain(forwarded)).block();

        assertNull(forwarded.get(), "an invalid policy file must deny every call (fail closed)");
        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        assertEquals("denied by default policy", json(exchange).at("/error/message").asText());
        assertEquals("default", attribute(exchange, POLICY_RULE_ATTRIBUTE));
        assertTrue(lines(Level.ERROR).stream().anyMatch(line -> line.contains("ZWEAG748")), logs.list.toString());
    }

    @Test
    void givenPolicyDeniesResourceRead_whenFilterRuns_thenTheTargetNameIsEvaluatedAndAudited() {
        MockServerWebExchange exchange = exchange(resourcesRead("7", "secret://vault"));
        params(exchange, "{\"uri\":\"secret://vault\"}");
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter(true, POLICY, true).filter(exchange, chain(forwarded)).block();

        assertNull(forwarded.get());
        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        JsonNode body = json(exchange);
        assertEquals(McpJsonRpc.ACCESS_DENIED_CODE, body.at("/error/code").asInt(), body.toString());
        assertEquals("denied by policy rule deny-secret-resource", body.at("/error/message").asText());
        assertEquals("deny-secret-resource", attribute(exchange, POLICY_RULE_ATTRIBUTE));
        List<String> info = lines(Level.INFO);
        assertEquals(1, info.size(), info.toString());
        assertTrue(info.get(0).contains("MCP resource 'secret://vault' of service 'mcpservice' denied for user 'ALICE'"),
            info.get(0));
        assertTrue(auditLines().isEmpty(), "the argument audit covers tools/call only: " + auditLines());
    }

    @Test
    void givenResourceOfAnotherUri_whenPolicyRuns_thenTheRequestIsForwarded() {
        // the target of resources/read is the resource URI; deny-secret-resource matches only the vault
        MockServerWebExchange exchange = exchange(resourcesRead("7", "public://docs"));
        params(exchange, "{\"uri\":\"public://docs\"}");
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter(true, POLICY, true).filter(exchange, chain(forwarded)).block();

        assertNotNull(forwarded.get(), "the request must be forwarded");
        assertEquals(RESPONSE, exchange.getResponse().getBodyAsString().block());
        assertEquals(McpAuthorizationDenials.DECISION_ALLOWED, attribute(exchange, POLICY_DECISION_ATTRIBUTE));
    }

    @Test
    void givenPolicyDeniesMethodWithoutTarget_whenPing_thenDeniedAndAuditedAsRequest() {
        MockServerWebExchange exchange = exchange(ping("7"));
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter(true, POLICY_DENY_PING, true).filter(exchange, chain(forwarded)).block();

        assertNull(forwarded.get());
        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        assertEquals("denied by policy rule deny-ping", json(exchange).at("/error/message").asText());
        List<String> info = lines(Level.INFO);
        assertEquals(1, info.size(), info.toString());
        assertTrue(info.get(0).contains("MCP request 'ping' of service 'mcpservice' denied for user 'ALICE'"),
            info.get(0));
        assertTrue(auditLines().isEmpty(), auditLines().toString());
    }

    @Test
    void givenDeniedNotification_whenToolCallNotification_then403WithoutBody() {
        McpMessage notification = new McpMessage(McpMessage.Kind.NOTIFICATION, McpMessageParser.METHOD_TOOLS_CALL,
            null, "weather", "session-1", null);
        MockServerWebExchange exchange = exchange(notification);
        arguments(exchange, "{}");
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter(true, POLICY, false).filter(exchange, chain(forwarded)).block();

        assertNull(forwarded.get());
        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        assertEquals("", exchange.getResponse().getBodyAsString().block());
        assertEquals(1, lines(Level.INFO).size(), logs.list.toString());
    }

    @Test
    void givenFailedAuthentication_whenToolCall_thenRequestIsForwardedWithoutPolicyEvaluation() {
        MockServerWebExchange exchange = exchange(toolsCall("7", "weather"));
        exchange.getResponse().getHeaders().set(ApimlConstants.AUTH_FAIL_HEADER, "true");
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter(true, POLICY, true).filter(exchange, chain(forwarded)).block();

        assertNotNull(forwarded.get(), "the failed authentication is answered by McpAuthFailureFilterFactory");
        assertNull(attribute(exchange, POLICY_RULE_ATTRIBUTE));
        assertTrue(logs.list.isEmpty(), logs.list.toString());
    }

    @Test
    void givenBlankServiceIdInConfig_whenToolCall_thenRequestIsForwardedWithoutPolicyEvaluation() {
        McpPolicyEngine engine = new McpPolicyEngine(new McpPolicyProperties(true, policyFile(POLICY)),
            messageService);
        McpPolicyEnforcement policy = new McpPolicyEnforcement(engine, messageService,
            new McpAuditLog(McpAuditProperties.defaults()));
        MockServerWebExchange exchange = exchange(toolsCall("7", "weather"));
        arguments(exchange, "{}");
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        new McpPolicyFilterFactory(policy).apply(new McpPolicyFilterFactory.Config())
            .filter(exchange, chain(forwarded)).block();

        assertNotNull(forwarded.get());
        assertNull(attribute(exchange, POLICY_RULE_ATTRIBUTE));
        assertTrue(logs.list.isEmpty(), logs.list.toString());
    }

    @Test
    void givenNoParsedMessage_whenFilterRuns_thenRequestIsForwardedUnchanged() {
        MockServerWebExchange exchange = exchange(null);
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter(true, POLICY, true).filter(exchange, chain(forwarded)).block();

        assertNotNull(forwarded.get());
        assertNull(attribute(exchange, POLICY_RULE_ATTRIBUTE));
        assertTrue(logs.list.isEmpty(), logs.list.toString());
    }

    @Test
    void givenPolicyOff_whenAnyRequest_thenNoPolicyAttributeIsRecorded() {
        MockServerWebExchange exchange = exchange(toolsCall("7", "weather"));
        arguments(exchange, ARGUMENTS);
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter(false, null, false).filter(exchange, chain(forwarded)).block();

        assertNotNull(forwarded.get());
        assertFalse(OtelRequestContext.of(exchange).toString().contains("policy"),
            "with the switch off the filter must not record any policy attribute: "
                + OtelRequestContext.of(exchange).toString());
        assertTrue(logs.list.isEmpty(), logs.list.toString());
    }

}
