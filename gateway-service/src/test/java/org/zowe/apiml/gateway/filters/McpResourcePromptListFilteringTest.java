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
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpResponse;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.zowe.apiml.gateway.mcp.McpAuthorizationProperties;
import org.zowe.apiml.gateway.mcp.McpPolicyTestSupport;
import org.zowe.apiml.gateway.mcp.McpAuthorizer;
import org.zowe.apiml.gateway.mcp.McpMessage;
import org.zowe.apiml.gateway.mcp.McpMessageParser;
import org.zowe.apiml.gateway.mcp.McpPinningProperties;
import org.zowe.apiml.gateway.mcp.McpRequestUserId;
import org.zowe.apiml.gateway.mcp.McpResponseProperties;
import org.zowe.apiml.gateway.mcp.McpToolPinning;
import org.zowe.apiml.gateway.mcp.McpToolRegistry;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.message.yaml.YamlMessageService;
import org.zowe.apiml.security.common.auth.saf.SafResourceAccessVerifying;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;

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

/**
 * Filtering of the {@code resources/list} (by {@code uri}) and {@code prompts/list} (by
 * {@code name}) responses of MCP-enabled services when {@code apiml.mcp.authorization.enabled} is
 * on.
 */
class McpResourcePromptListFilteringTest {

    private static final String PATH = "/mcpservice/mcp";
    private static final String SERVICE_ID = "Service1";
    private static final String USER_ID = "USER1";
    private static final String PROFILE_PREFIX = "APIML.MCP.SERVICE1.";

    private static final String RESOURCE_ALLOWED_URI = "file:///a/b.txt";
    private static final String RESOURCE_DENIED_URI = "zos://dataset/USER.JCL(MEMBER)";
    private static final String RESOURCE_ALLOWED_PROFILE = PROFILE_PREFIX + "RESOURCE.FILE____A_B_TXT";
    private static final String RESOURCE_DENIED_PROFILE =
        PROFILE_PREFIX + "RESOURCE.ZOS___DATASET_USER_JCL_MEMBER_";

    private static final String PROMPT_ALLOWED_NAME = "greeting";
    private static final String PROMPT_DENIED_NAME = "admin-prompt";
    private static final String PROMPT_ALLOWED_PROFILE = PROFILE_PREFIX + "PROMPT.GREETING";
    private static final String PROMPT_DENIED_PROFILE = PROFILE_PREFIX + "PROMPT.ADMIN-PROMPT";

    private static final String RESOURCES_BODY = "{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"resources\":["
        + "{\"uri\":\"" + RESOURCE_ALLOWED_URI + "\",\"name\":\"b\",\"title\":\"B\",\"mimeType\":\"text/plain\"},"
        + "{\"uri\":\"" + RESOURCE_DENIED_URI + "\",\"name\":\"jcl\",\"title\":\"JCL\"}],"
        + "\"nextCursor\":\"r1\",\"_meta\":{\"page\":1}}}";

    private static final String PROMPTS_BODY = "{\"jsonrpc\":\"2.0\",\"id\":8,\"result\":{\"prompts\":["
        + "{\"name\":\"" + PROMPT_ALLOWED_NAME + "\",\"title\":\"Greeting\",\"description\":\"Says hello\","
        + "\"arguments\":[{\"name\":\"who\"}]},"
        + "{\"name\":\"" + PROMPT_DENIED_NAME + "\",\"title\":\"Admin\",\"description\":\"Admin prompt\"}],"
        + "\"nextCursor\":\"p1\",\"_meta\":{\"page\":2}}}";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final McpMessageParser parser = new McpMessageParser(objectMapper);
    private final McpToolRegistry registry = new McpToolRegistry(objectMapper);

    private SafResourceAccessVerifying saf;
    private MessageService messageService;

    @BeforeEach
    void setUp() {
        saf = mock(SafResourceAccessVerifying.class);
        messageService = spy(new YamlMessageService("/gateway-log-messages.yml"));
    }

    private void allowResource(String uri) {
        String profile = RESOURCE_ALLOWED_URI.equals(uri) ? RESOURCE_ALLOWED_PROFILE : RESOURCE_DENIED_PROFILE;
        when(saf.hasSafResourceAccess(any(), eq("ZOWE"), eq(profile), eq("READ")))
            .thenReturn(true);
    }

    private void allowPrompt(String name) {
        String profile = PROMPT_ALLOWED_NAME.equals(name) ? PROMPT_ALLOWED_PROFILE : PROMPT_DENIED_PROFILE;
        when(saf.hasSafResourceAccess(any(), eq("ZOWE"), eq(profile), eq("READ")))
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

    private McpMessage listRequest(String method, String rawId) {
        McpMessageParser.Result result = parser.parse(
            "{\"jsonrpc\":\"2.0\",\"id\":" + rawId + ",\"method\":\"" + method + "\"}");
        assertTrue(result.isValid());
        return result.message();
    }

    private McpMessage resourcesList(String rawId) {
        return listRequest("resources/list", rawId);
    }

    private McpMessage promptsList(String rawId) {
        return listRequest("prompts/list", rawId);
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

    private static MockServerWebExchange exchange(McpMessage message) {
        return exchange(message, USER_ID);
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

    @Nested
    class WhenResourcesAreFiltered {

        @Test
        void givenMixedResources_whenAuthorizationEnabled_thenDeniedResourceIsRemovedFromJsonResponse() {
            allowResource(RESOURCE_ALLOWED_URI);
            MockServerWebExchange exchange = exchange(resourcesList("7"));

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, RESOURCES_BODY))
                .block();

            JsonNode json = readTree(responseBody(exchange));
            assertEquals("2.0", json.get("jsonrpc").asText());
            assertEquals(7, json.get("id").asInt());
            JsonNode result = json.get("result");
            assertEquals(1, result.get("resources").size());
            assertEquals(RESOURCE_ALLOWED_URI, result.get("resources").get(0).get("uri").asText());
            assertEquals("B", result.get("resources").get(0).get("title").asText());
            assertEquals("r1", result.get("nextCursor").asText());
            assertEquals(1, result.get("_meta").get("page").asInt());
            assertNull(exchange.getResponse().getHeaders().getFirst(HttpHeaders.CONTENT_LENGTH));
        }

        @Test
        void givenMixedResources_whenAuthorizationEnabled_thenResourceProfilesAreCheckedOncePerUri() {
            allowResource(RESOURCE_ALLOWED_URI);
            MockServerWebExchange exchange = exchange(resourcesList("7"));

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, RESOURCES_BODY))
                .block();

            verify(saf).hasSafResourceAccess(any(), eq("ZOWE"), eq(RESOURCE_ALLOWED_PROFILE), eq("READ"));
            verify(saf).hasSafResourceAccess(any(), eq("ZOWE"), eq(RESOURCE_DENIED_PROFILE), eq("READ"));
            verifyNoMoreInteractions(saf);
        }

        @Test
        void givenDuplicateResourceEntries_whenAuthorizationEnabled_thenSafIsAskedOncePerUri() {
            allowResource(RESOURCE_ALLOWED_URI);
            String body = "{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"resources\":["
                + "{\"uri\":\"" + RESOURCE_ALLOWED_URI + "\"},{\"uri\":\"" + RESOURCE_ALLOWED_URI + "\"},"
                + "{\"uri\":\"" + RESOURCE_DENIED_URI + "\"}]}}";
            MockServerWebExchange exchange = exchange(resourcesList("7"));

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, body)).block();

            JsonNode resources = readTree(responseBody(exchange)).get("result").get("resources");
            assertEquals(2, resources.size());
            verify(saf, times(1)).hasSafResourceAccess(any(), eq("ZOWE"), eq(RESOURCE_ALLOWED_PROFILE), eq("READ"));
            verify(saf, times(1)).hasSafResourceAccess(any(), eq("ZOWE"), eq(RESOURCE_DENIED_PROFILE), eq("READ"));
            verifyNoMoreInteractions(saf);
        }

        @Test
        void givenMixedResourcesInSseResponse_whenAuthorizationEnabled_thenDeniedResourceIsRemovedAndEventsKept() {
            allowResource(RESOURCE_ALLOWED_URI);
            String progressEvent = """
                event: message
                data: {"jsonrpc":"2.0","method":"notifications/progress","params":{"progress":1}}

                """;
            String body = progressEvent + "event: message\ndata: " + RESOURCES_BODY + "\n\n";
            MockServerWebExchange exchange = exchange(resourcesList("7"));

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.TEXT_EVENT_STREAM, body)).block();

            String response = responseBody(exchange);
            assertTrue(response.startsWith(progressEvent), response);
            assertTrue(response.contains(RESOURCE_ALLOWED_URI), response);
            assertFalse(response.contains(RESOURCE_DENIED_URI), response);
            assertTrue(response.contains("\"nextCursor\":\"r1\""), response);
            assertTrue(response.endsWith("\n\n"), response);
        }

        @Test
        void givenAllResourcesDenied_whenAuthorizationEnabled_thenResourcesArrayIsEmptyAndCursorKept() {
            MockServerWebExchange exchange = exchange(resourcesList("7"));
            String body = "{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"resources\":[{\"uri\":\""
                + RESOURCE_DENIED_URI + "\"}],\"nextCursor\":\"r2\"}}";

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, body)).block();

            JsonNode result = readTree(responseBody(exchange)).get("result");
            assertTrue(result.get("resources").isArray());
            assertEquals(0, result.get("resources").size());
            assertEquals("r2", result.get("nextCursor").asText());
        }

        @Test
        void givenPaginatedResourcesListRequest_whenAuthorizationEnabled_thenPreviousCursorAndFilteredListAreKept() {
            allowResource(RESOURCE_ALLOWED_URI);
            McpMessage request = parser.parse("{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"resources/list\","
                + "\"params\":{\"cursor\":\"r1\"}}").message();
            MockServerWebExchange exchange = exchange(request);

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, RESOURCES_BODY))
                .block();

            JsonNode result = readTree(responseBody(exchange)).get("result");
            assertEquals("r1", result.get("nextCursor").asText());
            assertEquals(1, result.get("resources").size());
            assertEquals(RESOURCE_ALLOWED_URI, result.get("resources").get(0).get("uri").asText());
        }

        @Test
        void givenResourceEntryWithoutUri_whenAuthorizationEnabled_thenEntryIsRemoved() {
            allowResource(RESOURCE_ALLOWED_URI);
            String body = "{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"resources\":[{\"uri\":\""
                + RESOURCE_ALLOWED_URI + "\"},{\"name\":\"nameless\"},{\"uri\":\"\"}]}}";
            MockServerWebExchange exchange = exchange(resourcesList("7"));

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, body)).block();

            JsonNode resources = readTree(responseBody(exchange)).get("result").get("resources");
            assertEquals(1, resources.size());
            assertEquals(RESOURCE_ALLOWED_URI, resources.get(0).get("uri").asText());
            verify(saf, times(1)).hasSafResourceAccess(any(), anyString(), anyString(), anyString());
        }

        @Test
        void givenMissingUserId_whenResourcesListRuns_thenEveryResourceIsDeniedWithoutCallingSaf() {
            MockServerWebExchange exchange = exchange(resourcesList("7"), null);

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, RESOURCES_BODY))
                .block();

            JsonNode result = readTree(responseBody(exchange)).get("result");
            assertEquals(0, result.get("resources").size());
            verifyNoInteractions(saf);
        }

        @Test
        void givenSafProviderThrows_whenResourcesListRuns_thenEveryResourceIsDenied() {
            when(saf.hasSafResourceAccess(any(), anyString(), anyString(), anyString()))
                .thenThrow(new IllegalStateException("SAF is unavailable"));
            MockServerWebExchange exchange = exchange(resourcesList("7"));

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, RESOURCES_BODY))
                .block();

            JsonNode result = readTree(responseBody(exchange)).get("result");
            assertEquals(0, result.get("resources").size());
        }

        @Test
        void givenResourcesList_whenAuthorizationEnabled_thenTheToolRegistryIsNotFed() {
            allowResource(RESOURCE_ALLOWED_URI);
            MockServerWebExchange exchange = exchange(resourcesList("7"));

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, RESOURCES_BODY))
                .block();

            assertTrue(registry.getTools(SERVICE_ID).isEmpty());
        }

        @Test
        void givenResourcesListResultWithAToolsArray_whenAuthorizationEnabled_thenTheToolRegistryIsStillNotFed() {
            allowResource(RESOURCE_ALLOWED_URI);
            String body = "{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"resources\":[{\"uri\":\""
                + RESOURCE_ALLOWED_URI + "\"}],\"tools\":[{\"name\":\"weather\"}]}}";
            MockServerWebExchange exchange = exchange(resourcesList("7"));

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, body)).block();

            assertEquals(1, readTree(responseBody(exchange)).get("result").get("resources").size());
            assertTrue(registry.getTools(SERVICE_ID).isEmpty(),
                "only a tools/list response is recorded in the tool registry");
        }

        @Test
        void givenServerErrorResponseOfResourcesList_whenAuthorizationEnabled_thenResponseIsRelayedUnchanged() {
            String body = "{\"jsonrpc\":\"2.0\",\"id\":7,\"error\":{\"code\":-32601,\"message\":\"Method not found\"}}";
            MockServerWebExchange exchange = exchange(resourcesList("7"));

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, body)).block();

            assertEquals(body, responseBody(exchange));
            verifyNoInteractions(saf);
        }

        @Test
        void givenErrorStatusOfResourcesList_whenAuthorizationEnabled_thenResponseIsRelayedUnchanged() {
            String body = "{\"error\":\"unauthorized\"}";
            MockServerWebExchange exchange = exchange(resourcesList("7"));

            filter(true).filter(exchange, writeResponse(HttpStatus.UNAUTHORIZED, MediaType.APPLICATION_JSON, body))
                .block();

            assertEquals(body, responseBody(exchange));
            verifyNoInteractions(saf);
        }

    }

    @Nested
    class WhenPromptsAreFiltered {

        @Test
        void givenMixedPrompts_whenAuthorizationEnabled_thenDeniedPromptIsRemovedFromJsonResponse() {
            allowPrompt(PROMPT_ALLOWED_NAME);
            MockServerWebExchange exchange = exchange(promptsList("8"));

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, PROMPTS_BODY))
                .block();

            JsonNode json = readTree(responseBody(exchange));
            assertEquals("2.0", json.get("jsonrpc").asText());
            assertEquals(8, json.get("id").asInt());
            JsonNode result = json.get("result");
            assertEquals(1, result.get("prompts").size());
            assertEquals(PROMPT_ALLOWED_NAME, result.get("prompts").get(0).get("name").asText());
            assertEquals("Greeting", result.get("prompts").get(0).get("title").asText());
            assertEquals("p1", result.get("nextCursor").asText());
            assertEquals(2, result.get("_meta").get("page").asInt());
            assertNull(exchange.getResponse().getHeaders().getFirst(HttpHeaders.CONTENT_LENGTH));
        }

        @Test
        void givenMixedPrompts_whenAuthorizationEnabled_thenPromptProfilesAreCheckedOncePerName() {
            allowPrompt(PROMPT_ALLOWED_NAME);
            MockServerWebExchange exchange = exchange(promptsList("8"));

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, PROMPTS_BODY))
                .block();

            verify(saf).hasSafResourceAccess(any(), eq("ZOWE"), eq(PROMPT_ALLOWED_PROFILE), eq("READ"));
            verify(saf).hasSafResourceAccess(any(), eq("ZOWE"), eq(PROMPT_DENIED_PROFILE), eq("READ"));
            verifyNoMoreInteractions(saf);
        }

        @Test
        void givenMixedPromptsInSseResponse_whenAuthorizationEnabled_thenDeniedPromptIsRemovedAndEventsKept() {
            allowPrompt(PROMPT_ALLOWED_NAME);
            String progressEvent = """
                event: message
                data: {"jsonrpc":"2.0","method":"notifications/progress","params":{"progress":1}}

                """;
            String body = progressEvent + "event: message\ndata: " + PROMPTS_BODY + "\n\n";
            MockServerWebExchange exchange = exchange(promptsList("8"));

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.TEXT_EVENT_STREAM, body)).block();

            String response = responseBody(exchange);
            assertTrue(response.startsWith(progressEvent), response);
            assertTrue(response.contains("\"name\":\"greeting\""), response);
            assertFalse(response.contains(PROMPT_DENIED_NAME), response);
            assertTrue(response.contains("\"nextCursor\":\"p1\""), response);
            assertTrue(response.endsWith("\n\n"), response);
        }

        @Test
        void givenAllPromptsDenied_whenAuthorizationEnabled_thenPromptsArrayIsEmptyAndCursorKept() {
            MockServerWebExchange exchange = exchange(promptsList("8"));
            String body = "{\"jsonrpc\":\"2.0\",\"id\":8,\"result\":{\"prompts\":[{\"name\":\""
                + PROMPT_DENIED_NAME + "\"}],\"nextCursor\":\"p2\"}}";

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, body)).block();

            JsonNode result = readTree(responseBody(exchange)).get("result");
            assertTrue(result.get("prompts").isArray());
            assertEquals(0, result.get("prompts").size());
            assertEquals("p2", result.get("nextCursor").asText());
        }

        @Test
        void givenPromptEntryWithoutName_whenAuthorizationEnabled_thenEntryIsRemoved() {
            allowPrompt(PROMPT_ALLOWED_NAME);
            String body = "{\"jsonrpc\":\"2.0\",\"id\":8,\"result\":{\"prompts\":[{\"name\":\""
                + PROMPT_ALLOWED_NAME + "\"},{\"title\":\"nameless\"},{\"name\":\"   \"}]}}";
            MockServerWebExchange exchange = exchange(promptsList("8"));

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, body)).block();

            JsonNode prompts = readTree(responseBody(exchange)).get("result").get("prompts");
            assertEquals(1, prompts.size());
            assertEquals(PROMPT_ALLOWED_NAME, prompts.get(0).get("name").asText());
            verify(saf, times(1)).hasSafResourceAccess(any(), anyString(), anyString(), anyString());
        }

        @Test
        void givenPaginatedPromptsListRequest_whenAuthorizationEnabled_thenPreviousCursorAndFilteredListAreKept() {
            allowPrompt(PROMPT_ALLOWED_NAME);
            McpMessage request = parser.parse("{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"prompts/list\","
                + "\"params\":{\"cursor\":\"p1\"}}").message();
            MockServerWebExchange exchange = exchange(request);

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, PROMPTS_BODY))
                .block();

            JsonNode result = readTree(responseBody(exchange)).get("result");
            assertEquals("p1", result.get("nextCursor").asText());
            assertEquals(1, result.get("prompts").size());
            assertEquals(PROMPT_ALLOWED_NAME, result.get("prompts").get(0).get("name").asText());
        }

        @Test
        void givenMissingUserId_whenPromptsListRuns_thenEveryPromptIsDeniedWithoutCallingSaf() {
            MockServerWebExchange exchange = exchange(promptsList("8"), null);

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, PROMPTS_BODY))
                .block();

            JsonNode result = readTree(responseBody(exchange)).get("result");
            assertEquals(0, result.get("prompts").size());
            verifyNoInteractions(saf);
        }

    }

    @Nested
    class WhenTheListResponseMustFailClosed {

        @Test
        void givenUndecodableResourcesListJson_whenAuthorizationEnabled_thenClientReceivesInternalError() {
            allowResource(RESOURCE_ALLOWED_URI);
            MockServerWebExchange exchange = exchange(resourcesList("7"));

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, "not-json"))
                .block();

            String body = responseBody(exchange);
            JsonNode json = readTree(body);
            assertEquals(-32603, json.get("error").get("code").asInt());
            assertEquals("Internal error", json.get("error").get("message").asText());
            assertEquals(7, json.get("id").asInt());
            assertFalse(body.contains(RESOURCE_ALLOWED_URI));
            verify(messageService).createMessage(
                McpToolRegistryFilterFactory.RESPONSE_NOT_DECODED_KEY, "resources/list", SERVICE_ID);
            verifyNoInteractions(saf);
        }

        @Test
        void givenResourcesListResponseWithAnotherId_whenAuthorizationEnabled_thenClientReceivesInternalError() {
            allowResource(RESOURCE_ALLOWED_URI);
            String body = RESOURCES_BODY.replace("\"id\":7", "\"id\":8");
            MockServerWebExchange exchange = exchange(resourcesList("7"));

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, body)).block();

            JsonNode json = readTree(responseBody(exchange));
            assertEquals(-32603, json.get("error").get("code").asInt());
            assertEquals(7, json.get("id").asInt());
            assertFalse(responseBody(exchange).contains(RESOURCE_ALLOWED_URI));
        }

        @Test
        void givenResourcesListResultWithoutResourcesArray_whenAuthorizationEnabled_thenClientReceivesInternalError() {
            allowResource(RESOURCE_ALLOWED_URI);
            MockServerWebExchange exchange = exchange(resourcesList("7"));

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON,
                "{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"something\":\"else\",\"resources\":{}}}")).block();

            JsonNode json = readTree(responseBody(exchange));
            assertEquals(-32603, json.get("error").get("code").asInt());
            assertFalse(responseBody(exchange).contains("something"));
        }

        @Test
        void givenUndecodableResourcesListSse_whenAuthorizationEnabled_thenClientReceivesInternalErrorEvent() {
            MockServerWebExchange exchange = exchange(resourcesList("7"));
            String body = "event: message\ndata: not-json\n\n";

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.TEXT_EVENT_STREAM, body)).block();

            String response = responseBody(exchange);
            assertTrue(response.startsWith("data: {\"jsonrpc\":\"2.0\",\"error\":{\"code\":-32603,"), response);
            assertTrue(response.contains("\"id\":7}"), response);
            assertTrue(response.endsWith("\n\n"), response);
            assertFalse(response.contains("not-json"));
        }

        @Test
        void givenResourcesListResponseOverCap_whenAuthorizationEnabled_thenClientReceivesInternalError() {
            allowResource(RESOURCE_ALLOWED_URI);
            MockServerWebExchange exchange = exchange(resourcesList("7"));

            filter(true, 64)
                .filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, RESOURCES_BODY)).block();

            String body = responseBody(exchange);
            assertEquals(-32603, readTree(body).get("error").get("code").asInt());
            assertFalse(body.contains(RESOURCE_ALLOWED_URI));
            verify(messageService).createMessage(
                McpToolRegistryFilterFactory.RESPONSE_NOT_DECODED_KEY, "resources/list", SERVICE_ID);
        }

        @Test
        void givenResourcesListResponseWithNonMcpContentType_whenAuthorizationEnabled_thenClientReceivesInternalError() {
            allowResource(RESOURCE_ALLOWED_URI);
            MockServerWebExchange exchange = exchange(resourcesList("7"));

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.TEXT_PLAIN, RESOURCES_BODY)).block();

            assertEquals(-32603, readTree(responseBody(exchange)).get("error").get("code").asInt());
            assertFalse(responseBody(exchange).contains(RESOURCE_ALLOWED_URI));
            verifyNoInteractions(saf);
        }

        @Test
        void givenUndecodablePromptsListJson_whenAuthorizationEnabled_thenClientReceivesInternalError() {
            MockServerWebExchange exchange = exchange(promptsList("8"));

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, "not-json"))
                .block();

            JsonNode json = readTree(responseBody(exchange));
            assertEquals(-32603, json.get("error").get("code").asInt());
            assertEquals(8, json.get("id").asInt());
            verify(messageService).createMessage(
                McpToolRegistryFilterFactory.RESPONSE_NOT_DECODED_KEY, "prompts/list", SERVICE_ID);
            verifyNoInteractions(saf);
        }

        @Test
        void givenPromptsListResultWithoutPromptsArray_whenAuthorizationEnabled_thenClientReceivesInternalError() {
            MockServerWebExchange exchange = exchange(promptsList("8"));

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON,
                "{\"jsonrpc\":\"2.0\",\"id\":8,\"result\":{\"prompts\":\"none\"}}")).block();

            assertEquals(-32603, readTree(responseBody(exchange)).get("error").get("code").asInt());
            assertFalse(responseBody(exchange).contains("none"));
        }

    }

    @Nested
    class WhenAuthorizationIsDisabledOrTheRequestIsNotAList {

        @Test
        void givenAuthorizationDisabled_whenResourcesListRuns_thenResponseIsByteIdenticalAndSafIsNeverCalled() {
            String spacedBody = """
                {
                  "jsonrpc" : "2.0",
                  "id" : 7,
                  "result" : {
                    "resources" : [ {"uri":"file:///a/b.txt"}, {"uri":"zos://dataset/USER.JCL(MEMBER)"} ],
                    "nextCursor" : "r1"
                  }
                }""";
            MockServerWebExchange exchange = exchange(resourcesList("7"));

            filter(false).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, spacedBody))
                .block();

            assertEquals(spacedBody, responseBody(exchange));
            assertEquals(String.valueOf(spacedBody.getBytes(StandardCharsets.UTF_8).length),
                exchange.getResponse().getHeaders().getFirst(HttpHeaders.CONTENT_LENGTH));
            verifyNoInteractions(saf);
            verify(messageService, never())
                .createMessage(eq(McpToolRegistryFilterFactory.RESPONSE_NOT_DECODED_KEY), any(), any());
        }

        @Test
        void givenAuthorizationDisabled_whenPromptsListRuns_thenResponseIsByteIdenticalAndSafIsNeverCalled() {
            String spacedBody = """
                {
                  "jsonrpc" : "2.0",
                  "id" : 8,
                  "result" : {
                    "prompts" : [ {"name":"greeting"}, {"name":"admin-prompt"} ],
                    "nextCursor" : "p1"
                  }
                }""";
            MockServerWebExchange exchange = exchange(promptsList("8"));

            filter(false).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, spacedBody))
                .block();

            assertEquals(spacedBody, responseBody(exchange));
            assertEquals(String.valueOf(spacedBody.getBytes(StandardCharsets.UTF_8).length),
                exchange.getResponse().getHeaders().getFirst(HttpHeaders.CONTENT_LENGTH));
            verifyNoInteractions(saf);
        }

        @Test
        void givenAuthorizationDisabled_whenResourcesListIsUndecodable_thenResponseIsRelayedUnchanged() {
            MockServerWebExchange exchange = exchange(resourcesList("7"));

            filter(false).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, "not-json"))
                .block();

            assertEquals("not-json", responseBody(exchange));
            verifyNoInteractions(saf);
        }

        @Test
        void givenResourcesReadRequest_whenAuthorizationEnabled_thenResponseIsRelayedUnchanged() {
            String body = "{\"jsonrpc\":\"2.0\",\"id\":3,\"result\":{\"contents\":[{\"uri\":\""
                + RESOURCE_ALLOWED_URI + "\",\"text\":\"hello\"}]}}";
            McpMessage read = parser.parse("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"resources/read\","
                + "\"params\":{\"uri\":\"" + RESOURCE_ALLOWED_URI + "\"}}").message();
            MockServerWebExchange exchange = exchange(read);

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, body)).block();

            assertEquals(body, responseBody(exchange));
            assertEquals(String.valueOf(body.getBytes(StandardCharsets.UTF_8).length),
                exchange.getResponse().getHeaders().getFirst(HttpHeaders.CONTENT_LENGTH));
            verifyNoInteractions(saf);
        }

        @Test
        void givenPromptsGetRequest_whenAuthorizationEnabled_thenResponseIsRelayedUnchanged() {
            String body = "{\"jsonrpc\":\"2.0\",\"id\":4,\"result\":{\"messages\":[]}}";
            McpMessage get = parser.parse("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"prompts/get\","
                + "\"params\":{\"name\":\"" + PROMPT_ALLOWED_NAME + "\"}}").message();
            MockServerWebExchange exchange = exchange(get);

            filter(true).filter(exchange, writeResponse(HttpStatus.OK, MediaType.APPLICATION_JSON, body)).block();

            assertEquals(body, responseBody(exchange));
            verifyNoInteractions(saf);
        }

    }

}
