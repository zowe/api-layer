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
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpResponse;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.zowe.apiml.gateway.mcp.McpAuthorizationProperties;
import org.zowe.apiml.gateway.mcp.McpPolicyTestSupport;
import org.zowe.apiml.gateway.mcp.McpAuthorizer;
import org.zowe.apiml.gateway.mcp.McpJsonRpc;
import org.zowe.apiml.gateway.mcp.McpMessage;
import org.zowe.apiml.gateway.mcp.McpMessageParser;
import org.zowe.apiml.gateway.mcp.McpPinningProperties;
import org.zowe.apiml.gateway.mcp.McpRequestUserId;
import org.zowe.apiml.gateway.mcp.McpResponseProperties;
import org.zowe.apiml.gateway.mcp.McpToolPinning;
import org.zowe.apiml.gateway.mcp.McpToolRegistry;
import org.zowe.apiml.message.yaml.YamlMessageService;
import org.zowe.apiml.security.common.auth.saf.SafResourceAccessVerifying;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Filtering of the {@code tools/list} responses of MCP-enabled services by the pinning of the tool
 * definitions (decision G2 of #5108): the changed and unpinned tools are removed in
 * {@code enforce} mode (JSON and Server-Sent Events responses), the response stays byte-identical
 * in {@code warn} and {@code off} modes, and other list responses are never touched by the pinning.
 */
class McpToolPinningListFilteringTest {

    private static final String PATH = "/mcpservice/mcp";
    private static final String SERVICE_ID = "mcpservice";
    private static final String USER_ID = "USER1";
    private static final String PROFILE_PREFIX = "APIML.MCP.MCPSERVICE.";
    private static final String TOOLS_BODY = "{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"tools\":["
        + "{\"name\":\"weather\",\"title\":\"Weather\",\"description\":\"Forecast\","
        + "\"inputSchema\":{\"type\":\"object\"}},"
        + "{\"name\":\"admin\",\"title\":\"Admin\",\"description\":\"Administration\","
        + "\"inputSchema\":{\"type\":\"object\"}}],\"nextCursor\":\"c1\",\"ttl\":100}}";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final McpToolRegistry registry = new McpToolRegistry(objectMapper);
    private final YamlMessageService messageService = new YamlMessageService("/gateway-log-messages.yml");
    private final List<Path> files = new ArrayList<>();

    private SafResourceAccessVerifying saf;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        saf = mock(SafResourceAccessVerifying.class);
        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(McpToolPinning.class)).addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(McpToolPinning.class)).detachAppender(logs);
        for (Path file : files) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                // the temporary pin files are removed on a best effort basis
            }
        }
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

    private String definitionHash(String toolName) {
        try {
            McpToolRegistry scratch = new McpToolRegistry(objectMapper);
            scratch.recordPage(SERVICE_ID, null, objectMapper.readTree(TOOLS_BODY).get(McpJsonRpc.FIELD_RESULT));
            return scratch.getTools(SERVICE_ID).get(toolName).definitionHash();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * @return pin file that pins weather to its listed definition and admin to another hash
     */
    private String pinFileWithChangedAdmin() {
        return pinFile("{\"" + SERVICE_ID + "\": {\"weather\": \"" + definitionHash("weather")
            + "\", \"admin\": \"" + "0".repeat(64) + "\"}}");
    }

    private GatewayFilter filter(String mode, String file, boolean trustOnFirstUse, boolean authorizationEnabled) {
        McpToolPinning pinning = new McpToolPinning(new McpPinningProperties(mode, file, trustOnFirstUse),
            registry, objectMapper, messageService);
        McpToolRegistryFilterFactory.Config config = new McpToolRegistryFilterFactory.Config();
        config.setServiceId(SERVICE_ID);
        return new McpToolRegistryFilterFactory(
            registry,
            new McpResponseProperties(1048576),
            objectMapper,
            messageService,
            new McpAuthorizationProperties(authorizationEnabled),
            new McpAuthorizer(saf, "ZOWE", "APIML."),
            pinning,
            McpPolicyTestSupport.disabled(messageService)
        ).apply(config);
    }

    private static McpMessage list(String method) {
        return new McpMessage(McpMessage.Kind.REQUEST, method, "7", null, "session-1", "2025-11-25", null);
    }

    private static MockServerWebExchange exchange(McpMessage message) {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.post(PATH).build());
        exchange.getAttributes().put(McpMessage.EXCHANGE_ATTRIBUTE, message);
        McpRequestUserId.recordOn(exchange, USER_ID);
        return exchange;
    }

    private static GatewayFilterChain writeResponse(HttpStatus status, MediaType contentType, String body) {
        return exchange -> {
            exchange.getResponse().setStatusCode(status);
            exchange.getResponse().getHeaders().setContentType(contentType);
            exchange.getResponse().getHeaders().set(HttpHeaders.CONTENT_LENGTH,
                String.valueOf(body.getBytes(StandardCharsets.UTF_8).length));
            return exchange.getResponse().writeWith(Mono.just(
                exchange.getResponse().bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8))));
        };
    }

    private static String responseBody(MockServerWebExchange exchange) {
        return ((MockServerHttpResponse) exchange.getResponse()).getBodyAsString().block();
    }

    private JsonNode readTree(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private List<String> messages(Level level) {
        return logs.list.stream()
            .filter(event -> event.getLevel() == level)
            .map(ILoggingEvent::getFormattedMessage)
            .toList();
    }

    @Test
    void givenChangedToolInEnforceMode_whenToolsListJson_thenChangedToolIsRemovedAndPinnedToolKept() {
        MockServerWebExchange exchange = exchange(list(McpMessageParser.METHOD_TOOLS_LIST));

        filter("enforce", pinFileWithChangedAdmin(), true, false)
            .filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, TOOLS_BODY)).block();

        JsonNode json = readTree(responseBody(exchange));
        assertEquals("2.0", json.get("jsonrpc").asText());
        assertEquals(7, json.get("id").asInt());
        JsonNode result = json.get("result");
        assertEquals(1, result.get("tools").size(), json.toString());
        assertEquals("weather", result.at("/tools/0/name").asText());
        assertEquals("c1", result.get("nextCursor").asText());
        assertEquals(100, result.get("ttl").asInt());
        assertNull(exchange.getResponse().getHeaders().getFirst(HttpHeaders.CONTENT_LENGTH));
        assertEquals(2, registry.getTools(SERVICE_ID).size(), "the registry sees the unfiltered tools list");
        verifyNoInteractions(saf);
        List<String> warnings = messages(Level.WARN);
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("ZWEAG737"), warnings.toString());
        assertTrue(warnings.get(0).contains("admin"), warnings.toString());
    }

    @Test
    void givenChangedToolInEnforceMode_whenToolsListSse_thenChangedToolIsRemovedAndEventsKept() {
        String progressEvent = """
            event: message
            data: {"jsonrpc":"2.0","method":"notifications/progress","params":{"progress":1}}

            """;
        String body = progressEvent + "event: message\ndata: " + TOOLS_BODY + "\n\n";
        MockServerWebExchange exchange = exchange(list(McpMessageParser.METHOD_TOOLS_LIST));

        filter("enforce", pinFileWithChangedAdmin(), true, false)
            .filter(exchange, writeResponse(HttpStatus.OK, MediaType.TEXT_EVENT_STREAM, body)).block();

        String response = responseBody(exchange);
        assertTrue(response.startsWith(progressEvent), response);
        assertTrue(response.contains("\"name\":\"weather\""), response);
        assertFalse(response.contains("\"name\":\"admin\""), response);
        assertTrue(response.contains("\"nextCursor\":\"c1\""), response);
        assertTrue(response.endsWith("\n\n"), response);
    }

    @Test
    void givenUnpinnedToolsInEnforceMode_whenTrustOnFirstUseOff_thenEveryToolIsRemoved() {
        MockServerWebExchange exchange = exchange(list(McpMessageParser.METHOD_TOOLS_LIST));

        filter("enforce", null, false, false)
            .filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, TOOLS_BODY)).block();

        JsonNode result = readTree(responseBody(exchange)).get("result");
        assertTrue(result.get("tools").isArray());
        assertEquals(0, result.get("tools").size(), result.toString());
        assertEquals("c1", result.get("nextCursor").asText());
        assertEquals(2, registry.getTools(SERVICE_ID).size(), "the registry sees the unfiltered tools list");
        assertEquals(2, messages(Level.WARN).size(), logs.list.toString());
    }

    @Test
    void givenPinnedToolsInEnforceMode_whenToolsList_thenToolsAreKept() {
        MockServerWebExchange exchange = exchange(list(McpMessageParser.METHOD_TOOLS_LIST));
        String pins = pinFile("{\"" + SERVICE_ID + "\": {\"weather\": \"" + definitionHash("weather")
            + "\", \"admin\": \"" + definitionHash("admin") + "\"}}");

        filter("enforce", pins, false, false)
            .filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, TOOLS_BODY)).block();

        JsonNode result = readTree(responseBody(exchange)).get("result");
        assertEquals(2, result.get("tools").size(), result.toString());
        assertTrue(messages(Level.WARN).isEmpty(), logs.list.toString());
    }

    @Test
    void givenChangedToolInWarnMode_whenToolsList_thenResponseIsByteIdenticalAndWarnedOnce() {
        MockServerWebExchange exchange = exchange(list(McpMessageParser.METHOD_TOOLS_LIST));

        filter("warn", pinFileWithChangedAdmin(), true, false)
            .filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, TOOLS_BODY)).block();

        assertEquals(TOOLS_BODY, responseBody(exchange));
        assertEquals(String.valueOf(TOOLS_BODY.getBytes(StandardCharsets.UTF_8).length),
            exchange.getResponse().getHeaders().getFirst(HttpHeaders.CONTENT_LENGTH));
        List<String> warnings = messages(Level.WARN);
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("admin"), warnings.toString());
        verifyNoInteractions(saf);
    }

    @Test
    void givenChangedToolAndPinningOff_whenToolsList_thenResponseIsByteIdenticalWithoutWarnings() {
        MockServerWebExchange exchange = exchange(list(McpMessageParser.METHOD_TOOLS_LIST));

        filter("off", pinFileWithChangedAdmin(), true, false)
            .filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, TOOLS_BODY)).block();

        assertEquals(TOOLS_BODY, responseBody(exchange));
        assertTrue(logs.list.isEmpty(), logs.list.toString());
        assertEquals(2, registry.getTools(SERVICE_ID).size());
        verifyNoInteractions(saf);
    }

    @Test
    void givenEnforceAndAuthorizationOn_whenToolsList_thenBothSafAndPinDecisionsApply() {
        when(saf.hasSafResourceAccess(any(), eq("ZOWE"), eq(PROFILE_PREFIX + "ADMIN"), eq("READ")))
            .thenReturn(true);
        MockServerWebExchange exchange = exchange(list(McpMessageParser.METHOD_TOOLS_LIST));

        filter("enforce", pinFileWithChangedAdmin(), true, true)
            .filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, TOOLS_BODY)).block();

        JsonNode result = readTree(responseBody(exchange)).get("result");
        assertEquals(0, result.get("tools").size(), result.toString());
        // weather is allowed by SAF but pinned, admin is denied by SAF and changed
        assertEquals(2, registry.getTools(SERVICE_ID).size());
    }

    @Test
    void givenEnforceMode_whenResourcesList_thenResponseIsRelayedUnchangedWithoutSafOrFiltering() {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"resources\":[{\"uri\":\"file:///a\"}]}}";
        MockServerWebExchange exchange = exchange(list(McpMessageParser.METHOD_RESOURCES_LIST));

        filter("enforce", null, false, false)
            .filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, body)).block();

        assertEquals(body, responseBody(exchange));
        verifyNoInteractions(saf);
        assertTrue(logs.list.isEmpty(), logs.list.toString());
    }

    @Test
    void givenEnforceMode_whenToolsListIsUndecodable_thenResponseFailsClosed() {
        String body = "not an mcp response";
        MockServerWebExchange exchange = exchange(list(McpMessageParser.METHOD_TOOLS_LIST));

        filter("enforce", null, true, false)
            .filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, body)).block();

        String response = responseBody(exchange);
        assertTrue(response.contains(String.valueOf(McpJsonRpc.INTERNAL_ERROR_CODE)), response);
        assertFalse(response.contains("not an mcp response"), response);
    }

    @Test
    void givenPinningOff_whenToolsListCannotBeDecoded_thenResponseIsRelayedUnchanged() {
        String body = "not an mcp response";
        MockServerWebExchange exchange = exchange(list(McpMessageParser.METHOD_TOOLS_LIST));

        filter("off", null, true, false)
            .filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, body)).block();

        assertEquals(body, responseBody(exchange));
    }

}
