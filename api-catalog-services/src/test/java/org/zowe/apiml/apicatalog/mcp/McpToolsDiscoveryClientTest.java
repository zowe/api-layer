/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.zowe.apiml.apicatalog.mcp.McpTestSupport.GATEWAY_BASE;
import static org.zowe.apiml.apicatalog.mcp.McpTestSupport.MCP_PATH;
import static org.zowe.apiml.apicatalog.mcp.McpTestSupport.MCP_URL;
import static org.zowe.apiml.apicatalog.mcp.McpTestSupport.SERVICE_ID;
import static org.zowe.apiml.apicatalog.mcp.McpTestSupport.USER_ID;

class McpToolsDiscoveryClientTest {

    private static final Instant NOW = Instant.parse("2026-12-18T10:00:00Z");
    private static final String SESSION_ID = "session-1";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private McpTestSupport.Recorder gateway;
    private String jwt;
    private McpToolsDiscoveryClient client;

    @BeforeEach
    void setUp() {
        gateway = new McpTestSupport.Recorder();
        jwt = McpTestSupport.jwt(USER_ID, NOW.plus(Duration.ofHours(1)));
        McpTechnicalUserAuthenticator authenticator = new McpTechnicalUserAuthenticator(
            gateway::webClient,
            McpTestSupport.gatewayClient(),
            objectMapper,
            McpTestSupport.COOKIE_NAME,
            Clock.fixed(NOW, ZoneOffset.UTC)
        );
        client = new McpToolsDiscoveryClient(
            gateway::webClient,
            authenticator,
            McpTestSupport.gatewayClient(),
            objectMapper
        );
    }

    private JsonNode parse(String text) {
        try {
            return objectMapper.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void respondStandard(Function<JsonNode, ClientResponse> toolsList) {
        gateway.respond(request -> {
            if (request.url().endsWith(McpTechnicalUserAuthenticator.LOGIN_PATH)) {
                return McpTestSupport.loginResponse(jwt);
            }
            if (request.method() == HttpMethod.DELETE) {
                return ClientResponse.create(HttpStatusCode.valueOf(204)).build();
            }
            JsonNode body = parse(request.body());
            String method = body.path("method").asText();
            if ("initialize".equals(method)) {
                return McpTestSupport.jsonWithHeader(200, McpToolsDiscoveryClient.SESSION_ID_HEADER, SESSION_ID,
                    McpTestSupport.initializeResult(body.get("id").asInt()));
            }
            if ("notifications/initialized".equals(method)) {
                return ClientResponse.create(HttpStatusCode.valueOf(202)).build();
            }
            if ("tools/list".equals(method)) {
                return toolsList.apply(body);
            }
            throw new IllegalStateException("Unexpected request " + request.method() + " " + request.url());
        });
    }

    private List<McpTestSupport.RecordedRequest> requestsOf(String method, String bodyMethod) {
        return gateway.requests().stream()
            .filter(request -> request.method() == HttpMethod.valueOf(method))
            .filter(request -> (bodyMethod == null) || bodyMethod.equals(parse(request.body()).path("method").asText()))
            .toList();
    }

    @Test
    void givenJsonResponses_whenDiscover_thenReturnsToolsAndActor() {
        respondStandard(body -> McpTestSupport.json(200, McpTestSupport.toolsResult(2, "weather", "admin")));

        McpToolsDiscoveryClient.DiscoveryResult result = client.discover(SERVICE_ID, MCP_PATH);

        assertEquals(USER_ID, result.discoveredAs());
        assertEquals(2, result.tools().size());
        assertEquals("weather", result.tools().get(0).name());
        assertEquals("Title of weather", result.tools().get(0).title());
        assertEquals("Description of weather", result.tools().get(0).description());
        JsonNode inputSchema = objectMapper.valueToTree(result.tools().get(0).inputSchema());
        assertEquals("object", inputSchema.path("type").asText());
        assertEquals("string", inputSchema.at("/properties/arg/type").asText());
        assertEquals("admin", result.tools().get(1).name());
    }

    @Test
    void givenJsonResponses_whenDiscover_thenLogsInInitializesAndListsTools() {
        respondStandard(body -> McpTestSupport.json(200, McpTestSupport.toolsResult(2, "weather", "admin")));

        client.discover(SERVICE_ID, MCP_PATH);

        List<McpTestSupport.RecordedRequest> requests = gateway.requests();
        assertEquals(5, requests.size());
        assertEquals(McpTechnicalUserAuthenticator.LOGIN_PATH, requests.get(0).url().substring(GATEWAY_BASE.length()));

        McpTestSupport.RecordedRequest initialize = requests.get(1);
        assertEquals(HttpMethod.POST, initialize.method());
        assertEquals(MCP_URL, initialize.url());
        assertEquals("Bearer " + jwt, initialize.header(HttpHeaders.AUTHORIZATION));
        assertTrue(initialize.header(HttpHeaders.ACCEPT).contains("application/json"));
        assertTrue(initialize.header(HttpHeaders.ACCEPT).contains("text/event-stream"));
        assertEquals(McpToolsDiscoveryClient.PROTOCOL_VERSION, initialize.header(McpToolsDiscoveryClient.PROTOCOL_VERSION_HEADER));
        assertNull(initialize.header(McpToolsDiscoveryClient.SESSION_ID_HEADER));
        JsonNode initBody = parse(initialize.body());
        assertEquals("2.0", initBody.path("jsonrpc").asText());
        assertEquals("initialize", initBody.path("method").asText());
        assertEquals(1, initBody.path("id").asInt());
        assertEquals(McpToolsDiscoveryClient.PROTOCOL_VERSION, initBody.at("/params/protocolVersion").asText());
        assertEquals(McpToolsDiscoveryClient.CLIENT_NAME, initBody.at("/params/clientInfo/name").asText());

        McpTestSupport.RecordedRequest initialized = requests.get(2);
        assertEquals("notifications/initialized", parse(initialized.body()).path("method").asText());
        assertNull(parse(initialized.body()).get("id"), "notifications/initialized must not carry an id");
        assertEquals(SESSION_ID, initialized.header(McpToolsDiscoveryClient.SESSION_ID_HEADER));

        McpTestSupport.RecordedRequest toolsList = requests.get(3);
        assertEquals(MCP_URL, toolsList.url());
        assertEquals(SESSION_ID, toolsList.header(McpToolsDiscoveryClient.SESSION_ID_HEADER));
        JsonNode toolsListBody = parse(toolsList.body());
        assertEquals("tools/list", toolsListBody.path("method").asText());
        assertEquals(2, toolsListBody.path("id").asInt());
        assertTrue(toolsListBody.at("/params").isObject());
        assertNull(toolsListBody.at("/params/cursor").textValue());
    }

    @Test
    void givenJsonResponses_whenDiscover_thenDeletesTheSession() {
        respondStandard(body -> McpTestSupport.json(200, McpTestSupport.toolsResult(2, "weather", "admin")));

        client.discover(SERVICE_ID, MCP_PATH);

        McpTestSupport.RecordedRequest delete = gateway.requests().get(4);
        assertEquals(HttpMethod.DELETE, delete.method());
        assertEquals(MCP_URL, delete.url());
        assertEquals("Bearer " + jwt, delete.header(HttpHeaders.AUTHORIZATION));
        assertEquals(SESSION_ID, delete.header(McpToolsDiscoveryClient.SESSION_ID_HEADER));
        assertEquals("", delete.body());
    }

    @Test
    void givenSseResponses_whenDiscover_thenMatchingEventsAreDecoded() {
        gateway.respond(request -> {
            if (request.url().endsWith(McpTechnicalUserAuthenticator.LOGIN_PATH)) {
                return McpTestSupport.loginResponse(jwt);
            }
            if (request.method() == HttpMethod.DELETE) {
                return ClientResponse.create(HttpStatusCode.valueOf(204)).build();
            }
            JsonNode body = parse(request.body());
            String method = body.path("method").asText();
            if ("initialize".equals(method)) {
                return McpTestSupport.sseWithHeader(200, McpToolsDiscoveryClient.SESSION_ID_HEADER, SESSION_ID,
                    "event: message\ndata: " + McpTestSupport.initializeResult(body.get("id").asInt()) + "\n\n");
            }
            if ("notifications/initialized".equals(method)) {
                return ClientResponse.create(HttpStatusCode.valueOf(202)).build();
            }
            String progress = "event: message\ndata: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\",\"params\":{\"progress\":1}}\n\n";
            return McpTestSupport.sse(200, progress + "data: " + McpTestSupport.toolsResult(body.get("id").asInt(), "sse_tool") + "\n\n");
        });

        McpToolsDiscoveryClient.DiscoveryResult result = client.discover(SERVICE_ID, MCP_PATH);

        assertEquals(1, result.tools().size());
        assertEquals("sse_tool", result.tools().get(0).name());
        assertEquals(5, gateway.requests().size());
    }

    @Test
    void givenPaginatedToolsList_whenDiscover_thenFollowsNextCursor() {
        respondStandard(body -> {
            if (body.at("/params").has("cursor")) {
                assertEquals("cursor-2", body.at("/params/cursor").asText());
                return McpTestSupport.json(200, McpTestSupport.toolsResult(body.get("id").asInt(), "admin"));
            }
            return McpTestSupport.jsonWithHeader(200, McpToolsDiscoveryClient.SESSION_ID_HEADER, SESSION_ID,
                McpTestSupport.toolsResultWithCursor(body.get("id").asInt(), "cursor-2", "weather"));
        });

        McpToolsDiscoveryClient.DiscoveryResult result = client.discover(SERVICE_ID, MCP_PATH);

        assertEquals(List.of("weather", "admin"), result.tools().stream().map(tool -> tool.name()).toList());
        List<McpTestSupport.RecordedRequest> toolsList = requestsOf("POST", "tools/list");
        assertEquals(2, toolsList.size());
        assertEquals("cursor-2", parse(toolsList.get(1).body()).at("/params/cursor").asText());
        assertEquals(3, parse(toolsList.get(1).body()).path("id").asInt());
        assertEquals(SESSION_ID, toolsList.get(1).header(McpToolsDiscoveryClient.SESSION_ID_HEADER));
        assertEquals(HttpMethod.DELETE, gateway.requests().get(gateway.requests().size() - 1).method());
    }

    @Test
    void givenMoreThanTwentyPages_whenDiscover_thenFailsAtPageCapAndStillDeletesSession() {
        respondStandard(body -> McpTestSupport.jsonWithHeader(200, McpToolsDiscoveryClient.SESSION_ID_HEADER, SESSION_ID,
            McpTestSupport.toolsResultWithCursor(body.get("id").asInt(), "cursor-" + body.get("id").asInt(), "tool")));

        McpDiscoveryException exception = assertThrows(McpDiscoveryException.class,
            () -> client.discover(SERVICE_ID, MCP_PATH));

        assertTrue(exception.getMessage().contains("limit of 20 pages"), exception.getMessage());
        assertEquals(McpDiscoveryLimits.MAX_PAGES, requestsOf("POST", "tools/list").size());
        assertEquals(HttpMethod.DELETE, gateway.requests().get(gateway.requests().size() - 1).method());
        assertEquals(SESSION_ID, gateway.requests().get(gateway.requests().size() - 1).header(McpToolsDiscoveryClient.SESSION_ID_HEADER));
    }

    @Test
    void givenRepeatedCursor_whenDiscover_thenFails() {
        respondStandard(body -> McpTestSupport.jsonWithHeader(200, McpToolsDiscoveryClient.SESSION_ID_HEADER, SESSION_ID,
            McpTestSupport.toolsResultWithCursor(body.get("id").asInt(), "same-cursor", "tool")));

        McpDiscoveryException exception = assertThrows(McpDiscoveryException.class,
            () -> client.discover(SERVICE_ID, MCP_PATH));

        assertTrue(exception.getMessage().contains("repeated cursor"), exception.getMessage());
    }

    @Test
    void givenToolsListHttpError_whenDiscover_thenFailsWithStatusAndDeletesSession() {
        respondStandard(body -> McpTestSupport.json(500, "{\"error\":\"secret body must not leak\"}"));

        McpDiscoveryException exception = assertThrows(McpDiscoveryException.class,
            () -> client.discover(SERVICE_ID, MCP_PATH));

        assertEquals("tools/list failed: HTTP 500 Internal Server Error", exception.getMessage());
        assertEquals(HttpMethod.DELETE, gateway.requests().get(gateway.requests().size() - 1).method());
    }

    @Test
    void givenToolsListJsonRpcError_whenDiscover_thenFailsWithCodeAndDeletesSession() {
        respondStandard(body -> McpTestSupport.json(200,
            "{\"jsonrpc\":\"2.0\",\"id\":" + body.get("id").asInt() + ",\"error\":{\"code\":-32603,\"message\":\"internal secret\"}}"));

        McpDiscoveryException exception = assertThrows(McpDiscoveryException.class,
            () -> client.discover(SERVICE_ID, MCP_PATH));

        assertEquals("tools/list returned JSON-RPC error -32603", exception.getMessage());
        assertEquals(HttpMethod.DELETE, gateway.requests().get(gateway.requests().size() - 1).method());
    }

    @Test
    void givenInitializeHttpError_whenDiscover_thenFailsWithoutSessionDelete() {
        gateway.respond(request -> {
            if (request.url().endsWith(McpTechnicalUserAuthenticator.LOGIN_PATH)) {
                return McpTestSupport.loginResponse(jwt);
            }
            return McpTestSupport.json(502, "bad gateway");
        });

        McpDiscoveryException exception = assertThrows(McpDiscoveryException.class,
            () -> client.discover(SERVICE_ID, MCP_PATH));

        assertEquals("initialize failed: HTTP 502 Bad Gateway", exception.getMessage());
        assertTrue(requestsOf("DELETE", null).isEmpty());
    }

    @Test
    void givenMalformedInitializeResponse_whenDiscover_thenFailsAndDeletesIssuedSession() {
        gateway.respond(request -> {
            if (request.url().endsWith(McpTechnicalUserAuthenticator.LOGIN_PATH)) {
                return McpTestSupport.loginResponse(jwt);
            }
            if (request.method() == HttpMethod.DELETE) {
                return ClientResponse.create(HttpStatusCode.valueOf(204)).build();
            }
            return McpTestSupport.jsonWithHeader(200, McpToolsDiscoveryClient.SESSION_ID_HEADER, SESSION_ID, "{not-json");
        });

        McpDiscoveryException exception = assertThrows(McpDiscoveryException.class,
            () -> client.discover(SERVICE_ID, MCP_PATH));

        assertEquals("initialize response did not contain a matching JSON-RPC response", exception.getMessage());
        List<McpTestSupport.RecordedRequest> deletes = requestsOf("DELETE", null);
        assertEquals(1, deletes.size());
        assertEquals(MCP_URL, deletes.get(0).url());
        assertEquals(SESSION_ID, deletes.get(0).header(McpToolsDiscoveryClient.SESSION_ID_HEADER));
    }

    @Test
    void givenInitializeJsonRpcErrorWithSession_whenDiscover_thenFailsAndDeletesIssuedSession() {
        gateway.respond(request -> {
            if (request.url().endsWith(McpTechnicalUserAuthenticator.LOGIN_PATH)) {
                return McpTestSupport.loginResponse(jwt);
            }
            if (request.method() == HttpMethod.DELETE) {
                return ClientResponse.create(HttpStatusCode.valueOf(204)).build();
            }
            JsonNode body = parse(request.body());
            return McpTestSupport.jsonWithHeader(200, McpToolsDiscoveryClient.SESSION_ID_HEADER, SESSION_ID,
                "{\"jsonrpc\":\"2.0\",\"id\":" + body.get("id").asInt()
                    + ",\"error\":{\"code\":-32603,\"message\":\"initialize failed\"}}");
        });

        McpDiscoveryException exception = assertThrows(McpDiscoveryException.class,
            () -> client.discover(SERVICE_ID, MCP_PATH));

        assertEquals("initialize returned JSON-RPC error -32603", exception.getMessage());
        List<McpTestSupport.RecordedRequest> deletes = requestsOf("DELETE", null);
        assertEquals(1, deletes.size());
        assertEquals(SESSION_ID, deletes.get(0).header(McpToolsDiscoveryClient.SESSION_ID_HEADER));
    }

    @Test
    void givenToolsListUnauthorizedOnce_whenDiscover_thenReLoginsOnceAndRetries() {
        String renewedJwt = McpTestSupport.jwt(USER_ID, NOW.plus(Duration.ofHours(2)));
        int[] logins = {0};
        int[] toolsListCalls = {0};
        gateway.respond(request -> {
            if (request.url().endsWith(McpTechnicalUserAuthenticator.LOGIN_PATH)) {
                logins[0]++;
                return McpTestSupport.loginResponse((logins[0] == 1) ? jwt : renewedJwt);
            }
            if (request.method() == HttpMethod.DELETE) {
                return ClientResponse.create(HttpStatusCode.valueOf(204)).build();
            }
            JsonNode body = parse(request.body());
            String method = body.path("method").asText();
            if ("initialize".equals(method)) {
                return McpTestSupport.jsonWithHeader(200, McpToolsDiscoveryClient.SESSION_ID_HEADER, SESSION_ID,
                    McpTestSupport.initializeResult(body.get("id").asInt()));
            }
            if ("notifications/initialized".equals(method)) {
                return ClientResponse.create(HttpStatusCode.valueOf(202)).build();
            }
            toolsListCalls[0]++;
            if (toolsListCalls[0] == 1) {
                return McpTestSupport.json(401, "unauthorized");
            }
            assertEquals("Bearer " + renewedJwt, request.header(HttpHeaders.AUTHORIZATION));
            return McpTestSupport.json(200, McpTestSupport.toolsResult(body.get("id").asInt(), "weather"));
        });

        McpToolsDiscoveryClient.DiscoveryResult result = client.discover(SERVICE_ID, MCP_PATH);

        assertEquals(1, result.tools().size());
        assertEquals(2, logins[0]);
        assertEquals(2, toolsListCalls[0]);
        List<McpTestSupport.RecordedRequest> toolsList = requestsOf("POST", "tools/list");
        assertEquals("Bearer " + jwt, toolsList.get(0).header(HttpHeaders.AUTHORIZATION));
        assertEquals("Bearer " + renewedJwt, toolsList.get(1).header(HttpHeaders.AUTHORIZATION));
    }

    @Test
    void givenToolsListAlwaysUnauthorized_whenDiscover_thenReLoginsOnlyOnce() {
        int[] logins = {0};
        int[] toolsListCalls = {0};
        gateway.respond(request -> {
            if (request.url().endsWith(McpTechnicalUserAuthenticator.LOGIN_PATH)) {
                logins[0]++;
                return McpTestSupport.loginResponse(McpTestSupport.jwt(USER_ID + logins[0], NOW.plus(Duration.ofHours(1))));
            }
            if (request.method() == HttpMethod.DELETE) {
                return ClientResponse.create(HttpStatusCode.valueOf(204)).build();
            }
            JsonNode body = parse(request.body());
            String method = body.path("method").asText();
            if ("initialize".equals(method)) {
                return McpTestSupport.jsonWithHeader(200, McpToolsDiscoveryClient.SESSION_ID_HEADER, SESSION_ID,
                    McpTestSupport.initializeResult(body.get("id").asInt()));
            }
            if ("notifications/initialized".equals(method)) {
                return ClientResponse.create(HttpStatusCode.valueOf(202)).build();
            }
            toolsListCalls[0]++;
            return McpTestSupport.json(401, "unauthorized");
        });

        McpDiscoveryException exception = assertThrows(McpDiscoveryException.class,
            () -> client.discover(SERVICE_ID, MCP_PATH));

        assertEquals("tools/list failed: HTTP 401 Unauthorized", exception.getMessage());
        assertEquals(2, logins[0]);
        assertEquals(2, toolsListCalls[0]);
    }

    @Test
    void givenOversizedResponse_whenDiscover_thenFailsWithSizeReason() {
        String oversized = "x".repeat(McpDiscoveryLimits.MAX_RESPONSE_BYTES + 1);
        respondStandard(body -> McpTestSupport.json(200, oversized));

        McpDiscoveryException exception = assertThrows(McpDiscoveryException.class,
            () -> client.discover(SERVICE_ID, MCP_PATH));

        assertEquals("response body exceeds 10 MiB", exception.getMessage());
    }

    @Test
    void givenTransportError_whenDiscover_thenFailsWithShortReason() {
        gateway.respondMono(request -> request.url().endsWith(McpTechnicalUserAuthenticator.LOGIN_PATH)
            ? Mono.just(McpTestSupport.loginResponse(jwt))
            : Mono.error(new IllegalStateException("connection reset by peer with sensitive detail")));

        McpDiscoveryException exception = assertThrows(McpDiscoveryException.class,
            () -> client.discover(SERVICE_ID, MCP_PATH));

        assertEquals("Gateway request failed (IllegalStateException)", exception.getMessage());
    }

}
