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
import org.zowe.apiml.gateway.mcp.McpPinningProperties;
import org.zowe.apiml.gateway.mcp.McpRequestUserId;
import org.zowe.apiml.gateway.mcp.McpTool;
import org.zowe.apiml.gateway.mcp.McpToolPinning;
import org.zowe.apiml.gateway.mcp.McpToolRegistry;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The route filter enforcing the pinning of the MCP tool definitions (decision G2 of #5108) on a
 * {@code tools/call} of an MCP-enabled service: the warning in {@code warn} mode, the denial with
 * HTTP 403 and JSON-RPC error {@code -32003} in {@code enforce} mode, the INFO audit line, the OTel
 * attribute and the unchanged forwarding when the switch is off.
 */
class McpPinningFilterFactoryTest {

    private static final String SERVICE_ID = "mcpservice";
    private static final String TOOL = "weather";
    private static final String USER_ID = "USER1";
    private static final String AGENT_ID = "agent-1";
    private static final String PATH = "/mcpservice/mcp";
    private static final String PIN_ATTRIBUTE = OtelRequestContext.OTEL_ATTRIBUTE_MCP_PIN_STATUS;
    private static final String DECISION_ATTRIBUTE = OtelRequestContext.OTEL_ATTRIBUTE_MCP_AUTHORIZATION_DECISION;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final McpToolRegistry registry = new McpToolRegistry(objectMapper);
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
                // the temporary pin files are removed on a best effort basis
            }
        }
    }

    private static List<Logger> loggers() {
        return List.of(
            (Logger) LoggerFactory.getLogger(McpToolPinning.class),
            (Logger) LoggerFactory.getLogger(McpAuthorizationDenials.class)
        );
    }

    private void recordTool() {
        try {
            registry.recordPage(SERVICE_ID, null, objectMapper.readTree("{\"tools\":[{\"name\":\"" + TOOL + "\","
                + "\"title\":\"Weather\",\"description\":\"Forecast\","
                + "\"inputSchema\":{\"type\":\"object\"}}]}"));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private McpTool tool() {
        return registry.getTools(SERVICE_ID).get(TOOL);
    }

    private String pinFile(String content) {
        try {
            Path file = Files.createTempFile("mcp-pins", ".json");
            Files.writeString(file, content);
            files.add(file);
            return file.toString();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private String matchingPinFile() {
        return pinFile("{\"" + SERVICE_ID + "\": {\"" + TOOL + "\": \"" + tool().definitionHash() + "\"}}");
    }

    private String changedPinFile() {
        return pinFile("{\"" + SERVICE_ID + "\": {\"" + TOOL + "\": \"" + "0".repeat(64) + "\"}}");
    }

    private McpToolPinning pinning(String mode, String file, boolean trustOnFirstUse) {
        return new McpToolPinning(new McpPinningProperties(mode, file, trustOnFirstUse), registry, objectMapper,
            messageService);
    }

    private GatewayFilter filter(String mode, String file, boolean trustOnFirstUse) {
        McpPinningFilterFactory.Config config = new McpPinningFilterFactory.Config();
        config.setServiceId(SERVICE_ID);
        return new McpPinningFilterFactory(pinning(mode, file, trustOnFirstUse), messageService,
            new McpAuditLog(McpAuditProperties.defaults())).apply(config);
    }

    private static McpMessage toolsCall(String rawId, String toolName) {
        return new McpMessage(McpMessage.Kind.REQUEST, McpMessageParser.METHOD_TOOLS_CALL, rawId, toolName,
            "session-1", null);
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

    private static GatewayFilterChain chain(AtomicReference<MockServerWebExchange> forwarded) {
        return exchange -> {
            if (forwarded != null) {
                forwarded.set((MockServerWebExchange) exchange);
            }
            exchange.getResponse().setStatusCode(HttpStatus.OK);
            exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
            return exchange.getResponse().writeWith(Mono.just(exchange.getResponse().bufferFactory()
                .wrap("{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"content\":[]}}"
                    .getBytes(StandardCharsets.UTF_8))));
        };
    }

    private List<String> messages(Level level) {
        return logs.list.stream()
            .filter(event -> event.getLevel() == level)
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

    private static JsonNode json(MockServerWebExchange exchange) {
        try {
            return new ObjectMapper().readTree(exchange.getResponse().getBodyAsString().block());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void givenPinningOff_whenToolCall_thenRequestIsForwardedUnchangedWithoutPinAttribute() {
        recordTool();
        String pins = changedPinFile();
        MockServerWebExchange exchange = exchange(toolsCall("7", TOOL));
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter("off", pins, true).filter(exchange, chain(forwarded)).block();

        assertNotNull(forwarded.get(), "the request must be forwarded");
        assertEquals(HttpStatus.OK, exchange.getResponse().getStatusCode());
        assertEquals("{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"content\":[]}}",
            exchange.getResponse().getBodyAsString().block());
        assertNull(attribute(exchange, PIN_ATTRIBUTE), OtelRequestContext.of(exchange).toString());
        assertNull(attribute(exchange, DECISION_ATTRIBUTE), OtelRequestContext.of(exchange).toString());
        assertTrue(logs.list.isEmpty(), logs.list.toString());
    }

    @Test
    void givenPinnedTool_whenToolCall_thenRequestIsForwardedAndStatusIsRecorded() {
        recordTool();
        String pins = matchingPinFile();
        MockServerWebExchange exchange = exchange(toolsCall("7", TOOL));
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter("enforce", pins, false).filter(exchange, chain(forwarded)).block();

        assertNotNull(forwarded.get(), "the request must be forwarded");
        assertEquals("pinned", attribute(exchange, PIN_ATTRIBUTE));
        assertNull(attribute(exchange, DECISION_ATTRIBUTE));
        assertTrue(logs.list.isEmpty(), logs.list.toString());
    }

    @Test
    void givenChangedToolInWarnMode_whenToolCallTwice_thenRequestIsForwardedAndWarnedOnce() {
        recordTool();
        String pins = changedPinFile();
        GatewayFilter filter = filter("warn", pins, true);

        for (int call = 0; call < 2; call++) {
            MockServerWebExchange exchange = exchange(toolsCall("7", TOOL));
            AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

            filter.filter(exchange, chain(forwarded)).block();

            assertNotNull(forwarded.get(), "the request must be forwarded in warn mode");
            assertEquals(HttpStatus.OK, exchange.getResponse().getStatusCode());
            assertEquals("changed", attribute(exchange, PIN_ATTRIBUTE));
        }
        List<String> warnings = messages(Level.WARN);
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("ZWEAG737"), warnings.toString());
        assertTrue(warnings.get(0).contains(TOOL), warnings.toString());
        assertTrue(messages(Level.INFO).isEmpty(), logs.list.toString());
    }

    @Test
    void givenChangedToolInEnforceMode_whenToolCall_thenDeniedWith403AndAudited() {
        recordTool();
        String pins = changedPinFile();
        MockServerWebExchange exchange = exchange(toolsCall("7", TOOL));
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter("enforce", pins, true).filter(exchange, chain(forwarded)).block();

        assertNull(forwarded.get(), "the request must never be forwarded");
        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        assertEquals(MediaType.APPLICATION_JSON, exchange.getResponse().getHeaders().getContentType());
        JsonNode body = json(exchange);
        assertEquals(McpJsonRpc.VERSION, body.get(McpJsonRpc.FIELD_JSONRPC).asText(), body.toString());
        assertEquals(McpJsonRpc.ACCESS_DENIED_CODE, body.at("/error/code").asInt(), body.toString());
        assertEquals("tool definition changed since it was pinned", body.at("/error/message").asText());
        assertEquals(7, body.get("id").asInt());
        assertEquals("changed", attribute(exchange, PIN_ATTRIBUTE));
        assertEquals(McpAuthorizationDenials.DECISION_DENIED, attribute(exchange, DECISION_ATTRIBUTE));

        List<String> audit = messages(Level.INFO);
        assertEquals(1, audit.size(), audit.toString());
        assertTrue(audit.get(0).contains("ZWEAG738"), audit.toString());
        assertTrue(audit.get(0).contains(TOOL), audit.toString());
        assertTrue(audit.get(0).contains(SERVICE_ID), audit.toString());
        assertTrue(audit.get(0).contains(USER_ID), audit.toString());
        assertTrue(audit.get(0).contains(AGENT_ID), audit.toString());
        assertTrue(audit.get(0).contains("tool definition changed since it was pinned"), audit.toString());
    }

    @Test
    void givenUnpinnedToolInEnforceMode_whenToolCall_thenDeniedWith403AndAudited() {
        recordTool();
        MockServerWebExchange exchange = exchange(toolsCall("7", TOOL));
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter("enforce", null, false).filter(exchange, chain(forwarded)).block();

        assertNull(forwarded.get());
        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        JsonNode body = json(exchange);
        assertEquals(McpJsonRpc.ACCESS_DENIED_CODE, body.at("/error/code").asInt(), body.toString());
        assertEquals("tool definition is not pinned", body.at("/error/message").asText());
        assertEquals("unpinned", attribute(exchange, PIN_ATTRIBUTE));
        assertEquals(1, messages(Level.INFO).size(), logs.list.toString());
        assertTrue(messages(Level.INFO).get(0).contains("tool definition is not pinned"));
    }

    @Test
    void givenNeverListedToolInEnforceMode_whenToolCall_thenDeniedWithListToolsFirst() {
        MockServerWebExchange exchange = exchange(toolsCall("7", "admin"));
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter("enforce", null, true).filter(exchange, chain(forwarded)).block();

        assertNull(forwarded.get());
        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        JsonNode body = json(exchange);
        assertEquals(McpJsonRpc.ACCESS_DENIED_CODE, body.at("/error/code").asInt(), body.toString());
        assertEquals("list tools first", body.at("/error/message").asText());
        assertEquals("never_listed", attribute(exchange, PIN_ATTRIBUTE));
        assertEquals(1, messages(Level.INFO).size(), logs.list.toString());
        assertTrue(messages(Level.INFO).get(0).contains("list tools first"));
    }

    @Test
    void givenInvalidPinFileInEnforceMode_whenToolCall_thenEveryToolIsDenied() {
        recordTool();
        String pins = pinFile("{\"mcpservice\": \"not-a-hash\"}");
        MockServerWebExchange exchange = exchange(toolsCall("7", TOOL));
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter("enforce", pins, true).filter(exchange, chain(forwarded)).block();

        assertNull(forwarded.get(), "an invalid pin file must deny every tool in enforce mode");
        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        assertEquals(McpJsonRpc.ACCESS_DENIED_CODE, json(exchange).at("/error/code").asInt());
        List<String> errors = messages(Level.ERROR);
        assertEquals(1, errors.size(), logs.list.toString());
        assertTrue(errors.get(0).contains("ZWEAG739"), errors.toString());
    }

    @Test
    void givenNotificationInEnforceMode_whenToolCall_then403WithoutBody() {
        recordTool();
        McpMessage notification = new McpMessage(McpMessage.Kind.NOTIFICATION, McpMessageParser.METHOD_TOOLS_CALL,
            null, TOOL, "session-1", null);
        MockServerWebExchange exchange = exchange(notification);
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter("enforce", null, false).filter(exchange, chain(forwarded)).block();

        assertNull(forwarded.get());
        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        assertEquals("", exchange.getResponse().getBodyAsString().block());
        assertEquals(1, messages(Level.INFO).size(), logs.list.toString());
    }

    @Test
    void givenPinningOn_whenOtherMethodThanToolsCall_thenRequestIsForwardedWithoutPinAttribute() {
        recordTool();
        McpMessage resourcesRead = new McpMessage(McpMessage.Kind.REQUEST, "resources/read", "7", null,
            "session-1", null);
        MockServerWebExchange exchange = exchange(resourcesRead);
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter("enforce", null, false).filter(exchange, chain(forwarded)).block();

        assertNotNull(forwarded.get());
        assertNull(attribute(exchange, PIN_ATTRIBUTE));
        assertTrue(logs.list.isEmpty(), logs.list.toString());
    }

    @Test
    void givenFailedAuthentication_whenToolCall_thenRequestIsForwardedWithoutPinAttribute() {
        recordTool();
        MockServerWebExchange exchange = exchange(toolsCall("7", TOOL));
        exchange.getResponse().getHeaders().set(ApimlConstants.AUTH_FAIL_HEADER, "true");
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter("enforce", null, false).filter(exchange, chain(forwarded)).block();

        assertNotNull(forwarded.get(), "the failed authentication is answered by McpAuthFailureFilterFactory");
        assertNull(attribute(exchange, PIN_ATTRIBUTE));
        assertTrue(logs.list.isEmpty(), logs.list.toString());
    }

    @Test
    void givenNoParsedMessage_whenFilterRuns_thenRequestIsForwardedUnchanged() {
        MockServerWebExchange exchange = exchange(null);
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter("enforce", null, false).filter(exchange, chain(forwarded)).block();

        assertNotNull(forwarded.get());
        assertNull(attribute(exchange, PIN_ATTRIBUTE));
        assertTrue(logs.list.isEmpty(), logs.list.toString());
    }

    @Test
    void givenEmptyToolName_whenToolCall_thenRequestIsForwardedUnchanged() {
        recordTool();
        MockServerWebExchange exchange = exchange(toolsCall("7", " "));
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        filter("enforce", null, false).filter(exchange, chain(forwarded)).block();

        assertNotNull(forwarded.get());
        assertNull(attribute(exchange, PIN_ATTRIBUTE));
        assertTrue(logs.list.isEmpty(), logs.list.toString());
    }

    @Test
    void givenPinnedToolAndFailingChain_whenToolCall_thenErrorPropagates() {
        recordTool();
        String pins = matchingPinFile();
        MockServerWebExchange exchange = exchange(toolsCall("7", TOOL));
        GatewayFilterChain failing = mock(GatewayFilterChain.class);
        when(failing.filter(any())).thenReturn(Mono.error(new IllegalStateException("upstream failed")));

        GatewayFilter enforceFilter = filter("enforce", pins, false);
        Mono<Void> filtered = enforceFilter.filter(exchange, failing);
        IllegalStateException error = assertThrows(IllegalStateException.class, filtered::block);

        assertEquals("upstream failed", error.getMessage());
        verify(failing).filter(any());
    }

    @Test
    void givenBlankServiceIdInConfig_whenToolCall_thenRequestIsForwardedUnchanged() {
        recordTool();
        McpPinningFilterFactory.Config config = new McpPinningFilterFactory.Config();
        MockServerWebExchange exchange = exchange(toolsCall("7", TOOL));
        AtomicReference<MockServerWebExchange> forwarded = new AtomicReference<>();

        new McpPinningFilterFactory(pinning("enforce", null, false), messageService,
            new McpAuditLog(McpAuditProperties.defaults())).apply(config)
            .filter(exchange, chain(forwarded)).block();

        assertNotNull(forwarded.get());
        assertNull(attribute(exchange, PIN_ATTRIBUTE));
        assertTrue(logs.list.isEmpty(), logs.list.toString());
    }

}
