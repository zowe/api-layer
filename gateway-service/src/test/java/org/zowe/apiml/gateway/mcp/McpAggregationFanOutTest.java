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
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.ReactiveDiscoveryClient;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.http.server.reactive.ServerHttpResponseDecorator;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpResponse;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.ServerWebExchangeDecorator;
import org.zowe.apiml.mcp.McpServiceMetadata;
import org.zowe.apiml.product.opentelemetry.OtelRequestContext;
import org.zowe.apiml.product.version.VersionInfo;
import org.zowe.apiml.product.version.VersionInfoDetails;
import org.zowe.apiml.product.version.VersionService;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Fan-out of the aggregated MCP endpoint to the backend MCP servers through the Gateway's own
 * loopback route. The fake backend stands in for the Gateway loopback (its URL is the external
 * URL of the Gateway) and, at the same time, for the backend MCP servers behind it.
 */
class McpAggregationFanOutTest {

    private static final String USER = "USER1";
    private static final String MCP_URL = McpAggregationController.MCP_URL;
    private static final String AUTHORIZATION = "Bearer token-of-user1";
    private static final String INITIALIZE = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\","
        + "\"params\":{\"protocolVersion\":\"2025-11-25\",\"capabilities\":{},\"clientInfo\":{\"name\":\"test\",\"version\":\"1\"}}}";
    private static final String TOOLS_LIST = "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}";
    private static final String PING = "{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"ping\"}";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final VersionService versionService = mock(VersionService.class);
    private final ReactiveDiscoveryClient discoveryClient = mock(ReactiveDiscoveryClient.class);
    private final Map<String, List<ServiceInstance>> services = new HashMap<>();

    private FakeMcpBackend loopback;
    private McpAggregationProperties aggregationProperties;
    private McpAggregationSessionRegistry registry;
    private McpAggregationBackendClient backendClient;
    private McpProperties mcpProperties;

    @BeforeEach
    void setUp() throws Exception {
        when(versionService.getVersion())
            .thenReturn(new VersionInfo(null, new VersionInfoDetails("3.5.0", "1", "abc1234")));
        when(discoveryClient.getServices())
            .thenAnswer(invocation -> Flux.fromIterable(new ArrayList<>(services.keySet())));
        when(discoveryClient.getInstances(anyString()))
            .thenAnswer(invocation -> Flux.fromIterable(services.getOrDefault(invocation.getArgument(0), List.of())));
        loopback = new FakeMcpBackend();
    }

    @AfterEach
    void tearDown() {
        loopback.close();
    }

    private McpAggregationController controller() {
        return controller(Duration.ofSeconds(10));
    }

    private McpAggregationController controller(Duration backendTimeout) {
        return controller(backendTimeout, new McpResponseProperties(1048576));
    }

    private McpAggregationController controller(Duration backendTimeout, McpResponseProperties responseProperties) {
        aggregationProperties = new McpAggregationProperties(
            true, Duration.ofMinutes(30), 1000, "__", backendTimeout);
        registry = new McpAggregationSessionRegistry(aggregationProperties, new MutableClock(Instant.now()));
        mcpProperties = new McpProperties("", loopback.url());
        backendClient = new McpAggregationBackendClient(
            WebClient.builder().build(), mcpProperties, aggregationProperties,
            responseProperties, objectMapper);
        McpOpenApiTools openApiTools = mock(McpOpenApiTools.class);
        when(openApiTools.list(anyString(), any())).thenReturn(Mono.just(List.of()));
        when(openApiTools.find(anyString(), anyString())).thenReturn(Mono.empty());
        return new McpAggregationController(
            aggregationProperties, registry, new McpMessageProperties(1048576, ""),
            objectMapper, versionService, mcpProperties,
            new McpAggregationBackends(discoveryClient), backendClient, openApiTools,
            mock(McpOpenApiToolExecutor.class));
    }

    private FakeMcpBackend.Endpoint backend(McpAggregationController controller, String serviceId, String path) {
        services.computeIfAbsent(serviceId, key -> new ArrayList<>()).add(instance(serviceId, path));
        return loopback.endpoint(path);
    }

    private static ServiceInstance instance(String serviceId, String path) {
        return instance(serviceId, path, "backend-host", 9999);
    }

    private static ServiceInstance instance(String serviceId, String path, String host, int port) {
        Map<String, String> metadata = new HashMap<>();
        metadata.put(McpServiceMetadata.MCP_ENABLED, "true");
        metadata.put(McpServiceMetadata.MCP_PATH, path);
        return new DefaultServiceInstance(serviceId + "-1", serviceId, host, port, false, metadata);
    }

    private WebTestClient client(McpAggregationController controller) {
        return WebTestClient.bindToController(controller)
            .webFilter((exchange, chain) -> chain.filter(exchange)
                .contextWrite(ReactiveSecurityContextHolder.withAuthentication(
                    UsernamePasswordAuthenticationToken.authenticated(USER, null, List.of()))))
            .build();
    }

    private EntityExchangeResult<byte[]> post(
        McpAggregationController controller, String sessionId, String authorization, String body
    ) {
        WebTestClient.RequestBodySpec request = client(controller).post().uri(MCP_URL)
            .contentType(MediaType.APPLICATION_JSON)
            .header(HttpHeaders.ACCEPT, "application/json, text/event-stream");
        if (sessionId != null) {
            request = request.header(McpMessage.SESSION_ID_HEADER, sessionId);
        }
        if (authorization != null) {
            request = request.header(HttpHeaders.AUTHORIZATION, authorization);
        }
        return request.bodyValue(body).exchange()
            .expectStatus().isOk()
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

    private String initialize(McpAggregationController controller) {
        EntityExchangeResult<byte[]> result = post(controller, null, AUTHORIZATION, INITIALIZE);
        String sessionId = result.getResponseHeaders().getFirst(McpMessage.SESSION_ID_HEADER);
        assertNotNull(sessionId);
        return sessionId;
    }

    private List<String> toolNames(JsonNode response) {
        List<String> names = new ArrayList<>();
        response.path(McpJsonRpc.FIELD_RESULT).path("tools").forEach(tool -> names.add(tool.path("name").asText()));
        return names;
    }

    private ListAppender<ILoggingEvent> captureControllerLogs() {
        Logger logger = (Logger) LoggerFactory.getLogger(McpAggregationController.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        return appender;
    }

    private long warnCount(ListAppender<ILoggingEvent> appender) {
        return appender.list.stream().filter(event -> event.getLevel() == Level.WARN).count();
    }

    private static String call(String id, String name) {
        return "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"method\":\"tools/call\",\"params\":{\"name\":\"" + name
            + "\",\"arguments\":{\"query\":\"value\"}}}";
    }

    @Test
    void givenTwoBackends_whenToolsList_thenMergeAllToolsNamespacedAndSeparatedByService() {
        McpAggregationController controller = controller();
        backend(controller, "svcb", "/svcb/api/v1/mcp").toolPages(List.of(List.of("search")));
        backend(controller, "svca", "/svca/api/v1/mcp").toolPages(List.of(List.of("search", "list-datasets")));
        String sessionId = initialize(controller);

        JsonNode response = json(post(controller, sessionId, AUTHORIZATION, TOOLS_LIST));

        assertEquals(List.of("svca__search", "svca__list-datasets", "svcb__search"), toolNames(response));
        assertEquals(2, response.get(McpJsonRpc.FIELD_ID).asInt());
        assertFalse(response.path(McpJsonRpc.FIELD_RESULT).has("nextCursor"));
        assertEquals(List.of("initialize", "notifications/initialized", "tools/list"),
            loopback.endpoint("/svca/api/v1/mcp").initializeMethods());
        assertEquals(List.of("initialize", "notifications/initialized", "tools/list"),
            loopback.endpoint("/svcb/api/v1/mcp").initializeMethods());

        List<FakeMcpBackend.Recorded> listRequests = loopback.requests("/svca/api/v1/mcp", "POST").stream()
            .filter(request -> "tools/list".equals(request.json().path("method").asText()))
            .toList();
        assertEquals(1, listRequests.size());
        FakeMcpBackend.Recorded listRequest = listRequests.get(0);
        assertEquals(AUTHORIZATION, listRequest.header(HttpHeaders.AUTHORIZATION));
        assertEquals("backend-session-1", listRequest.header(McpMessage.SESSION_ID_HEADER));
        assertEquals("2025-11-25", listRequest.header(McpMessage.PROTOCOL_VERSION_HEADER));
        assertTrue(listRequest.header(HttpHeaders.ACCEPT).contains(MediaType.TEXT_EVENT_STREAM_VALUE));
    }

    @Test
    void givenPaginatedBackend_whenToolsList_thenMergeAllPagesIntoOnePage() {
        McpAggregationController controller = controller();
        backend(controller, "svca", "/svca/api/v1/mcp")
            .toolPages(List.of(List.of("one", "two"), List.of("three"), List.of("four")));
        String sessionId = initialize(controller);

        JsonNode response = json(post(controller, sessionId, AUTHORIZATION, TOOLS_LIST));

        assertEquals(List.of("svca__one", "svca__two", "svca__three", "svca__four"), toolNames(response));
        assertFalse(response.path(McpJsonRpc.FIELD_RESULT).has("nextCursor"));

        List<String> cursors = loopback.requests("/svca/api/v1/mcp", "POST").stream()
            .filter(request -> "tools/list".equals(request.json().path("method").asText()))
            .map(request -> request.json().path("params").path("cursor").asText("<none>"))
            .toList();
        assertEquals(List.of("<none>", "page-1", "page-2"), cursors);
    }

    @Test
    void givenBackendDown_whenToolsList_thenOmitItKeepTheOthersAndLogOneWarn() {
        McpAggregationController controller = controller();
        backend(controller, "svca", "/svca/api/v1/mcp").failureStatus(500);
        backend(controller, "svcb", "/svcb/api/v1/mcp").toolPages(List.of(List.of("ok")));
        String sessionId = initialize(controller);
        ListAppender<ILoggingEvent> logs = captureControllerLogs();

        JsonNode response = json(post(controller, sessionId, AUTHORIZATION, TOOLS_LIST));

        Logger logger = (Logger) LoggerFactory.getLogger(McpAggregationController.class);
        logger.detachAppender(logs);
        assertEquals(List.of("svcb__ok"), toolNames(response));
        assertEquals(1, warnCount(logs));
    }

    @Test
    void givenBackendTimeout_whenToolsList_thenOmitItKeepTheOthers() {
        McpAggregationController controller = controller(Duration.ofMillis(300));
        backend(controller, "svca", "/svca/api/v1/mcp").delayMillis(2000).toolPages(List.of(List.of("slow")));
        backend(controller, "svcb", "/svcb/api/v1/mcp").toolPages(List.of(List.of("fast")));
        String sessionId = initialize(controller);

        long start = System.nanoTime();
        JsonNode response = json(post(controller, sessionId, AUTHORIZATION, TOOLS_LIST));
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertEquals(List.of("svcb__fast"), toolNames(response));
        assertTrue(elapsed.toMillis() < 2000, "the slow backend must be timed out, elapsed " + elapsed.toMillis());
    }

    @Test
    void givenEndlessCursor_whenToolsList_thenOmitTheBackendAfterMaxPagesAndKeepTheOthers() {
        McpAggregationController controller = controller(Duration.ofSeconds(3));
        backend(controller, "svca", "/svca/api/v1/mcp").endlessPages().toolPages(List.of(List.of("loop")));
        backend(controller, "svcb", "/svcb/api/v1/mcp").toolPages(List.of(List.of("ok")));
        String sessionId = initialize(controller);
        ListAppender<ILoggingEvent> logs = captureControllerLogs();

        JsonNode response = json(post(controller, sessionId, AUTHORIZATION, TOOLS_LIST));

        Logger logger = (Logger) LoggerFactory.getLogger(McpAggregationController.class);
        logger.detachAppender(logs);
        assertEquals(List.of("svcb__ok"), toolNames(response));
        assertEquals(1, warnCount(logs));
        long pages = loopback.requests("/svca/api/v1/mcp", "POST").stream()
            .filter(request -> "tools/list".equals(request.json().path("method").asText()))
            .count();
        assertEquals(100, pages, "a backend whose cursor never ends must be given up after 100 pages");
    }

    @Test
    void givenBackendToolListOverTheResponseBodyLimit_whenToolsList_thenOmitItKeepTheOthers() {
        McpAggregationController controller = controller(Duration.ofSeconds(5), new McpResponseProperties(600));
        backend(controller, "svca", "/svca/api/v1/mcp").toolPages(List.of(
            List.of("a"), List.of("b"), List.of("c"), List.of("d"), List.of("e"), List.of("f")));
        backend(controller, "svcb", "/svcb/api/v1/mcp").toolPages(List.of(List.of("ok")));
        String sessionId = initialize(controller);
        ListAppender<ILoggingEvent> logs = captureControllerLogs();

        JsonNode response = json(post(controller, sessionId, AUTHORIZATION, TOOLS_LIST));

        Logger logger = (Logger) LoggerFactory.getLogger(McpAggregationController.class);
        logger.detachAppender(logs);
        assertEquals(List.of("svcb__ok"), toolNames(response));
        assertEquals(1, warnCount(logs));
    }

    @Test
    void givenNoMcpService_whenToolsList_thenReturnEmptyListAndCallNoBackend() {
        McpAggregationController controller = controller();
        Map<String, String> metadata = new HashMap<>();
        metadata.put(McpServiceMetadata.MCP_ENABLED, "false");
        metadata.put(McpServiceMetadata.MCP_PATH, "/ordinary/mcp");
        services.put("ordinary", List.of(
            new DefaultServiceInstance("ordinary-1", "ordinary", "localhost", 9999, false, metadata)));
        String sessionId = initialize(controller);

        JsonNode response = json(post(controller, sessionId, AUTHORIZATION, TOOLS_LIST));

        assertEquals(List.of(), toolNames(response));
        assertTrue(loopback.requests().isEmpty());
    }

    @Test
    void givenInitializeAndPing_whenNoToolsAreListed_thenNoBackendIsContacted() {
        McpAggregationController controller = controller();
        backend(controller, "svca", "/svca/api/v1/mcp").toolPages(List.of(List.of("one")));
        String sessionId = initialize(controller);

        post(controller, sessionId, AUTHORIZATION, PING);

        assertTrue(loopback.requests().isEmpty());
    }

    @Test
    void givenMcpBackend_whenToolsList_thenCredentialIsSentOnlyToTheLoopbackNeverToTheInstanceHost() throws Exception {
        McpAggregationController controller = controller();
        try (FakeMcpBackend backendHost = new FakeMcpBackend()) {
            String path = "/svca/api/v1/mcp";
            services.put("svca", List.of(instance("svca", path, "localhost", backendHost.port())));
            loopback.endpoint(path).toolPages(List.of(List.of("one")));
            String sessionId = initialize(controller);

            post(controller, sessionId, AUTHORIZATION, TOOLS_LIST);

            assertTrue(backendHost.requests().isEmpty(), "the instance host must never be called directly");
            assertFalse(loopback.requests(path).isEmpty());
            assertTrue(loopback.requests(path).stream()
                .allMatch(request -> AUTHORIZATION.equals(request.header(HttpHeaders.AUTHORIZATION))));
        }
    }

    @Test
    void givenUnknownServiceOrMalformedToolName_whenToolsCall_thenReturnInvalidParams() {
        McpAggregationController controller = controller();
        backend(controller, "svca", "/svca/api/v1/mcp").toolPages(List.of(List.of("search")));
        String sessionId = initialize(controller);

        for (String name : List.of("unknown__search", "noseparator", "svca__")) {
            JsonNode response = json(post(controller, sessionId, AUTHORIZATION, call("3", name)));
            assertNull(response.get(McpJsonRpc.FIELD_RESULT));
            assertEquals(McpJsonRpc.INVALID_PARAMS_CODE,
                response.get(McpJsonRpc.FIELD_ERROR).path("code").asInt());
            assertEquals("3", response.get(McpJsonRpc.FIELD_ID).toString());
        }
        assertTrue(loopback.requests().isEmpty());
    }

    @Test
    void givenKnownService_whenToolsCall_thenStripPrefixReuseTheSessionAndKeepTheRequestId() {
        McpAggregationController controller = controller();
        backend(controller, "svca", "/svca/api/v1/mcp").toolPages(List.of(List.of("search")));
        String sessionId = initialize(controller);

        JsonNode numberId = json(post(controller, sessionId, AUTHORIZATION, call("3", "svca__search")));
        JsonNode stringId = json(post(controller, sessionId, AUTHORIZATION, call("\"req-1\"", "svca__search")));

        assertEquals(3, numberId.get(McpJsonRpc.FIELD_ID).asInt());
        assertTrue(numberId.get(McpJsonRpc.FIELD_ID).isNumber());
        assertEquals("req-1", stringId.get(McpJsonRpc.FIELD_ID).asText());
        assertTrue(stringId.get(McpJsonRpc.FIELD_ID).isTextual());
        assertEquals("called search",
            stringId.path(McpJsonRpc.FIELD_RESULT).path("content").get(0).path("text").asText());

        FakeMcpBackend.Endpoint endpoint = loopback.endpoint("/svca/api/v1/mcp");
        assertEquals(List.of("initialize", "notifications/initialized", "tools/call", "tools/call"),
            endpoint.initializeMethods());
        List<FakeMcpBackend.Recorded> calls = loopback.requests("/svca/api/v1/mcp", "POST").stream()
            .filter(request -> "tools/call".equals(request.json().path("method").asText()))
            .toList();
        assertEquals(2, calls.size());
        calls.forEach(request -> {
            assertEquals("search", request.json().path("params").path("name").asText());
            assertEquals("{\"query\":\"value\"}", request.json().path("params").path("arguments").toString());
            assertEquals(AUTHORIZATION, request.header(HttpHeaders.AUTHORIZATION));
            assertEquals("backend-session-1", request.header(McpMessage.SESSION_ID_HEADER));
        });
    }

    @Test
    void givenToolNameContainingTheSeparator_whenToolsCall_thenSplitOnTheFirstSeparatorOnly() {
        McpAggregationController controller = controller();
        backend(controller, "svca", "/svca/api/v1/mcp").toolPages(List.of(List.of("deep__tool")));
        String sessionId = initialize(controller);

        JsonNode listed = json(post(controller, sessionId, AUTHORIZATION, TOOLS_LIST));
        assertEquals(List.of("svca__deep__tool"), toolNames(listed));

        JsonNode response = json(post(controller, sessionId, AUTHORIZATION, call("5", "svca__deep__tool")));

        assertEquals(5, response.get(McpJsonRpc.FIELD_ID).asInt());
        assertEquals("deep__tool", loopback.requests("/svca/api/v1/mcp", "POST").stream()
            .filter(request -> "tools/call".equals(request.json().path("method").asText()))
            .findFirst().orElseThrow().json().path("params").path("name").asText());
        assertEquals("called deep__tool",
            response.path(McpJsonRpc.FIELD_RESULT).path("content").get(0).path("text").asText());
    }

    @Test
    void givenFailingBackend_whenToolsCall_thenReturnInternalError() {
        McpAggregationController controller = controller();
        backend(controller, "svca", "/svca/api/v1/mcp").failureStatus(500);
        String sessionId = initialize(controller);

        JsonNode response = json(post(controller, sessionId, AUTHORIZATION, call("6", "svca__search")));

        assertNull(response.get(McpJsonRpc.FIELD_RESULT));
        assertEquals(McpJsonRpc.INTERNAL_ERROR_CODE, response.get(McpJsonRpc.FIELD_ERROR).path("code").asInt());
        assertEquals("6", response.get(McpJsonRpc.FIELD_ID).toString());
    }

    @Test
    void givenBackendForbidden_whenToolsCall_thenRelayTheStatusAndTheBody() {
        McpAggregationController controller = controller();
        FakeMcpBackend.Endpoint endpoint = backend(controller, "svca", "/svca/api/v1/mcp");
        endpoint.toolPages(List.of(List.of("search")));
        endpoint.onCall((exchange, request) -> FakeMcpBackend.send(exchange, 403, "application/json",
            "{\"jsonrpc\":\"2.0\",\"id\":7,\"error\":{\"code\":-32003,\"message\":\"Access denied\"}}"));
        String sessionId = initialize(controller);

        WebTestClient.ResponseSpec response = client(controller).post().uri(MCP_URL)
            .contentType(MediaType.APPLICATION_JSON)
            .header(HttpHeaders.AUTHORIZATION, AUTHORIZATION)
            .header(McpMessage.SESSION_ID_HEADER, sessionId)
            .bodyValue(call("7", "svca__search"))
            .exchange();

        response.expectStatus().isForbidden()
            .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
            .expectBody()
            .jsonPath("$.id").isEqualTo(7)
            .jsonPath("$.error.code").isEqualTo(-32003);
    }

    @Test
    void givenUnknownToolOfKnownService_whenToolsCall_thenRelayTheBackendInvalidParams() {
        McpAggregationController controller = controller();
        FakeMcpBackend.Endpoint endpoint = backend(controller, "svca", "/svca/api/v1/mcp");
        endpoint.toolPages(List.of(List.of("search")));
        endpoint.onCall((exchange, request) -> FakeMcpBackend.send(exchange, 200, "application/json",
            "{\"jsonrpc\":\"2.0\",\"id\":" + request.json().get("id")
                + ",\"error\":{\"code\":-32602,\"message\":\"Unknown tool\"}}"));
        String sessionId = initialize(controller);

        JsonNode response = json(post(controller, sessionId, AUTHORIZATION, call("\"x-1\"", "svca__no-such-tool")));

        assertEquals("x-1", response.get(McpJsonRpc.FIELD_ID).asText());
        assertEquals(McpJsonRpc.INVALID_PARAMS_CODE, response.get(McpJsonRpc.FIELD_ERROR).path("code").asInt());
        assertEquals("no-such-tool", loopback.requests("/svca/api/v1/mcp", "POST").stream()
            .filter(request -> "tools/call".equals(request.json().path("method").asText()))
            .findFirst().orElseThrow().json().path("params").path("name").asText());
    }

    @Test
    void givenInitializedBackends_whenDeleteSession_thenDeleteEachBackendSessionBestEffort() {
        McpAggregationController controller = controller();
        FakeMcpBackend.Endpoint first = backend(controller, "svca", "/svca/api/v1/mcp")
            .toolPages(List.of(List.of("one")));
        FakeMcpBackend.Endpoint second = backend(controller, "svcb", "/svcb/api/v1/mcp")
            .toolPages(List.of(List.of("two")));
        String sessionId = initialize(controller);
        post(controller, sessionId, AUTHORIZATION, TOOLS_LIST);
        backend(controller, "svcc", "/svcc/api/v1/mcp").toolPages(List.of(List.of("three")));

        first.failureStatus(500);
        client(controller).delete().uri(MCP_URL)
            .header(HttpHeaders.AUTHORIZATION, AUTHORIZATION)
            .header(McpMessage.SESSION_ID_HEADER, sessionId)
            .exchange()
            .expectStatus().isNoContent();

        List<FakeMcpBackend.Recorded> firstDeletes = loopback.requests("/svca/api/v1/mcp", "DELETE");
        List<FakeMcpBackend.Recorded> secondDeletes = loopback.requests("/svcb/api/v1/mcp", "DELETE");
        assertEquals(1, firstDeletes.size());
        assertEquals(1, secondDeletes.size());
        assertEquals("backend-session-1", secondDeletes.get(0).header(McpMessage.SESSION_ID_HEADER));
        assertEquals(AUTHORIZATION, secondDeletes.get(0).header(HttpHeaders.AUTHORIZATION));
        assertTrue(loopback.requests("/svcc/api/v1/mcp").isEmpty(), "never initialized backend has no session");
        assertEquals(List.of("initialize", "notifications/initialized", "tools/list"),
            second.initializeMethods());
    }

    @Test
    void givenToolsCall_whenStreamedAsServerSentEvents_thenRelayEventsWhileTheBackendIsStillStreaming() throws Exception {
        McpAggregationController controller = controller();
        FakeMcpBackend.Endpoint endpoint = backend(controller, "svca", "/svca/api/v1/mcp");
        CountDownLatch release = new CountDownLatch(1);
        endpoint.onCall((exchange, request) -> {
            exchange.getResponseHeaders().set(HttpHeaders.CONTENT_TYPE, MediaType.TEXT_EVENT_STREAM_VALUE);
            exchange.sendResponseHeaders(200, 0);
            OutputStream output = exchange.getResponseBody();
            output.write(("event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":\"sse-1\",\"result\":"
                + "{\"content\":[{\"type\":\"text\",\"text\":\"part1\"}]}}\n\n").getBytes(StandardCharsets.UTF_8));
            output.flush();
            FakeMcpBackend.await(release);
            output.write(("event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":\"sse-1\",\"result\":"
                + "{\"content\":[{\"type\":\"text\",\"text\":\"part2\"}]}}\n\n").getBytes(StandardCharsets.UTF_8));
            output.flush();
        });
        String sessionId = initialize(controller);

        RecordingResponse response = streamedCall(controller, sessionId, call("\"sse-1\"", "svca__search"));

        assertTrue(response.firstChunk.await(5, TimeUnit.SECONDS),
            "the first event must be relayed before the backend closes");
        assertEquals(1, release.getCount(), "the backend must still be streaming");
        assertTrue(response.text().contains("part1"));
        assertFalse(response.text().contains("part2"));

        release.countDown();
        assertTrue(response.completion.await(5, TimeUnit.SECONDS));
        assertNull(response.error);
        assertTrue(response.text().contains("part2"));
        assertEquals(MediaType.TEXT_EVENT_STREAM, response.getHeaders().getContentType());
        assertEquals(HttpStatus.OK, response.getStatusCode());
    }

    private RecordingResponse streamedCall(
        McpAggregationController controller, String sessionId, String body
    ) {
        MockServerWebExchange base = MockServerWebExchange.from(MockServerHttpRequest.post(MCP_URL)
            .contentType(MediaType.APPLICATION_JSON)
            .header(HttpHeaders.AUTHORIZATION, AUTHORIZATION)
            .header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
            .header(McpMessage.SESSION_ID_HEADER, sessionId)
            .body(body));
        RecordingResponse recording = new RecordingResponse(base.getResponse());
        ServerWebExchange exchange = new ServerWebExchangeDecorator(base) {
            @Override
            public ServerHttpResponse getResponse() {
                return recording;
            }
        };
        controller.handlePost(exchange)
            .contextWrite(ReactiveSecurityContextHolder.withAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(USER, null, List.of())))
            .subscribe(null, error -> {
                recording.error = error;
                recording.firstChunk.countDown();
                recording.completion.countDown();
            }, recording.completion::countDown);
        return recording;
    }

    private static final class RecordingResponse extends ServerHttpResponseDecorator {

        private final List<byte[]> chunks = Collections.synchronizedList(new ArrayList<>());
        private final CountDownLatch firstChunk = new CountDownLatch(1);
        private final CountDownLatch completion = new CountDownLatch(1);
        private volatile Throwable error;

        private RecordingResponse(MockServerHttpResponse delegate) {
            super(delegate);
        }

        @Override
        public Mono<Void> writeWith(org.reactivestreams.Publisher<? extends DataBuffer> body) {
            return Flux.from(body)
                .doOnNext(this::record)
                .then();
        }

        private void record(DataBuffer buffer) {
            byte[] bytes = new byte[buffer.readableByteCount()];
            buffer.read(bytes);
            DataBufferUtils.release(buffer);
            chunks.add(bytes);
            firstChunk.countDown();
        }

        private String text() {
            StringBuilder text = new StringBuilder();
            synchronized (chunks) {
                for (byte[] chunk : chunks) {
                    text.append(new String(chunk, StandardCharsets.UTF_8));
                }
            }
            return text.toString();
        }

    }

    @Test
    void givenToolsCall_whenRelayed_thenRecordTheOtelAttributesOfTheAggregatedRequest() throws Exception {
        McpAggregationController controller = controller();
        backend(controller, "svca", "/svca/api/v1/mcp").toolPages(List.of(List.of("search")));
        String sessionId = initialize(controller);

        MockServerWebExchange base = MockServerWebExchange.from(MockServerHttpRequest.post(MCP_URL)
            .contentType(MediaType.APPLICATION_JSON)
            .header(HttpHeaders.AUTHORIZATION, AUTHORIZATION)
            .header(McpMessage.PROTOCOL_VERSION_HEADER, McpAggregationController.PROTOCOL_VERSION)
            .header(McpMessage.SESSION_ID_HEADER, sessionId)
            .body(call("11", "svca__search")));
        RecordingResponse response = new RecordingResponse(base.getResponse());
        ServerWebExchange exchange = new ServerWebExchangeDecorator(base) {
            @Override
            public ServerHttpResponse getResponse() {
                return response;
            }
        };
        controller.handlePost(exchange)
            .contextWrite(ReactiveSecurityContextHolder.withAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(USER, null, List.of())))
            .block(Duration.ofSeconds(5));

        OtelRequestContext context =
            (OtelRequestContext) exchange.getAttributes().get(OtelRequestContext.OTEL_CONTEXT);
        assertNotNull(context);
        JsonNode attributes = objectMapper.readTree(context.toString());
        assertEquals("tools/call", attributes.path("mcp.method.name").asText());
        assertEquals(sessionId, attributes.path("mcp.session.id").asText());
        assertEquals(McpAggregationController.PROTOCOL_VERSION, attributes.path("mcp.protocol.version").asText());
        assertEquals("11", attributes.path("jsonrpc.request.id").asText());
        assertEquals("svca__search", attributes.path("gen_ai.tool.name").asText());
        assertEquals("svca", attributes.path(OtelRequestContext.OTEL_ATTRIBUTE_MCP_TARGET_SERVICE).asText());
    }

}
