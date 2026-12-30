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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpResponse;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.zowe.apiml.gateway.mcp.McpAuditLog;
import org.zowe.apiml.gateway.mcp.McpAuditProperties;
import org.zowe.apiml.gateway.mcp.McpAuthorizationProperties;
import org.zowe.apiml.gateway.mcp.McpAuthorizer;
import org.zowe.apiml.gateway.mcp.McpMessage;
import org.zowe.apiml.gateway.mcp.McpMessageParser;
import org.zowe.apiml.gateway.mcp.McpPinningProperties;
import org.zowe.apiml.gateway.mcp.McpPolicyEngine;
import org.zowe.apiml.gateway.mcp.McpPolicyEnforcement;
import org.zowe.apiml.gateway.mcp.McpPolicyProperties;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Filtering of the {@code tools/list} responses of MCP-enabled services by the embedded policy
 * engine (decision G6 of #5108): a tool a rule without {@code when} conditions denies is removed
 * from the list (JSON and Server-Sent Events responses), a conditionally denied tool stays
 * listed, the response stays byte-identical with the switch off, and other list responses are
 * never filtered by the policy.
 */
class McpPolicyListFilteringTest {

    private static final String PATH = "/mcpservice/mcp";
    private static final String SERVICE_ID = "mcpservice";
    private static final String USER_ID = "USER1";
    private static final String TOOLS_BODY = "{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"tools\":["
        + "{\"name\":\"weather\",\"title\":\"Weather\",\"description\":\"Forecast\","
        + "\"inputSchema\":{\"type\":\"object\"}},"
        + "{\"name\":\"admin\",\"title\":\"Admin\",\"description\":\"Administration\","
        + "\"inputSchema\":{\"type\":\"object\"}}],\"nextCursor\":\"c1\",\"ttl\":100}}";

    private static final String POLICY = """
        version: 1
        defaultEffect: allow
        rules:
          - id: deny-admin
            effect: deny
            match:
              service: mcpservice
              tool: admin
          - id: deny-weather-heavy
            effect: deny
            match:
              tool: weather
            when:
              - pointer: /heavy
                equals: "true"
          - id: deny-secret-resource
            effect: deny
            match:
              tool: secret://vault
        """;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final YamlMessageService messageService = new YamlMessageService("/gateway-log-messages.yml");
    private final McpToolRegistry registry = new McpToolRegistry(objectMapper);
    private final List<Path> files = new ArrayList<>();

    private SafResourceAccessVerifying saf;

    @BeforeEach
    void setUp() {
        saf = mock(SafResourceAccessVerifying.class);
    }

    @AfterEach
    void tearDown() {
        for (Path file : files) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                // the temporary policy files are removed on a best effort basis
            }
        }
    }

    private McpPolicyEnforcement policy(boolean enabled, String content) {
        String file = null;
        if (content != null) {
            try {
                Path path = Files.createTempFile("mcp-policy", ".yml");
                Files.writeString(path, content);
                files.add(path);
                file = path.toString();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
        return new McpPolicyEnforcement(new McpPolicyEngine(new McpPolicyProperties(enabled, file), messageService),
            messageService, new McpAuditLog(McpAuditProperties.defaults()));
    }

    private GatewayFilter filter(boolean policyEnabled, String policyContent, boolean authorizationEnabled) {
        McpToolPinning pinning = new McpToolPinning(McpPinningProperties.defaults(), registry, objectMapper,
            messageService);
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
            policy(policyEnabled, policyContent)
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

    @Test
    void givenUnconditionalDenyRule_whenToolsListJson_thenTheDeniedToolIsRemovedAndTheOtherKept() {
        MockServerWebExchange exchange = exchange(list(McpMessageParser.METHOD_TOOLS_LIST));

        filter(true, POLICY, false)
            .filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, TOOLS_BODY)).block();

        JsonNode result = readTree(responseBody(exchange)).get("result");
        assertEquals(1, result.get("tools").size(), result.toString());
        assertEquals("weather", result.at("/tools/0/name").asText());
        assertEquals("c1", result.get("nextCursor").asText());
        assertEquals(100, result.get("ttl").asInt());
        assertNull(exchange.getResponse().getHeaders().getFirst(HttpHeaders.CONTENT_LENGTH));
        assertEquals(2, registry.getTools(SERVICE_ID).size(), "the registry sees the unfiltered tools list");
        verifyNoInteractions(saf);
    }

    @Test
    void givenUnconditionalDenyRule_whenToolsListSse_thenTheDeniedToolIsRemovedAndEventsKept() {
        String progressEvent = """
            event: message
            data: {"jsonrpc":"2.0","method":"notifications/progress","params":{"progress":1}}

            """;
        String body = progressEvent + "event: message\ndata: " + TOOLS_BODY + "\n\n";
        MockServerWebExchange exchange = exchange(list(McpMessageParser.METHOD_TOOLS_LIST));

        filter(true, POLICY, false)
            .filter(exchange, writeResponse(HttpStatus.OK, MediaType.TEXT_EVENT_STREAM, body)).block();

        String response = responseBody(exchange);
        assertTrue(response.startsWith(progressEvent), response);
        assertTrue(response.contains("\"name\":\"weather\""), response);
        assertFalse(response.contains("\"name\":\"admin\""), response);
        assertTrue(response.contains("\"nextCursor\":\"c1\""), response);
        assertTrue(response.endsWith("\n\n"), response);
    }

    @Test
    void givenConditionalDenyRule_whenToolsList_thenTheConditionallyDeniedToolStaysListed() {
        MockServerWebExchange exchange = exchange(list(McpMessageParser.METHOD_TOOLS_LIST));

        filter(true, POLICY, false)
            .filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, TOOLS_BODY)).block();

        JsonNode result = readTree(responseBody(exchange)).get("result");
        assertEquals(1, result.get("tools").size(), result.toString());
        assertEquals("weather", result.at("/tools/0/name").asText(),
            "the tool denied only by a rule with a when condition stays listed");
    }

    @Test
    void givenAbsentConditionDenyRule_whenToolsList_thenTheConditionallyDeniedToolStaysListed() {
        String policy = """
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
        MockServerWebExchange exchange = exchange(list(McpMessageParser.METHOD_TOOLS_LIST));

        filter(true, policy, false)
            .filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, TOOLS_BODY)).block();

        JsonNode tools = readTree(responseBody(exchange)).at("/result/tools");
        assertEquals(2, tools.size(), tools.toString());
        assertEquals("weather", tools.at("/0/name").asText());
        assertEquals("admin", tools.at("/1/name").asText(),
            "a rule with a when condition matches the no-arguments evaluation, but the tool stays listed");
        verifyNoInteractions(saf);
    }

    @Test
    void givenOnlyAllowingRules_whenToolsList_thenTheResponseBodyIsUnchanged() {
        String policy = """
            version: 1
            defaultEffect: allow
            rules:
              - id: deny-other
                effect: deny
                match:
                  tool: other
            """;
        String body = "{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"tools\":["
            + "{\"name\":\"weather\",\"inputSchema\":{\"type\":\"object\"}}]}}";
        MockServerWebExchange exchange = exchange(list(McpMessageParser.METHOD_TOOLS_LIST));

        filter(true, policy, false)
            .filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, body)).block();

        // the decorator removes the content length of every response it filters, the bytes stay
        assertEquals(body, responseBody(exchange));
    }

    @Test
    void givenPolicyOff_whenToolsList_thenResponseIsByteIdentical() {
        MockServerWebExchange exchange = exchange(list(McpMessageParser.METHOD_TOOLS_LIST));

        filter(false, POLICY, false)
            .filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, TOOLS_BODY)).block();

        assertEquals(TOOLS_BODY, responseBody(exchange));
        assertEquals(String.valueOf(TOOLS_BODY.getBytes(StandardCharsets.UTF_8).length),
            exchange.getResponse().getHeaders().getFirst(HttpHeaders.CONTENT_LENGTH));
        assertEquals(2, registry.getTools(SERVICE_ID).size());
        verifyNoInteractions(saf);
    }

    @Test
    void givenPolicyOn_whenResourcesList_thenResponseIsRelayedUnchanged() {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"resources\":["
            + "{\"uri\":\"secret://vault\"},{\"uri\":\"file:///a\"}]}}";
        MockServerWebExchange exchange = exchange(list(McpMessageParser.METHOD_RESOURCES_LIST));

        filter(true, POLICY, false)
            .filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, body)).block();

        assertEquals(body, responseBody(exchange),
            "the policy filters tools/list only; resources are filtered by the SAF authorization");
        verifyNoInteractions(saf);
    }

    @Test
    void givenPolicyAndAuthorizationOn_whenToolsList_thenBothTheSafAndPolicyDecisionsApply() {
        when(saf.hasSafResourceAccess(org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.eq("ZOWE"),
            org.mockito.ArgumentMatchers.eq("APIML.MCP.MCPSERVICE.WEATHER"),
            org.mockito.ArgumentMatchers.eq("READ"))).thenReturn(false);
        MockServerWebExchange exchange = exchange(list(McpMessageParser.METHOD_TOOLS_LIST));

        filter(true, POLICY, true)
            .filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, TOOLS_BODY)).block();

        JsonNode result = readTree(responseBody(exchange)).get("result");
        assertEquals(0, result.get("tools").size(), result.toString());
        // weather is denied by SAF, admin by the policy
        assertEquals(2, registry.getTools(SERVICE_ID).size());
    }

}
