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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.zowe.apiml.product.version.VersionInfo;
import org.zowe.apiml.product.version.VersionInfoDetails;
import org.zowe.apiml.product.version.VersionService;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class McpAggregationControllerTest {

    private static final String MCP_URL = McpAggregationController.MCP_URL;
    private static final String USER = "USER1";
    private static final String OTHER_USER = "USER2";
    private static final Instant NOW = Instant.parse("2026-12-17T10:00:00Z");
    private static final String EXTERNAL_URL = "https://gateway.example.com:7554";
    private static final String METADATA_URL =
        EXTERNAL_URL + "/.well-known/oauth-protected-resource/gateway/api/v1/mcp";
    private static final String VERSION = "3.5.0";

    private static final String INITIALIZE = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\","
        + "\"params\":{\"protocolVersion\":\"2025-11-25\",\"capabilities\":{},\"clientInfo\":{\"name\":\"test\",\"version\":\"1\"}}}";
    private static final String NOTIFICATIONS_INITIALIZED = "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}";
    private static final String NOTIFICATIONS_CANCELLED =
        "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/cancelled\",\"params\":{\"requestId\":1}}";
    private static final String PING = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}";
    private static final String TOOLS_LIST = "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}";
    private static final String TOOLS_CALL =
        "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"svc__tool\",\"arguments\":{}}}";
    private static final String RESOURCES_LIST = "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"resources/list\"}";
    private static final String NOTIFICATIONS_PROGRESS =
        "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\",\"params\":{\"progressToken\":1,\"progress\":1}}";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final MutableClock clock = new MutableClock(NOW);
    private final VersionService versionService = mock(VersionService.class);

    private McpAggregationProperties properties;
    private McpAggregationSessionRegistry registry;

    @BeforeEach
    void setUp() {
        when(versionService.getVersion())
            .thenReturn(new VersionInfo(null, new VersionInfoDetails(VERSION, "1", "abc1234")));
        use(properties(Duration.ofMinutes(30), 1000));
    }

    private static McpAggregationProperties properties(Duration timeout, int maxSessions) {
        return new McpAggregationProperties(true, timeout, maxSessions, "__", Duration.ofSeconds(10));
    }

    private static McpAggregationProperties disabled() {
        return new McpAggregationProperties(false, Duration.ofMinutes(30), 1000, "__", Duration.ofSeconds(10));
    }

    private void use(McpAggregationProperties configuration) {
        this.properties = configuration;
        this.registry = new McpAggregationSessionRegistry(configuration, clock);
    }

    private McpAggregationController controller() {
        return controller(new McpMessageProperties(1048576, ""));
    }

    private McpAggregationController controller(McpMessageProperties messageProperties) {
        McpAggregationBackends backends = mock(McpAggregationBackends.class);
        when(backends.discover()).thenReturn(Mono.just(List.of()));
        McpOpenApiTools openApiTools = mock(McpOpenApiTools.class);
        when(openApiTools.list(anyString(), any())).thenReturn(Mono.just(List.of()));
        when(openApiTools.find(anyString(), anyString())).thenReturn(Mono.empty());
        return new McpAggregationController(
            properties, registry, messageProperties, objectMapper, versionService, new McpProperties("", EXTERNAL_URL),
            backends, mock(McpAggregationBackendClient.class), openApiTools, mock(McpOpenApiToolExecutor.class));
    }

    private WebTestClient client(McpAggregationController controller, String principal) {
        return WebTestClient.bindToController(controller)
            .webFilter((exchange, chain) -> {
                if (principal == null) {
                    return chain.filter(exchange);
                }
                return chain.filter(exchange)
                    .contextWrite(ReactiveSecurityContextHolder.withAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of())));
            })
            .build();
    }

    private EntityExchangeResult<byte[]> post(
        McpAggregationController controller, String principal, String sessionId, String body, int status
    ) {
        WebTestClient.RequestBodySpec request = client(controller, principal).post().uri(MCP_URL)
            .contentType(MediaType.APPLICATION_JSON);
        if (sessionId != null) {
            request = request.header(McpMessage.SESSION_ID_HEADER, sessionId);
        }
        return request.bodyValue(body).exchange()
            .expectStatus().isEqualTo(status)
            .expectBody().returnResult();
    }

    private JsonNode json(EntityExchangeResult<byte[]> result) {
        assertNotNull(result.getResponseBody());
        try {
            return objectMapper.readTree(result.getResponseBody());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String initializeSession(String principal) {
        EntityExchangeResult<byte[]> result = post(controller(), principal, null, INITIALIZE, 200);
        String sessionId = result.getResponseHeaders().getFirst(McpMessage.SESSION_ID_HEADER);
        assertNotNull(sessionId);
        return sessionId;
    }

    private static void assertError(JsonNode body, int code, String rawId) {
        assertNull(body.get(McpJsonRpc.FIELD_RESULT));
        assertEquals(code, body.get(McpJsonRpc.FIELD_ERROR).get("code").asInt());
        assertEquals(rawId, body.get(McpJsonRpc.FIELD_ID).toString());
    }

    @Nested
    class GivenAggregationDisabled {

        @Test
        void whenPostGetAndDelete_thenReturn404() {
            use(disabled());
            McpAggregationController controller = controller();

            post(controller, USER, null, INITIALIZE, 404);

            client(controller, USER).get().uri(MCP_URL).exchange()
                .expectStatus().isNotFound().expectBody().isEmpty();
            client(controller, USER).delete().uri(MCP_URL).exchange()
                .expectStatus().isNotFound().expectBody().isEmpty();
        }

        @Test
        void whenUnauthenticated_thenStillReturn404() {
            use(disabled());

            client(controller(), null).post().uri(MCP_URL)
                .contentType(MediaType.APPLICATION_JSON).bodyValue(INITIALIZE)
                .exchange().expectStatus().isNotFound();
        }

    }

    @Nested
    class GivenNoAuthentication {

        @Test
        void whenInitialize_thenReturn401WithResourceMetadataChallenge() {
            client(controller(), null).post().uri(MCP_URL)
                .contentType(MediaType.APPLICATION_JSON).bodyValue(INITIALIZE)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().valueEquals(
                    HttpHeaders.WWW_AUTHENTICATE,
                    "Bearer resource_metadata=\"" + METADATA_URL + "\"");
        }

        @Test
        void whenAnonymousAuthentication_thenReturn401() {
            AnonymousAuthenticationToken anonymous = new AnonymousAuthenticationToken(
                "key", "anonymousUser", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS")));
            WebTestClient.bindToController(controller())
                .webFilter((exchange, chain) -> chain.filter(exchange)
                    .contextWrite(ReactiveSecurityContextHolder.withAuthentication(anonymous)))
                .build()
                .post().uri(MCP_URL).contentType(MediaType.APPLICATION_JSON).bodyValue(INITIALIZE)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().valueEquals(
                    HttpHeaders.WWW_AUTHENTICATE,
                    "Bearer resource_metadata=\"" + METADATA_URL + "\"");
        }

        @Test
        void whenGetOrDelete_thenReturn401WithResourceMetadataChallenge() {
            client(controller(), null).get().uri(MCP_URL).exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().valueEquals(
                    HttpHeaders.WWW_AUTHENTICATE,
                    "Bearer resource_metadata=\"" + METADATA_URL + "\"");
            client(controller(), null).delete().uri(MCP_URL).exchange()
                .expectStatus().isUnauthorized();
        }

        @Test
        void whenInitialize_thenNoSessionIsCreated() {
            post(controller(), null, null, INITIALIZE, 401);

            assertEquals(0, registry.size());
        }

    }

    @Nested
    class GivenInitialize {

        @Test
        void whenInitializing_thenReturnSessionIdCapabilitiesAndServerInfo() {
            EntityExchangeResult<byte[]> result = post(controller(), USER, null, INITIALIZE, 200);

            String sessionId = result.getResponseHeaders().getFirst(McpMessage.SESSION_ID_HEADER);
            assertNotNull(sessionId);
            assertEquals(sessionId, UUID.fromString(sessionId).toString());
            assertEquals(MediaType.APPLICATION_JSON, result.getResponseHeaders().getContentType());

            JsonNode body = json(result);
            assertEquals("2.0", body.get(McpJsonRpc.FIELD_JSONRPC).asText());
            assertEquals(1, body.get("id").asInt());
            JsonNode reason = body.get("result");
            assertEquals(McpAggregationController.PROTOCOL_VERSION, reason.get("protocolVersion").asText());
            assertEquals(List.of("tools"), iterableToList(reason.get("capabilities").fieldNames()));
            assertFalse(reason.get("capabilities").get("tools").get("listChanged").asBoolean());
            assertEquals(McpAggregationController.SERVER_NAME, reason.get("serverInfo").get("name").asText());
            assertEquals(VERSION, reason.get("serverInfo").get("version").asText());
        }

        @Test
        void whenInitializingTwice_thenEachSessionHasItsOwnId() {
            String first = initializeSession(USER);
            String second = initializeSession(USER);

            assertNotEquals(first, second);
            assertEquals(2, registry.size());
        }

        @Test
        void whenSessionCapIsReached_thenReturn503AndNoSessionIsCreated() {
            use(properties(Duration.ofMinutes(30), 1));
            assertNotNull(initializeSession(USER));

            EntityExchangeResult<byte[]> result = post(controller(), USER, null, INITIALIZE, 503);

            assertNull(result.getResponseHeaders().getFirst(McpMessage.SESSION_ID_HEADER));
            assertEquals(1, registry.size());
        }

        @Test
        void whenTheSessionCreatedLastExpired_thenNewSessionFitsTheCap() {
            use(properties(Duration.ofMinutes(30), 1));
            assertNotNull(initializeSession(USER));

            clock.advance(Duration.ofMinutes(30));

            assertNotNull(initializeSession(USER));
            assertEquals(1, registry.size());
        }

        @Test
        void whenTheVersionIsNotAvailable_thenVersionIsUnknown() {
            when(versionService.getVersion()).thenThrow(new IllegalStateException("no build info"));

            EntityExchangeResult<byte[]> result = post(controller(), USER, null, INITIALIZE, 200);

            assertEquals(McpAggregationController.UNKNOWN_VERSION,
                json(result).get("result").get("serverInfo").get("version").asText());
        }

        @Test
        void whenInitializeIsSentAsNotification_thenReturnInvalidRequest() {
            EntityExchangeResult<byte[]> result = post(controller(), USER, null,
                "{\"jsonrpc\":\"2.0\",\"method\":\"initialize\"}", 400);

            assertError(json(result), McpJsonRpc.INVALID_REQUEST_CODE, "null");
            assertEquals(0, registry.size());
        }

        @Test
        void whenInitializeIsNotInTheAllowList_thenReturnMethodNotFound() {
            McpAggregationController controller = controller(new McpMessageProperties(1048576, "ping"));

            EntityExchangeResult<byte[]> result = post(controller, USER, null, INITIALIZE, 200);

            assertError(json(result), McpJsonRpc.METHOD_NOT_FOUND_CODE, "1");
            assertEquals(0, registry.size());
        }

    }

    @Nested
    class GivenLiveSession {

        private McpAggregationController controller;
        private String sessionId;

        @BeforeEach
        void init() {
            controller = controller();
            sessionId = initializeSession(USER);
        }

        @Test
        void whenNotificationsInitialized_thenReturn202() {
            EntityExchangeResult<byte[]> result =
                post(controller, USER, sessionId, NOTIFICATIONS_INITIALIZED, 202);

            assertNull(result.getResponseBody());
        }

        @Test
        void whenNotificationsCancelled_thenReturn202() {
            EntityExchangeResult<byte[]> result =
                post(controller, USER, sessionId, NOTIFICATIONS_CANCELLED, 202);

            assertNull(result.getResponseBody());
        }

        @Test
        void whenPing_thenReturnEmptyResultWithTheRequestId() {
            EntityExchangeResult<byte[]> result = post(controller, USER, sessionId, PING, 200);

            JsonNode body = json(result);
            assertEquals("2.0", body.get(McpJsonRpc.FIELD_JSONRPC).asText());
            assertEquals(1, body.get("id").asInt());
            assertTrue(body.get("result").isObject());
            assertEquals(0, body.get("result").size());
        }

        @Test
        void whenPingWithStringId_thenTheStringIdIsEchoed() {
            EntityExchangeResult<byte[]> result = post(controller, USER, sessionId,
                "{\"jsonrpc\":\"2.0\",\"id\":\"abc\",\"method\":\"ping\"}", 200);

            assertEquals("\"abc\"", json(result).get("id").toString());
        }

        @Test
        void whenToolsList_thenReturnEmptyToolList() {
            EntityExchangeResult<byte[]> result = post(controller, USER, sessionId, TOOLS_LIST, 200);

            JsonNode body = json(result);
            assertEquals(2, body.get("id").asInt());
            assertTrue(body.get("result").get("tools").isArray());
            assertEquals(0, body.get("result").get("tools").size());
        }

        @Test
        void whenToolsCall_thenReturnInvalidParamsError() {
            EntityExchangeResult<byte[]> result = post(controller, USER, sessionId, TOOLS_CALL, 200);

            assertError(json(result), McpJsonRpc.INVALID_PARAMS_CODE, "3");
        }

        @Test
        void whenMethodIsNotSupported_thenReturnMethodNotFound() {
            EntityExchangeResult<byte[]> result = post(controller, USER, sessionId, RESOURCES_LIST, 200);

            assertError(json(result), McpJsonRpc.METHOD_NOT_FOUND_CODE, "4");
        }

        @Test
        void whenNotificationMethodIsNotSupported_thenReturnBadRequestWithoutId() {
            EntityExchangeResult<byte[]> result = post(controller, USER, sessionId, NOTIFICATIONS_PROGRESS, 400);

            assertError(json(result), McpJsonRpc.METHOD_NOT_FOUND_CODE, "null");
        }

        @Test
        void whenPingIsNotInTheAllowList_thenReturnMethodNotFound() {
            McpAggregationController restricted =
                controller(new McpMessageProperties(1048576, "initialize,notifications/initialized,tools/list"));
            String restrictedSession = post(restricted, USER, null, INITIALIZE, 200)
                .getResponseHeaders().getFirst(McpMessage.SESSION_ID_HEADER);

            EntityExchangeResult<byte[]> result = post(restricted, USER, restrictedSession, PING, 200);

            assertError(json(result), McpJsonRpc.METHOD_NOT_FOUND_CODE, "1");
        }

        @Test
        void whenANotificationMethodIsSentAsRequest_thenReturnInvalidRequest() {
            EntityExchangeResult<byte[]> result = post(controller, USER, sessionId,
                "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"notifications/initialized\"}", 400);

            assertError(json(result), McpJsonRpc.INVALID_REQUEST_CODE, "5");
        }

        @Test
        void whenDelete_thenReturn204AndSessionIsGone() {
            client(controller, USER).delete().uri(MCP_URL)
                .header(McpMessage.SESSION_ID_HEADER, sessionId)
                .exchange().expectStatus().isNoContent().expectBody().isEmpty();

            assertEquals(0, registry.size());
            post(controller, USER, sessionId, PING, 404);
        }

        @Test
        void whenGet_thenReturn405WithAllowHeader() {
            client(controller, USER).get().uri(MCP_URL)
                .header(McpMessage.SESSION_ID_HEADER, sessionId)
                .exchange()
                .expectStatus().isEqualTo(405)
                .expectHeader().valueEquals(HttpHeaders.ALLOW, "POST, DELETE")
                .expectBody().isEmpty();
        }

    }

    @Nested
    class GivenSessionProblems {

        @Test
        void whenSessionHeaderIsMissing_thenReturn404() {
            McpAggregationController controller = controller();
            initializeSession(USER);

            post(controller, USER, null, PING, 404);
        }

        @Test
        void whenSessionIsUnknown_thenReturn404() {
            McpAggregationController controller = controller();
            initializeSession(USER);

            post(controller, USER, "unknown-session", PING, 404);
        }

        @Test
        void whenSessionBelongsToAnotherPrincipal_thenReturn404AndOwnerKeepsIt() {
            McpAggregationController controller = controller();
            String sessionId = initializeSession(USER);

            post(controller, OTHER_USER, sessionId, PING, 404);

            post(controller, USER, sessionId, PING, 200);
        }

        @Test
        void whenAnotherPrincipalDeletesTheSession_thenReturn404AndOwnerKeepsIt() {
            McpAggregationController controller = controller();
            String sessionId = initializeSession(USER);

            client(controller, OTHER_USER).delete().uri(MCP_URL)
                .header(McpMessage.SESSION_ID_HEADER, sessionId)
                .exchange().expectStatus().isNotFound();

            post(controller, USER, sessionId, PING, 200);
        }

        @Test
        void whenSessionIsIdleBeyondTheTimeout_thenReturn404() {
            McpAggregationController controller = controller();
            String sessionId = initializeSession(USER);

            clock.advance(Duration.ofMinutes(30));

            post(controller, USER, sessionId, PING, 404);
            assertEquals(0, registry.size());
        }

        @Test
        void whenSessionIsIdleJustBeforeTheTimeout_thenItIsStillValid() {
            McpAggregationController controller = controller();
            String sessionId = initializeSession(USER);

            clock.advance(Duration.ofMinutes(29).plusSeconds(59));

            post(controller, USER, sessionId, PING, 200);
        }

        @Test
        void whenTheSessionIsUsed_thenTheIdleTimeoutRestarts() {
            McpAggregationController controller = controller();
            String sessionId = initializeSession(USER);

            clock.advance(Duration.ofMinutes(20));
            post(controller, USER, sessionId, PING, 200);
            clock.advance(Duration.ofMinutes(20));

            post(controller, USER, sessionId, PING, 200);
        }

        @Test
        void whenDeleteHasNoSession_thenReturn404() {
            client(controller(), USER).delete().uri(MCP_URL)
                .exchange().expectStatus().isNotFound();
        }

        @Test
        void whenGetHasNoSession_thenReturn404() {
            client(controller(), USER).get().uri(MCP_URL)
                .exchange().expectStatus().isNotFound();
        }

    }

    @Nested
    class GivenInvalidBodies {

        @Test
        void whenBodyIsMalformed_thenReturnParseError() {
            EntityExchangeResult<byte[]> result = post(controller(), USER, null, "{\"jsonrpc\":", 400);

            assertError(json(result), McpJsonRpc.PARSE_ERROR_CODE, "null");
        }

        @Test
        void whenBodyIsABatch_thenReturnInvalidRequest() {
            EntityExchangeResult<byte[]> result = post(controller(), USER, null,
                "[" + PING + "]", 400);

            assertError(json(result), McpJsonRpc.INVALID_REQUEST_CODE, "null");
        }

        @Test
        void whenBodyIsAResponse_thenReturnInvalidRequest() {
            EntityExchangeResult<byte[]> result = post(controller(), USER, null,
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}", 400);

            assertError(json(result), McpJsonRpc.INVALID_REQUEST_CODE, "1");
        }

        @Test
        void whenBodyIsEmpty_thenReturnParseError() {
            EntityExchangeResult<byte[]> result = post(controller(), USER, null, "", 400);

            assertError(json(result), McpJsonRpc.PARSE_ERROR_CODE, "null");
        }

        @Test
        void whenBodyIsOverTheLimit_thenReturn413() {
            McpAggregationController limited = controller(new McpMessageProperties(16, ""));

            EntityExchangeResult<byte[]> result = client(limited, USER).post().uri(MCP_URL)
                .contentType(MediaType.APPLICATION_JSON).bodyValue(INITIALIZE)
                .exchange().expectBody().returnResult();

            assertEquals(413, result.getStatus().value());
            assertEquals(0, registry.size());
        }

    }

    private static List<String> iterableToList(java.util.Iterator<String> names) {
        List<String> result = new java.util.ArrayList<>();
        names.forEachRemaining(result::add);
        return result;
    }

}
