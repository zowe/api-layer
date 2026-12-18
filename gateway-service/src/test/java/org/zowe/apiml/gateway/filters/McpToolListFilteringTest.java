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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.NettyWriteResponseFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpResponse;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.core.Authentication;
import org.zowe.apiml.gateway.mcp.McpAuthorizationProperties;
import org.zowe.apiml.gateway.mcp.McpPolicyTestSupport;
import org.zowe.apiml.gateway.mcp.McpAuthorizer;
import org.zowe.apiml.gateway.mcp.McpMessage;
import org.zowe.apiml.gateway.mcp.McpMessageParser;
import org.zowe.apiml.gateway.mcp.McpPinningProperties;
import org.zowe.apiml.gateway.mcp.McpRequestUserId;
import org.zowe.apiml.gateway.mcp.McpResponseProperties;
import org.zowe.apiml.gateway.mcp.McpTool;
import org.zowe.apiml.gateway.mcp.McpToolPinning;
import org.zowe.apiml.gateway.mcp.McpToolRegistry;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.message.yaml.YamlMessageService;
import org.zowe.apiml.security.common.auth.saf.SafResourceAccessVerifying;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class McpToolListFilteringTest {

    private static final String PATH = "/mcpservice/mcp";
    private static final String SERVICE_ID = "Service1";
    private static final String USER_ID = "USER1";
    private static final String PROFILE_PREFIX = "APIML.MCP.SERVICE1.";

    private static final String TOOLS_BODY = "{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"tools\":["
        + "{\"name\":\"weather\",\"title\":\"Weather\",\"description\":\"Forecast\","
        + "\"inputSchema\":{\"type\":\"object\",\"properties\":{\"city\":{\"type\":\"string\"}}}},"
        + "{\"name\":\"admin\",\"title\":\"Admin\",\"description\":\"Administration\","
        + "\"inputSchema\":{\"type\":\"object\"}}],"
        + "\"nextCursor\":\"c1\",\"ttl\":100}}";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final McpToolRegistry registry = new McpToolRegistry(objectMapper);

    private SafResourceAccessVerifying saf;
    private MessageService messageService;

    @BeforeEach
    void setUp() {
        saf = mock(SafResourceAccessVerifying.class);
        messageService = spy(new YamlMessageService("/gateway-log-messages.yml"));
    }

    private void allowTool(String tool) {
        when(saf.hasSafResourceAccess(any(), eq("ZOWE"), eq(PROFILE_PREFIX + tool.toUpperCase(Locale.ROOT)),
            eq("READ")))
            .thenReturn(true);
    }

    private GatewayFilter filter(boolean enabled) {
        return filter(enabled, 1048576);
    }

    private GatewayFilter filter(boolean enabled, int maxResponseBodySize) {
        McpToolRegistryFilterFactory.Config config = new McpToolRegistryFilterFactory.Config();
        config.setServiceId(SERVICE_ID);
        return new McpToolRegistryFilterFactory(
            registry,
            new McpResponseProperties(maxResponseBodySize),
            objectMapper,
            messageService,
            new McpAuthorizationProperties(enabled),
            new McpAuthorizer(saf, "ZOWE", "APIML."),
            new McpToolPinning(McpPinningProperties.defaults(), registry, objectMapper, messageService),
            McpPolicyTestSupport.disabled(messageService)
        ).apply(config);
    }

    private static McpMessage toolsList(String rawId, String cursor) {
        return new McpMessage(McpMessage.Kind.REQUEST, McpMessageParser.METHOD_TOOLS_LIST, rawId, null,
            "session-1", "2025-11-25", cursor);
    }

    private static MockServerWebExchange exchange(McpMessage message, String userId) {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.post(PATH).build());
        if (message != null) {
            exchange.getAttributes().put(McpMessage.EXCHANGE_ATTRIBUTE, message);
        }
        if (userId != null) {
            McpRequestUserId.recordOn(exchange, userId);
        }
        return exchange;
    }

    private static MockServerWebExchange toolsListExchange() {
        return exchange(toolsList("7", null), USER_ID);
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
    void givenMcpRouteFilter_whenApplied_thenItRunsBeforeTheGatewayWritesTheResponse() {
        GatewayFilter applied = filter(true);

        assertTrue(applied instanceof Ordered, "the response decorator must be ordered");
        assertTrue(((Ordered) applied).getOrder() < NettyWriteResponseFilter.WRITE_RESPONSE_FILTER_ORDER,
            "the decorator must wrap the response before the Gateway writes it");
    }

    @Nested
    class WhenToolsAreFiltered {

        @Test
        void givenMixedTools_whenAuthorizationEnabled_thenDeniedToolIsRemovedFromJsonResponse() {
            allowTool("weather");
            MockServerWebExchange exchange = toolsListExchange();

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, TOOLS_BODY))
                .block();

            JsonNode json = readTree(responseBody(exchange));
            assertEquals("2.0", json.get("jsonrpc").asText());
            assertEquals(7, json.get("id").asInt());
            JsonNode result = json.get("result");
            assertEquals(1, result.get("tools").size());
            assertEquals("weather", result.get("tools").get(0).get("name").asText());
            assertEquals("Weather", result.get("tools").get(0).get("title").asText());
            assertEquals("c1", result.get("nextCursor").asText());
            assertEquals(100, result.get("ttl").asInt());
            assertNull(exchange.getResponse().getHeaders().getFirst(HttpHeaders.CONTENT_LENGTH));
        }

        @Test
        void givenMixedTools_whenAuthorizationEnabled_thenOneSafDecisionPerToolPerResponse() {
            allowTool("weather");
            MockServerWebExchange exchange = toolsListExchange();

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, TOOLS_BODY))
                .block();

            verify(saf).hasSafResourceAccess(any(), eq("ZOWE"), eq(PROFILE_PREFIX + "WEATHER"), eq("READ"));
            verify(saf).hasSafResourceAccess(any(), eq("ZOWE"), eq(PROFILE_PREFIX + "ADMIN"), eq("READ"));
            verifyNoMoreInteractions(saf);
        }

        @Test
        void givenMixedTools_whenAuthorizationEnabled_thenSafIsCheckedForTheRecordedUserId() {
            allowTool("weather");
            MockServerWebExchange exchange = toolsListExchange();
            AtomicReference<Authentication> authentication = new AtomicReference<>();
            org.mockito.Mockito.doAnswer(answer -> {
                authentication.set(answer.getArgument(0));
                return PROFILE_PREFIX.concat("WEATHER").equals(answer.getArgument(2));
            }).when(saf).hasSafResourceAccess(any(), anyString(), anyString(), anyString());

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, TOOLS_BODY))
                .block();

            assertEquals(USER_ID, authentication.get().getName());
            assertTrue(responseBody(exchange).contains("\"name\":\"weather\""));
            assertFalse(responseBody(exchange).contains("\"name\":\"admin\""));
        }

        @Test
        void givenDuplicateToolEntries_whenAuthorizationEnabled_thenSafIsAskedOncePerTool() {
            allowTool("weather");
            String body = "{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"tools\":["
                + "{\"name\":\"weather\"},{\"name\":\"weather\"},{\"name\":\"admin\"}]}}";
            MockServerWebExchange exchange = toolsListExchange();

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, body)).block();

            JsonNode tools = readTree(responseBody(exchange)).get("result").get("tools");
            assertEquals(2, tools.size());
            assertEquals("weather", tools.get(0).get("name").asText());
            assertEquals("weather", tools.get(1).get("name").asText());
            verify(saf, times(1)).hasSafResourceAccess(any(), eq("ZOWE"),
                eq(PROFILE_PREFIX + "WEATHER"), eq("READ"));
            verify(saf, times(1)).hasSafResourceAccess(any(), eq("ZOWE"),
                eq(PROFILE_PREFIX + "ADMIN"), eq("READ"));
            verifyNoMoreInteractions(saf);
        }

        @Test
        void givenMixedToolsInSseResponse_whenAuthorizationEnabled_thenDeniedToolIsRemovedAndOtherEventsKept() {
            allowTool("weather");
            String progressEvent = """
                event: message
                data: {"jsonrpc":"2.0","method":"notifications/progress","params":{"progress":1}}

                """;
            String body = progressEvent + "event: message\ndata: " + TOOLS_BODY + "\n\n";
            MockServerWebExchange exchange = toolsListExchange();

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.TEXT_EVENT_STREAM, body)).block();

            String response = responseBody(exchange);
            assertTrue(response.startsWith(progressEvent), response);
            assertTrue(response.contains("\"name\":\"weather\""), response);
            assertFalse(response.contains("\"name\":\"admin\""), response);
            assertTrue(response.contains("\"nextCursor\":\"c1\""), response);
            assertTrue(response.endsWith("\n\n"), response);
        }

        @Test
        void givenAllToolsDenied_whenAuthorizationEnabled_thenToolsArrayIsEmptyAndCursorKept() {
            MockServerWebExchange exchange = exchange(toolsList("7", null), USER_ID);
            String body = "{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"tools\":[{"
                + "\"name\":\"admin\",\"inputSchema\":{\"type\":\"object\"}}],\"nextCursor\":\"c2\"}}";

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, body)).block();

            JsonNode result = readTree(responseBody(exchange)).get("result");
            assertTrue(result.get("tools").isArray());
            assertEquals(0, result.get("tools").size());
            assertEquals("c2", result.get("nextCursor").asText());
        }

        @Test
        void givenPaginatedToolsListRequest_whenAuthorizationEnabled_thenCursorAndFilteredToolAreKept() {
            allowTool("weather");
            MockServerWebExchange exchange = exchange(toolsList("7", "c1"), USER_ID);

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, TOOLS_BODY))
                .block();

            JsonNode result = readTree(responseBody(exchange)).get("result");
            assertEquals("c1", result.get("nextCursor").asText());
            assertEquals(1, result.get("tools").size());
            assertEquals("weather", result.get("tools").get(0).get("name").asText());
        }

        @Test
        void givenMixedTools_whenAuthorizationEnabled_thenRegistrySeesUnfilteredList() {
            allowTool("weather");
            MockServerWebExchange exchange = toolsListExchange();

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, TOOLS_BODY))
                .block();

            assertFalse(responseBody(exchange).contains("\"name\":\"admin\""));
            Map<String, McpTool> tools = registry.getTools(SERVICE_ID);
            assertEquals(2, tools.size());
            assertTrue(tools.containsKey("weather"));
            assertTrue(tools.containsKey("admin"));
        }

        @Test
        void givenMissingUserId_whenAuthorizationEnabled_thenEveryToolIsDeniedWithoutCallingSaf() {
            MockServerWebExchange exchange = exchange(toolsList("7", null), null);

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, TOOLS_BODY))
                .block();

            JsonNode result = readTree(responseBody(exchange)).get("result");
            assertEquals(0, result.get("tools").size());
            verifyNoInteractions(saf);
        }

        @Test
        void givenUserIdRecordedByDownstreamFilter_whenAuthorizationEnabled_thenFilteringUsesThatUserId() {
            allowTool("weather");
            MockServerWebExchange exchange = exchange(toolsList("7", null), null);
            GatewayFilterChain chain = chainExchange -> {
                McpRequestUserId.recordOn(chainExchange, USER_ID);
                return writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, TOOLS_BODY).filter(chainExchange);
            };

            filter(true).filter(exchange, chain).block();

            JsonNode result = readTree(responseBody(exchange)).get("result");
            assertEquals(1, result.get("tools").size());
            assertEquals("weather", result.get("tools").get(0).get("name").asText());
        }

        @Test
        void givenSafProviderThrows_whenAuthorizationEnabled_thenEveryToolIsDenied() {
            when(saf.hasSafResourceAccess(any(), anyString(), anyString(), anyString()))
                .thenThrow(new IllegalStateException("SAF is unavailable"));
            MockServerWebExchange exchange = toolsListExchange();

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, TOOLS_BODY))
                .block();

            JsonNode result = readTree(responseBody(exchange)).get("result");
            assertEquals(0, result.get("tools").size());
        }

        @Test
        void givenToolEntryWithoutName_whenAuthorizationEnabled_thenEntryIsRemoved() {
            allowTool("weather");
            String body = "{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"tools\":["
                + "{\"name\":\"weather\"},{\"title\":\"nameless\"},{\"name\":\"\"}]}}";
            MockServerWebExchange exchange = toolsListExchange();

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, body)).block();

            JsonNode tools = readTree(responseBody(exchange)).get("result").get("tools");
            assertEquals(1, tools.size());
            assertEquals("weather", tools.get(0).get("name").asText());
            verify(saf, times(1)).hasSafResourceAccess(any(), anyString(), anyString(), anyString());
        }

        @Test
        void givenServerErrorResponse_whenAuthorizationEnabled_thenResponseIsRelayedUnchanged() {
            String body = "{\"jsonrpc\":\"2.0\",\"id\":7,\"error\":{\"code\":-32601,\"message\":\"Method not found\"}}";
            MockServerWebExchange exchange = toolsListExchange();

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, body)).block();

            assertEquals(body, responseBody(exchange));
            verifyNoInteractions(saf);
        }

    }

    @Nested
    class WhenTheResponseMustFailClosed {

        @Test
        void givenUndecodableJsonResponse_whenAuthorizationEnabled_thenClientReceivesInternalErrorAndWarning() {
            allowTool("weather");
            MockServerWebExchange exchange = toolsListExchange();

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, "not-json"))
                .block();

            String body = responseBody(exchange);
            JsonNode json = readTree(body);
            assertEquals(-32603, json.get("error").get("code").asInt());
            assertEquals("Internal error", json.get("error").get("message").asText());
            assertEquals(7, json.get("id").asInt());
            assertFalse(body.contains("weather"));
            assertFalse(body.contains("admin"));
            verify(messageService).createMessage(
                McpToolRegistryFilterFactory.RESPONSE_NOT_DECODED_KEY, "tools/list", SERVICE_ID);
            assertTrue(registry.getTools(SERVICE_ID).isEmpty());
            verifyNoInteractions(saf);
        }

        @Test
        void givenJsonResponseWithAnotherId_whenAuthorizationEnabled_thenClientReceivesInternalError() {
            allowTool("weather");
            String body = TOOLS_BODY.replace("\"id\":7", "\"id\":8");
            MockServerWebExchange exchange = toolsListExchange();

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, body)).block();

            JsonNode json = readTree(responseBody(exchange));
            assertEquals(-32603, json.get("error").get("code").asInt());
            assertEquals(7, json.get("id").asInt());
            assertFalse(responseBody(exchange).contains("weather"));
        }

        @Test
        void givenJsonResponseWithoutToolsArray_whenAuthorizationEnabled_thenClientReceivesInternalError() {
            allowTool("weather");
            MockServerWebExchange exchange = toolsListExchange();

            filter(true).filter(exchange,
                writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON,
                    "{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"something\":\"else\",\"tools\":{}}}"))
                .block();

            JsonNode json = readTree(responseBody(exchange));
            assertEquals(-32603, json.get("error").get("code").asInt());
            assertFalse(responseBody(exchange).contains("something"));
        }

        @Test
        void givenUndecodableSseResponse_whenAuthorizationEnabled_thenClientReceivesInternalErrorEvent() {
            MockServerWebExchange exchange = toolsListExchange();
            String body = "event: message\ndata: not-json\n\n";

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.TEXT_EVENT_STREAM, body)).block();

            String response = responseBody(exchange);
            assertTrue(response.startsWith("data: {\"jsonrpc\":\"2.0\",\"error\":{\"code\":-32603,"), response);
            assertTrue(response.contains("\"id\":7}"), response);
            assertTrue(response.endsWith("\n\n"), response);
            assertFalse(response.contains("not-json"));
        }

        @Test
        void givenResponseOverCap_whenAuthorizationEnabled_thenClientReceivesInternalErrorAndWarning() {
            allowTool("weather");
            MockServerWebExchange exchange = toolsListExchange();

            filter(true, 64)
                .filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, TOOLS_BODY)).block();

            String body = responseBody(exchange);
            JsonNode json = readTree(body);
            assertEquals(-32603, json.get("error").get("code").asInt());
            assertFalse(body.contains("weather"));
            verify(messageService).createMessage(
                McpToolRegistryFilterFactory.RESPONSE_NOT_DECODED_KEY, "tools/list", SERVICE_ID);
            assertTrue(registry.getTools(SERVICE_ID).isEmpty());
        }

        @Test
        void givenSuccessfulResponseWithNonMcpContentType_whenAuthorizationEnabled_thenClientReceivesInternalError() {
            allowTool("weather");
            MockServerWebExchange exchange = toolsListExchange();

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.TEXT_PLAIN, TOOLS_BODY)).block();

            JsonNode json = readTree(responseBody(exchange));
            assertEquals(-32603, json.get("error").get("code").asInt());
            assertFalse(responseBody(exchange).contains("weather"));
            verifyNoInteractions(saf);
        }

        @Test
        void givenErrorStatusResponse_whenAuthorizationEnabled_thenResponseIsRelayedUnchanged() {
            allowTool("weather");
            String body = "{\"error\":\"unauthorized\"}";
            MockServerWebExchange exchange = toolsListExchange();

            filter(true).filter(exchange, writeResponse(HttpStatus.UNAUTHORIZED, MediaType.APPLICATION_JSON, body))
                .block();

            assertEquals(body, responseBody(exchange));
            verifyNoInteractions(saf);
        }

    }

    @Nested
    class WhenAuthorizationIsDisabledOrTheRequestIsNotToolsList {

        @Test
        void givenAuthorizationDisabled_whenFilterRuns_thenResponseIsByteIdenticalAndSafIsNeverCalled() {
            String spacedBody = """
                {
                  "jsonrpc" : "2.0",
                  "id" : 7,
                  "result" : {
                    "tools" : [ {"name":"weather"}, {"name":"admin"} ],
                    "nextCursor" : "c1"
                  }
                }""";
            MockServerWebExchange exchange = toolsListExchange();

            filter(false).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, spacedBody))
                .block();

            assertEquals(spacedBody, responseBody(exchange));
            assertEquals(String.valueOf(spacedBody.getBytes(StandardCharsets.UTF_8).length),
                exchange.getResponse().getHeaders().getFirst(HttpHeaders.CONTENT_LENGTH));
            assertEquals(2, registry.getTools(SERVICE_ID).size());
            verifyNoInteractions(saf);
            verify(messageService, never())
                .createMessage(eq(McpToolRegistryFilterFactory.RESPONSE_NOT_DECODED_KEY), any(), any());
        }

        @Test
        void givenAuthorizationDisabled_whenUndecodableResponse_thenResponseIsRelayedUnchanged() {
            MockServerWebExchange exchange = toolsListExchange();

            filter(false).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, "not-json"))
                .block();

            assertEquals("not-json", responseBody(exchange));
            verifyNoInteractions(saf);
        }

        @Test
        void givenToolsCallRequest_whenAuthorizationEnabled_thenResponseIsRelayedUnchangedAndSafIsNeverCalled() {
            McpMessage toolsCall = new McpMessage(McpMessage.Kind.REQUEST, McpMessageParser.METHOD_TOOLS_CALL,
                "3", "weather", null, null);
            MockServerWebExchange exchange = exchange(toolsCall, USER_ID);
            String body = "data: {\"jsonrpc\":\"2.0\",\"id\":3,\"result\":{\"content\":[]}}\n\n";

            filter(true).filter(exchange,
                writeResponse(HttpStatus.OK, MediaType.TEXT_EVENT_STREAM, body)).block();

            assertEquals(body, responseBody(exchange));
            assertEquals(String.valueOf(body.getBytes(StandardCharsets.UTF_8).length),
                exchange.getResponse().getHeaders().getFirst(HttpHeaders.CONTENT_LENGTH));
            verifyNoInteractions(saf);
        }

    }

}
