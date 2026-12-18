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
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.client.WebClient;
import org.zowe.apiml.constants.EurekaMetadataDefinition;
import org.zowe.apiml.gateway.mcp.McpOpenApiToolGenerator.GeneratedTool;
import org.zowe.apiml.gateway.mcp.McpOpenApiTools.ResolvedTool;
import org.zowe.apiml.mcp.McpServiceMetadata;
import org.zowe.apiml.mcp.McpDelegation;
import org.zowe.apiml.message.yaml.YamlMessageService;
import org.zowe.apiml.product.version.VersionInfo;
import org.zowe.apiml.product.version.VersionInfoDetails;
import org.zowe.apiml.product.version.VersionService;
import org.zowe.apiml.security.common.auth.saf.SafResourceAccessVerifying;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Execution of the tools generated from OpenAPI documents (decision F9 of #5108): validation of
 * the arguments, the request built from the operation and mapped onto the Gateway route, the
 * loopback call with the credential of the client, the mapping of the result and the per-tool
 * SAF authorization. The fake REST service stands in for the Gateway loopback route and the
 * service behind it (its URL is the external URL of the Gateway).
 */
class McpAggregationGeneratedToolsCallTest {

    private static final String USER = "USER1";
    private static final String MCP_URL = McpAggregationController.MCP_URL;
    private static final String AUTHORIZATION = "Bearer token-of-user1";
    private static final String DOCUMENT = "/openapi-mapped.json";
    private static final String REQUIREMENTS = "\"id\":\"42\",\"X-Request-Id\":\"req-7\"";
    private static final String INITIALIZE = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\","
        + "\"params\":{\"protocolVersion\":\"2025-11-25\",\"capabilities\":{},\"clientInfo\":{\"name\":\"test\",\"version\":\"1\"}}}";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final VersionService versionService = mock(VersionService.class);
    private final ReactiveDiscoveryClient discoveryClient = mock(ReactiveDiscoveryClient.class);
    private final SafResourceAccessVerifying safResourceAccessVerifying = mock(SafResourceAccessVerifying.class);
    private final Map<String, List<ServiceInstance>> services = new HashMap<>();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
    private final List<java.nio.file.Path> filesToDelete = new ArrayList<>();

    private FakeRestService rest;
    private McpAggregationProperties aggregationProperties;
    private McpAuditProperties auditProperties;
    private McpDelegationProperties delegationProperties;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() throws Exception {
        auditProperties = McpAuditProperties.defaults();
        delegationProperties = McpDelegationProperties.defaults();
        when(versionService.getVersion())
            .thenReturn(new VersionInfo(null, new VersionInfoDetails("3.5.0", "1", "abc1234")));
        when(discoveryClient.getServices())
            .thenAnswer(invocation -> Flux.fromIterable(new ArrayList<>(services.keySet())));
        when(discoveryClient.getInstances(anyString()))
            .thenAnswer(invocation -> Flux.fromIterable(services.getOrDefault(invocation.getArgument(0), List.of())));
        rest = new FakeRestService();
        rest.respond(DOCUMENT, 200, "application/json", fixture("openapi-mapped.json"));
        aggregationProperties = new McpAggregationProperties(
            true, Duration.ofMinutes(30), 1000, "__", Duration.ofSeconds(5));
        logs = new ListAppender<>();
        logs.start();
        loggedClasses().forEach(type -> ((Logger) LoggerFactory.getLogger(type)).addAppender(logs));
        auditLogger().addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        loggedClasses().forEach(type -> ((Logger) LoggerFactory.getLogger(type)).detachAppender(logs));
        auditLogger().detachAppender(logs);
        rest.close();
        for (java.nio.file.Path file : filesToDelete) {
            try {
                java.nio.file.Files.deleteIfExists(file);
            } catch (IOException e) {
                // the temporary policy files are removed on a best effort basis
            }
        }
    }

    private static Logger auditLogger() {
        return (Logger) LoggerFactory.getLogger(McpAuditLog.LOGGER_NAME);
    }

    private static List<Class<?>> loggedClasses() {
        return List.of(McpAggregationController.class, McpOpenApiToolExecutor.class, McpOpenApiTools.class,
            McpOpenApiToolGenerator.class, McpAuthorizer.class, McpAuthorizationDenials.class,
            McpLimitRejections.class);
    }

    private static String fixture(String name) {
        try (InputStream input = McpAggregationGeneratedToolsCallTest.class
            .getResourceAsStream("/mcp/openapi/" + name)) {
            if (input == null) {
                throw new IllegalStateException("missing fixture " + name);
            }
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private McpAggregationController controller() {
        return controller(false, new McpResponseProperties(1048576));
    }

    private McpAggregationController controller(boolean authorizationEnabled, McpResponseProperties responseProperties) {
        return controller(authorizationEnabled, responseProperties, McpLimitsProperties.defaults());
    }

    private McpAggregationController controller(
        boolean authorizationEnabled,
        McpResponseProperties responseProperties,
        McpLimitsProperties limitsProperties
    ) {
        return controller(authorizationEnabled, responseProperties, limitsProperties, policy(null));
    }

    private McpAggregationController controller(
        boolean authorizationEnabled,
        McpResponseProperties responseProperties,
        McpLimitsProperties limitsProperties,
        McpPolicyEnforcement policy
    ) {
        McpOpenApiTools openApiTools = new McpOpenApiTools(discoveryClient, WebClient.builder().build(),
            new McpOpenApiProperties(Duration.ofMinutes(10)), new McpOpenApiToolGenerator(objectMapper),
            new McpAuthorizer(safResourceAccessVerifying, "ZOWE", "APIML."),
            new McpAuthorizationProperties(authorizationEnabled), aggregationProperties, responseProperties, policy,
            clock);
        McpOpenApiToolExecutor executor = executor(authorizationEnabled, responseProperties, limitsProperties, policy);
        McpAggregationSessionRegistry registry = new McpAggregationSessionRegistry(aggregationProperties, clock);
        McpAggregationBackendClient backendClient = new McpAggregationBackendClient(WebClient.builder().build(),
            new McpProperties("", rest.url()), aggregationProperties, responseProperties, objectMapper);
        return new McpAggregationController(aggregationProperties, registry, new McpMessageProperties(1048576, ""),
            objectMapper, versionService, new McpProperties("", rest.url()),
            new McpAggregationBackends(discoveryClient), backendClient, openApiTools, executor);
    }

    private McpOpenApiToolExecutor executor(boolean authorizationEnabled, McpResponseProperties responseProperties) {
        return executor(authorizationEnabled, responseProperties, McpLimitsProperties.defaults());
    }

    private McpOpenApiToolExecutor executor(
        boolean authorizationEnabled,
        McpResponseProperties responseProperties,
        McpLimitsProperties limitsProperties
    ) {
        return executor(authorizationEnabled, responseProperties, limitsProperties, policy(null));
    }

    private McpOpenApiToolExecutor executor(
        boolean authorizationEnabled,
        McpResponseProperties responseProperties,
        McpLimitsProperties limitsProperties,
        McpPolicyEnforcement policy
    ) {
        return new McpOpenApiToolExecutor(WebClient.builder().build(), new McpProperties("", rest.url()),
            responseProperties, aggregationProperties, new McpAuthorizer(safResourceAccessVerifying, "ZOWE", "APIML."),
            new McpAuthorizationProperties(authorizationEnabled),
            new McpWorkloadLimiter(limitsProperties, new YamlMessageService("/gateway-log-messages.yml")),
            policy,
            objectMapper, new YamlMessageService("/gateway-log-messages.yml"),
            new McpAuditLog(auditProperties), delegationProperties);
    }

    /**
     * @param content YAML of the policy file, {@code null} for the policy switched off
     * @return the enforcement shared by the route filters and the generated tools
     */
    private McpPolicyEnforcement policy(String content) {
        String file = null;
        if (content != null) {
            try {
                java.nio.file.Path path = java.nio.file.Files.createTempFile("mcp-policy", ".yml");
                java.nio.file.Files.writeString(path, content);
                filesToDelete.add(path);
                file = path.toString();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
        McpPolicyEngine engine = new McpPolicyEngine(new McpPolicyProperties(content != null, file), messageService());
        return new McpPolicyEnforcement(engine, messageService(), new McpAuditLog(auditProperties));
    }

    private YamlMessageService messageService() {
        return new YamlMessageService("/gateway-log-messages.yml");
    }

    private static Map<String, String> serviceMetadata(String swaggerUrl, boolean optedIn, String methods) {
        Map<String, String> metadata = new HashMap<>();
        if (optedIn) {
            metadata.put(McpServiceMetadata.MCP_OPENAPI_ENABLED, "true");
        }
        if (methods != null) {
            metadata.put(McpServiceMetadata.MCP_OPENAPI_METHODS, methods);
        }
        metadata.put(EurekaMetadataDefinition.API_INFO + ".0." + EurekaMetadataDefinition.API_INFO_API_ID,
            "apiml.persons");
        metadata.put(EurekaMetadataDefinition.API_INFO + ".0." + EurekaMetadataDefinition.API_INFO_SWAGGER_URL,
            swaggerUrl);
        metadata.put("apiml.routes.api-v1.gatewayUrl", "api/v1");
        metadata.put("apiml.routes.api-v1.serviceUrl", "/api/v1");
        metadata.put("apiml.routes.api-v2.gatewayUrl", "api/v2");
        metadata.put("apiml.routes.api-v2.serviceUrl", "/api/v2");
        return metadata;
    }

    private ServiceInstance instance(String serviceId, Map<String, String> metadata) {
        return new DefaultServiceInstance(serviceId + "-1", serviceId, "localhost", 8080, false, metadata);
    }

    private void publishService() {
        publishService(serviceMetadata(rest.url(DOCUMENT), true, "GET,POST"));
    }

    private void publishService(Map<String, String> metadata) {
        services.computeIfAbsent("persons", key -> new ArrayList<>())
            .add(instance("persons", metadata));
    }

    private WebTestClient client(McpAggregationController controller) {
        return WebTestClient.bindToController(controller)
            .webFilter((exchange, chain) -> chain.filter(exchange)
                .contextWrite(ReactiveSecurityContextHolder.withAuthentication(
                    UsernamePasswordAuthenticationToken.authenticated(USER, null, List.of()))))
            .build();
    }

    private EntityExchangeResult<byte[]> post(McpAggregationController controller, String sessionId, String body) {
        WebTestClient.RequestBodySpec request = client(controller).post().uri(MCP_URL)
            .contentType(MediaType.APPLICATION_JSON)
            .header(HttpHeaders.AUTHORIZATION, AUTHORIZATION);
        if (sessionId != null) {
            request = request.header(McpMessage.SESSION_ID_HEADER, sessionId);
        }
        return request.bodyValue(body).exchange().expectBody().returnResult();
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
        EntityExchangeResult<byte[]> result = post(controller, null, INITIALIZE);
        assertEquals(HttpStatus.OK, result.getStatus());
        String sessionId = result.getResponseHeaders().getFirst(McpMessage.SESSION_ID_HEADER);
        assertNotNull(sessionId);
        return sessionId;
    }

    private static String call(String id, String toolName, String arguments) {
        return "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"method\":\"tools/call\",\"params\":{\"name\":\"" + toolName
            + "\",\"arguments\":" + arguments + "}}";
    }

    private List<FakeRestService.Recorded> restCalls(String rawPath) {
        return rest.requests(rawPath);
    }

    private void assertNoRestCalls() {
        assertEquals(List.of(), rest.requests().stream()
            .filter(request -> !DOCUMENT.equals(request.rawPath()))
            .toList());
    }

    private long warnCount() {
        return logs.list.stream().filter(event -> event.getLevel() == Level.WARN).count();
    }

    private ResolvedTool resolvedTool(String name) {
        List<GeneratedTool> tools = new McpOpenApiToolGenerator(objectMapper)
            .generate("persons", "__", fixture("openapi-mapped.json"), Set.of("GET", "POST"));
        GeneratedTool tool = tools.stream().filter(candidate -> candidate.name().equals(name))
            .findFirst().orElseThrow();
        return new ResolvedTool(instance("persons", serviceMetadata(rest.url(DOCUMENT), true, "GET,POST")), tool);
    }

    private static McpMessage toolsCallMessage(String rawId, String toolName) {
        return new McpMessage(McpMessage.Kind.REQUEST, McpMessageParser.METHOD_TOOLS_CALL, rawId, toolName,
            "session-1", null);
    }

    @Test
    void givenGeneratedGetTool_whenToolsCall_thenSubstituteThePathAddQueryAndCallTheGatewayRoute() {
        publishService();
        rest.respond("/persons/api/v1/persons/42", 200, "application/json", "{\"id\":42,\"name\":\"Jane\"}");
        McpAggregationController controller = controller();
        String sessionId = initialize(controller);

        EntityExchangeResult<byte[]> result = post(controller, sessionId,
            call("5", "persons__getPersonV1", "{" + REQUIREMENTS + ",\"include\":\"address\"}"));

        assertEquals(HttpStatus.OK, result.getStatus());
        JsonNode response = json(result);
        assertEquals(5, response.get(McpJsonRpc.FIELD_ID).asInt());
        JsonNode toolResult = response.path(McpJsonRpc.FIELD_RESULT);
        assertFalse(toolResult.path("isError").asBoolean());
        assertEquals("text", toolResult.path("content").get(0).path("type").asText());
        assertEquals("{\"id\":42,\"name\":\"Jane\"}", toolResult.path("content").get(0).path("text").asText());
        assertEquals("{\"id\":42,\"name\":\"Jane\"}", toolResult.path("structuredContent").toString());

        List<FakeRestService.Recorded> calls = restCalls("/persons/api/v1/persons/42");
        assertEquals(1, calls.size());
        assertEquals("GET", calls.get(0).method());
        assertEquals("include=address", calls.get(0).rawQuery());
        assertEquals("req-7", calls.get(0).header("X-Request-Id"));
        assertEquals("Bearer token-of-user1", calls.get(0).header(HttpHeaders.AUTHORIZATION));
        assertEquals(List.of(DOCUMENT), rest.requests().stream()
            .map(FakeRestService.Recorded::rawPath)
            .filter(path -> !path.startsWith("/persons/")).toList());
    }

    @Test
    void givenGeneratedTool_whenPinningWouldDenyAnUnpinnedTool_thenGeneratedToolsAreNotPinned() throws Exception {
        // decision G2 of #5108: generated (OpenAPI) tools are not pinned (known gap: they follow
        // the service's OpenAPI document), so the pinning never hides or denies them
        publishService();
        rest.respond("/persons/api/v1/persons/42", 200, "application/json", "{\"id\":42,\"name\":\"Jane\"}");
        McpToolPinning pinning = new McpToolPinning(
            new McpPinningProperties("enforce", null, false), new McpToolRegistry(objectMapper),
            objectMapper, new YamlMessageService("/gateway-log-messages.yml"));
        assertEquals(McpToolPinning.PinStatus.NEVER_LISTED,
            pinning.statusOfCall("persons", "persons__getPersonV1"),
            "the pinning component would deny an unpinned tool it was asked about");
        McpAggregationController controller = controller();
        String sessionId = initialize(controller);

        EntityExchangeResult<byte[]> result = post(controller, sessionId,
            call("5", "persons__getPersonV1", "{" + REQUIREMENTS + "}"));

        assertEquals(HttpStatus.OK, result.getStatus());
        JsonNode response = json(result);
        assertNull(response.get(McpJsonRpc.FIELD_ERROR), response.toString());
        assertFalse(response.path(McpJsonRpc.FIELD_RESULT).path("isError").asBoolean(), response.toString());
        assertEquals("{\"id\":42,\"name\":\"Jane\"}",
            response.at("/result/structuredContent").toString());
    }

    @Test
    void givenActorClaimSwitchOn_whenGeneratedToolIsCalled_thenTheLoopbackCallCarriesTheMcpMarker() {
        delegationProperties = new McpDelegationProperties(true);
        publishService();
        rest.respond("/persons/api/v1/persons/42", 200, "application/json", "{\"id\":42,\"name\":\"Jane\"}");
        McpAggregationController controller = controller();
        String sessionId = initialize(controller);

        post(controller, sessionId, call("7", "persons__getPersonV1", "{" + REQUIREMENTS + "}"));

        List<FakeRestService.Recorded> calls = restCalls("/persons/api/v1/persons/42");
        assertEquals(1, calls.size());
        assertEquals(McpDelegation.ROUTE_HEADER_VALUE, calls.get(0).header(McpDelegation.ROUTE_HEADER),
            "the Generator marks its loopback call as an MCP call so the route mints a delegation token");
    }

    @Test
    void givenActorClaimSwitchOff_whenGeneratedToolIsCalled_thenTheLoopbackCallIsUnchanged() {
        publishService();
        rest.respond("/persons/api/v1/persons/42", 200, "application/json", "{\"id\":42,\"name\":\"Jane\"}");
        McpAggregationController controller = controller();
        String sessionId = initialize(controller);

        post(controller, sessionId, call("8", "persons__getPersonV1", "{" + REQUIREMENTS + "}"));

        List<FakeRestService.Recorded> calls = restCalls("/persons/api/v1/persons/42");
        assertEquals(1, calls.size());
        assertNull(calls.get(0).header(McpDelegation.ROUTE_HEADER));
    }

    @Test
    void givenGeneratedPostTool_whenToolsCallWithBody_thenSendTheJsonBodyToTheRoute() {
        publishService();
        rest.respond("/persons/api/v1/persons", 201, "application/json", "{\"id\":1,\"name\":\"Jane\"}");
        McpAggregationController controller = controller();
        String sessionId = initialize(controller);

        EntityExchangeResult<byte[]> result = post(controller, sessionId,
            call("6", "persons__createPerson", "{\"body\":{\"name\":\"Jane\",\"address\":\"Prague\"}}"));

        JsonNode toolResult = json(result).path(McpJsonRpc.FIELD_RESULT);
        assertFalse(toolResult.path("isError").asBoolean());
        assertEquals("{\"id\":1,\"name\":\"Jane\"}", toolResult.path("structuredContent").toString());

        List<FakeRestService.Recorded> calls = restCalls("/persons/api/v1/persons");
        assertEquals(1, calls.size());
        assertEquals("POST", calls.get(0).method());
        assertEquals("{\"name\":\"Jane\",\"address\":\"Prague\"}", calls.get(0).body());
        assertTrue(calls.get(0).header(HttpHeaders.CONTENT_TYPE).startsWith(MediaType.APPLICATION_JSON_VALUE));
        assertEquals("Bearer token-of-user1", calls.get(0).header(HttpHeaders.AUTHORIZATION));
    }

    @Test
    void givenPathValueWithSlashAndSpace_whenToolsCall_thenTheValueIsUrlEncodedInThePath() {
        publishService();
        rest.respond("/persons/api/v1/persons/a%2Fb%20c", 200, "application/json", "{\"id\":\"a/b c\"}");
        McpAggregationController controller = controller();
        String sessionId = initialize(controller);

        EntityExchangeResult<byte[]> result = post(controller, sessionId,
            call("7", "persons__getPersonV1", "{\"id\":\"a/b c\",\"X-Request-Id\":\"req-7\"}"));

        assertFalse(json(result).path(McpJsonRpc.FIELD_RESULT).path("isError").asBoolean());
        assertEquals(1, restCalls("/persons/api/v1/persons/a%2Fb%20c").size());
        assertTrue(rest.requests().stream().noneMatch(request -> request.rawPath().contains("a/b")));
    }

    @Test
    void givenMissingRequiredArgument_whenToolsCall_thenReturnInvalidParamsWithoutCallingTheService() {
        publishService();
        McpAggregationController controller = controller();
        String sessionId = initialize(controller);

        for (String arguments : List.of("{\"X-Request-Id\":\"req-7\"}", "{\"id\":\"42\"}",
            "{\"id\":null,\"X-Request-Id\":\"req-7\"}")) {
            EntityExchangeResult<byte[]> result = post(controller, sessionId,
                call("\"m-1\"", "persons__getPersonV1", arguments));

            JsonNode response = json(result);
            assertNull(response.get(McpJsonRpc.FIELD_RESULT));
            assertEquals(McpJsonRpc.INVALID_PARAMS_CODE, response.get(McpJsonRpc.FIELD_ERROR).path("code").asInt());
            assertEquals("m-1", response.get(McpJsonRpc.FIELD_ID).asText());
        }
        assertNoRestCalls();
    }

    @Test
    void givenArgumentsIsNotAnObject_whenToolsCall_thenReturnInvalidParamsWithoutCallingTheService() {
        publishService();
        McpAggregationController controller = controller();
        String sessionId = initialize(controller);

        EntityExchangeResult<byte[]> result = post(controller, sessionId,
            call("8", "persons__getPersonV1", "[\"42\"]"));

        assertEquals(McpJsonRpc.INVALID_PARAMS_CODE,
            json(result).get(McpJsonRpc.FIELD_ERROR).path("code").asInt());
        assertNoRestCalls();
    }

    @Test
    void givenPathParameterOfAnotherType_whenToolsCall_thenReturnInvalidParamsWithoutCallingTheService() {
        publishService();
        rest.respond("/persons/api/v1/quotas/5", 200, "application/json", "{\"quota\":5}");
        McpAggregationController controller = controller();
        String sessionId = initialize(controller);

        for (String arguments : List.of("{\"day\":\"monday\"}", "{\"day\":{\"value\":5}}", "{\"day\":[]}")) {
            EntityExchangeResult<byte[]> result = post(controller, sessionId,
                call("9", "persons__getQuota", arguments));

            assertEquals(McpJsonRpc.INVALID_PARAMS_CODE,
                json(result).get(McpJsonRpc.FIELD_ERROR).path("code").asInt());
        }
        assertNoRestCalls();

        EntityExchangeResult<byte[]> valid = post(controller, sessionId, call("9", "persons__getQuota", "{\"day\":5}"));
        assertEquals("{\"quota\":5}", json(valid).path(McpJsonRpc.FIELD_RESULT).path("structuredContent").toString());
        assertEquals(1, restCalls("/persons/api/v1/quotas/5").size());
    }

    @Test
    void givenServiceAnswersErrorStatus_whenToolsCall_thenResultIsErrorAndCarriesTheBody() {
        publishService();
        rest.respond("/persons/api/v1/persons/404", 404, "application/json", "{\"error\":\"not found\"}");
        rest.respond("/persons/api/v1/persons/500", 500, "text/plain", "boom");
        McpAggregationController controller = controller();
        String sessionId = initialize(controller);

        EntityExchangeResult<byte[]> notFound = post(controller, sessionId,
            call("10", "persons__getPersonV1", "{\"id\":\"404\",\"X-Request-Id\":\"req-7\"}"));
        assertEquals(HttpStatus.OK, notFound.getStatus());
        JsonNode notFoundResult = json(notFound).path(McpJsonRpc.FIELD_RESULT);
        assertTrue(notFoundResult.path("isError").asBoolean());
        assertEquals("{\"error\":\"not found\"}", notFoundResult.path("content").get(0).path("text").asText());
        assertEquals("{\"error\":\"not found\"}", notFoundResult.path("structuredContent").toString());

        EntityExchangeResult<byte[]> failed = post(controller, sessionId,
            call("11", "persons__getPersonV1", "{\"id\":\"500\",\"X-Request-Id\":\"req-7\"}"));
        assertEquals(HttpStatus.OK, failed.getStatus());
        JsonNode failedResult = json(failed).path(McpJsonRpc.FIELD_RESULT);
        assertTrue(failedResult.path("isError").asBoolean());
        assertEquals("boom", failedResult.path("content").get(0).path("text").asText());
        assertFalse(failedResult.has("structuredContent"));
    }

    @Test
    void givenJsonArrayOrTextBody_whenToolsCall_thenOnlyAJsonObjectBecomesStructuredContent() {
        publishService();
        rest.respond("/persons/api/v1/persons", 200, "application/json", "[{\"id\":1},{\"id\":2}]");
        rest.respond("/persons/api/v1/health", 200, "text/plain", "OK");
        McpAggregationController controller = controller();
        String sessionId = initialize(controller);

        JsonNode array = json(post(controller, sessionId, call("12", "persons__getPersonsV1", "{}")))
            .path(McpJsonRpc.FIELD_RESULT);
        assertFalse(array.path("isError").asBoolean());
        assertEquals("[{\"id\":1},{\"id\":2}]", array.path("content").get(0).path("text").asText());
        assertFalse(array.has("structuredContent"));

        JsonNode text = json(post(controller, sessionId, call("13", "persons__health", "{}")))
            .path(McpJsonRpc.FIELD_RESULT);
        assertFalse(text.path("isError").asBoolean());
        assertEquals("OK", text.path("content").get(0).path("text").asText());
        assertFalse(text.has("structuredContent"));
    }

    @Test
    void givenServiceWithTwoRoutes_whenToolsCall_thenTheGatewayPathComesFromTheMatchingRoute() {
        publishService();
        rest.respond("/persons/api/v1/persons/7", 200, "application/json", "{\"version\":1}");
        rest.respond("/persons/api/v2/persons/7", 200, "application/json", "{\"version\":2}");
        McpAggregationController controller = controller();
        String sessionId = initialize(controller);

        post(controller, sessionId, call("14", "persons__getPersonV1", "{\"id\":\"7\",\"X-Request-Id\":\"req-7\"}"));
        post(controller, sessionId, call("15", "persons__getPersonV2", "{\"id\":\"7\"}"));

        assertEquals(1, restCalls("/persons/api/v1/persons/7").size());
        assertEquals(1, restCalls("/persons/api/v2/persons/7").size());
    }

    @Test
    void givenBodyOverTheResponseLimit_whenToolsCall_thenTextIsTruncatedAndTheResultIsError() throws Exception {
        publishService();
        String body = "{\"name\":\"a very long person name that exceeds the limit\"}";
        rest.respond("/persons/api/v1/persons/42", 200, "application/json", body);
        McpOpenApiToolExecutor executor = executor(false, new McpResponseProperties(32));
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.post(MCP_URL)
            .contentType(MediaType.APPLICATION_JSON)
            .header(HttpHeaders.AUTHORIZATION, AUTHORIZATION)
            .body(call("16", "persons__getPersonV1", "{" + REQUIREMENTS + "}")));

        executor.call(exchange, toolsCallMessage("16", "persons__getPersonV1"), resolvedTool("getPersonV1"),
            objectMapper.readTree("{" + REQUIREMENTS + "}"), USER).block(Duration.ofSeconds(5));

        JsonNode result = objectMapper.readTree(exchange.getResponse().getBodyAsString().block())
            .path(McpJsonRpc.FIELD_RESULT);
        String text = result.path("content").get(0).path("text").asText();
        assertTrue(result.path("isError").asBoolean());
        assertEquals(32, text.length());
        assertTrue(body.startsWith(text));
        assertFalse(result.has("structuredContent"));
    }

    @Test
    void givenAuthorizationDenied_whenToolsCall_thenServiceIsNeverCalledAndTheDenialIsAudited() {
        publishService();
        when(safResourceAccessVerifying.hasSafResourceAccess(any(), anyString(), anyString(), anyString()))
            .thenReturn(false);
        McpAggregationController controller = controller(true, new McpResponseProperties(1048576));
        String sessionId = initialize(controller);

        EntityExchangeResult<byte[]> result = post(controller, sessionId,
            call("17", "persons__getPersonV1", "{" + REQUIREMENTS + "}"));

        assertEquals(HttpStatus.FORBIDDEN, result.getStatus());
        JsonNode response = json(result);
        assertNull(response.get(McpJsonRpc.FIELD_RESULT));
        assertEquals(McpJsonRpc.ACCESS_DENIED_CODE, response.get(McpJsonRpc.FIELD_ERROR).path("code").asInt());
        assertEquals("Access to tool 'getPersonV1' is denied",
            response.get(McpJsonRpc.FIELD_ERROR).path("message").asText());
        assertEquals(17, response.get(McpJsonRpc.FIELD_ID).asInt());
        verify(safResourceAccessVerifying).hasSafResourceAccess(any(), eq("ZOWE"),
            eq("APIML.MCP.PERSONS.GETPERSONV1"), eq("READ"));
        assertNoRestCalls();
        assertTrue(auditLines().stream().anyMatch(line -> line.contains("ZWEAG731")
            && line.contains("tool 'getPersonV1'") && line.contains("service 'persons'")
            && line.contains("user 'USER1'")), "audit lines: " + auditLines());
    }

    @Test
    void givenAuthorizationFails_whenToolsCall_thenTheCallIsDeniedAndTheServiceIsNeverCalled() {
        publishService();
        when(safResourceAccessVerifying.hasSafResourceAccess(any(), anyString(), anyString(), anyString()))
            .thenThrow(new IllegalStateException("SAF provider unavailable"));
        McpAggregationController controller = controller(true, new McpResponseProperties(1048576));
        String sessionId = initialize(controller);

        EntityExchangeResult<byte[]> result = post(controller, sessionId,
            call("18", "persons__getPersonV1", "{" + REQUIREMENTS + "}"));

        assertEquals(HttpStatus.FORBIDDEN, result.getStatus());
        assertEquals(McpJsonRpc.ACCESS_DENIED_CODE,
            json(result).get(McpJsonRpc.FIELD_ERROR).path("code").asInt());
        assertNoRestCalls();
    }

    @Test
    void givenAuthorizationAllowed_whenToolsCall_thenTheServiceIsCalled() {
        publishService();
        rest.respond("/persons/api/v1/persons/42", 200, "application/json", "{\"id\":42}");
        when(safResourceAccessVerifying.hasSafResourceAccess(any(), anyString(), anyString(), anyString()))
            .thenReturn(true);
        McpAggregationController controller = controller(true, new McpResponseProperties(1048576));
        String sessionId = initialize(controller);

        EntityExchangeResult<byte[]> result = post(controller, sessionId,
            call("19", "persons__getPersonV1", "{" + REQUIREMENTS + "}"));

        assertEquals(HttpStatus.OK, result.getStatus());
        assertFalse(json(result).path(McpJsonRpc.FIELD_RESULT).path("isError").asBoolean());
        assertEquals(1, restCalls("/persons/api/v1/persons/42").size());
        verify(safResourceAccessVerifying).hasSafResourceAccess(any(), eq("ZOWE"),
            eq("APIML.MCP.PERSONS.GETPERSONV1"), eq("READ"));
    }

    @Test
    void givenServiceWithoutMatchingRoute_whenToolsCall_thenReturnInternalErrorAndCallNothing() {
        Map<String, String> metadata = serviceMetadata(rest.url(DOCUMENT), true, "GET,POST");
        metadata.remove("apiml.routes.api-v2.gatewayUrl");
        metadata.remove("apiml.routes.api-v2.serviceUrl");
        publishService(metadata);
        McpAggregationController controller = controller();
        String sessionId = initialize(controller);

        EntityExchangeResult<byte[]> result = post(controller, sessionId,
            call("20", "persons__getPersonV2", "{\"id\":\"7\"}"));

        assertNull(json(result).get(McpJsonRpc.FIELD_RESULT));
        assertEquals(McpJsonRpc.INTERNAL_ERROR_CODE,
            json(result).get(McpJsonRpc.FIELD_ERROR).path("code").asInt());
        assertEquals(20, json(result).get(McpJsonRpc.FIELD_ID).asInt());
        assertNoRestCalls();
        assertEquals(1, warnCount());
    }

    @Test
    void givenUnknownGeneratedTool_whenToolsCall_thenReturnInvalidParams() {
        publishService();
        McpAggregationController controller = controller();
        String sessionId = initialize(controller);

        for (String name : List.of("persons__noSuchTool", "unknown__getPersonV1")) {
            EntityExchangeResult<byte[]> result = post(controller, sessionId, call("21", name, "{}"));

            assertEquals(McpJsonRpc.INVALID_PARAMS_CODE,
                json(result).get(McpJsonRpc.FIELD_ERROR).path("code").asInt());
        }
        assertNoRestCalls();
    }

    @Test
    void givenRestServiceNotOptedIn_whenToolsCall_thenReturnInvalidParamsAndNeverFetchTheDocument() {
        publishService(serviceMetadata(rest.url(DOCUMENT), false, null));
        McpAggregationController controller = controller();
        String sessionId = initialize(controller);

        EntityExchangeResult<byte[]> result = post(controller, sessionId,
            call("22", "persons__getPersonV1", "{" + REQUIREMENTS + "}"));

        assertEquals(McpJsonRpc.INVALID_PARAMS_CODE,
            json(result).get(McpJsonRpc.FIELD_ERROR).path("code").asInt());
        assertEquals(List.of(), rest.requests());
    }

    @Test
    void givenDocumentFetchFailure_whenToolsCall_thenReturnInternalErrorAndNeverCallTheService() {
        rest.respond(DOCUMENT, 500, "application/json", "{}");
        publishService();
        McpAggregationController controller = controller();
        String sessionId = initialize(controller);

        EntityExchangeResult<byte[]> result = post(controller, sessionId,
            call("25", "persons__getPersonV1", "{" + REQUIREMENTS + "}"));

        assertEquals(HttpStatus.OK, result.getStatus());
        JsonNode response = json(result);
        assertNull(response.get(McpJsonRpc.FIELD_RESULT));
        assertEquals(McpJsonRpc.INTERNAL_ERROR_CODE, response.get(McpJsonRpc.FIELD_ERROR).path("code").asInt());
        assertEquals(25, response.get(McpJsonRpc.FIELD_ID).asInt());
        assertNoRestCalls();
        assertEquals(1, warnCount());
    }

    @Test
    void givenCallWithArguments_whenToolsCall_thenTheArgumentsNeverAppearInTheLogs() {
        publishService();
        rest.respond("/persons/api/v1/persons/marker-argument-secret", 200, "application/json", "{\"ok\":true}");
        McpAggregationController controller = controller();
        String sessionId = initialize(controller);

        post(controller, sessionId, call("23", "persons__getPersonV1",
            "{\"id\":\"marker-argument-secret\",\"X-Request-Id\":\"marker-header-secret\","
                + "\"include\":\"marker-query-secret\"}"));
        post(controller, sessionId, call("24", "persons__createPerson",
            "{\"body\":{\"name\":\"marker-body-secret\"}}"));

        assertTrue(logs.list.stream().noneMatch(event -> event.getFormattedMessage().contains("marker-")),
            "an argument appeared in a log line");
    }

    @Test
    void givenLimitsEnabled_whenGeneratedToolIsCalledOverTheRateLimit_thenRejectedWith429AndNoRestCall() {
        publishService();
        rest.respond("/persons/api/v1/persons/42", 200, "application/json", "{\"id\":42}");
        McpAggregationController controller = controller(false, new McpResponseProperties(1048576),
            new McpLimitsProperties(true, 1, 10));
        String sessionId = initialize(controller);

        EntityExchangeResult<byte[]> first = post(controller, sessionId,
            call("30", "persons__getPersonV1", "{" + REQUIREMENTS + "}"));
        assertEquals(HttpStatus.OK, first.getStatus());

        EntityExchangeResult<byte[]> second = post(controller, sessionId,
            call("31", "persons__getPersonV1", "{" + REQUIREMENTS + "}"));

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, second.getStatus());
        assertEquals("60", second.getResponseHeaders().getFirst(HttpHeaders.RETRY_AFTER));
        JsonNode response = json(second);
        assertEquals(McpJsonRpc.LIMIT_EXCEEDED_CODE, response.get(McpJsonRpc.FIELD_ERROR).path("code").asInt());
        assertTrue(response.get(McpJsonRpc.FIELD_ERROR).path("message").asText().contains("rate"),
            response.toString());
        assertEquals(31, response.get(McpJsonRpc.FIELD_ID).asInt());
        assertEquals(1, restCalls("/persons/api/v1/persons/42").size(),
            "The limited call must never reach the service");
        assertEquals(1, auditLines().stream().filter(line -> line.contains("ZWEAG735")).count(), auditLines().toString());
    }

    @Test
    void givenLimitsEnabledAndMetadataBelowGateway_whenGeneratedToolIsCalled_thenTheServiceLimitApplies() {
        Map<String, String> metadata = serviceMetadata(rest.url(DOCUMENT), true, "GET,POST");
        metadata.put("apiml.mcp.limits.tools.getPersonV1.callsPerMinute", "1");
        publishService(metadata);
        rest.respond("/persons/api/v1/persons/42", 200, "application/json", "{\"id\":42}");
        McpAggregationController controller = controller(false, new McpResponseProperties(1048576),
            new McpLimitsProperties(true, 60, 10));
        String sessionId = initialize(controller);

        EntityExchangeResult<byte[]> first = post(controller, sessionId,
            call("32", "persons__getPersonV1", "{" + REQUIREMENTS + "}"));
        assertEquals(HttpStatus.OK, first.getStatus());

        EntityExchangeResult<byte[]> second = post(controller, sessionId,
            call("33", "persons__getPersonV1", "{" + REQUIREMENTS + "}"));

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, second.getStatus());
        assertEquals(McpJsonRpc.LIMIT_EXCEEDED_CODE,
            json(second).get(McpJsonRpc.FIELD_ERROR).path("code").asInt());
        assertEquals(1, restCalls("/persons/api/v1/persons/42").size());
    }

    @Test
    void givenLimitsDisabled_whenGeneratedToolIsCalledRepeatedly_thenNothingIsLimited() {
        publishService();
        rest.respond("/persons/api/v1/persons/42", 200, "application/json", "{\"id\":42}");
        McpAggregationController controller = controller(false, new McpResponseProperties(1048576),
            new McpLimitsProperties(false, 1, 1));
        String sessionId = initialize(controller);

        for (int attempt = 0; attempt < 3; attempt++) {
            EntityExchangeResult<byte[]> result = post(controller, sessionId,
                call("34", "persons__getPersonV1", "{" + REQUIREMENTS + "}"));

            assertEquals(HttpStatus.OK, result.getStatus());
            assertNull(result.getResponseHeaders().getFirst(HttpHeaders.RETRY_AFTER));
            assertEquals("{\"id\":42}",
                json(result).path(McpJsonRpc.FIELD_RESULT).path("content").get(0).path("text").asText());
        }
        assertEquals(3, restCalls("/persons/api/v1/persons/42").size());
        assertTrue(auditLines().stream().noneMatch(line -> line.contains("ZWEAG735")), auditLines().toString());
    }

    private List<String> auditLines() {
        return logs.list.stream()
            .filter(event -> event.getLevel() == Level.INFO)
            .map(ILoggingEvent::getFormattedMessage)
            .toList();
    }

    private static McpAuditProperties auditEnabled() {
        return new McpAuditProperties(true, McpAuditProperties.DEFAULT_REDACT_KEYS,
            McpAuditProperties.DEFAULT_MAX_VALUE_LENGTH, McpAuditProperties.DEFAULT_MAX_LENGTH);
    }

    private List<String> toolCallAuditLines() {
        return logs.list.stream()
            .filter(event -> McpAuditLog.LOGGER_NAME.equals(event.getLoggerName()))
            .map(ILoggingEvent::getFormattedMessage)
            .toList();
    }

    @Test
    void givenAuditEnabled_whenGeneratedToolIsAllowed_thenOneAuditLineCarriesTheRedactedArgumentsAndNoResult() {
        publishService();
        rest.respond("/persons/api/v1/persons/42", 200, "application/json",
            "{\"id\":42,\"name\":\"marker-result-value\"}");
        auditProperties = auditEnabled();
        McpAggregationController controller = controller();
        String sessionId = initialize(controller);

        EntityExchangeResult<byte[]> result = post(controller, sessionId, call("40", "persons__getPersonV1",
            "{\"id\":\"42\",\"X-Request-Id\":\"req-7\",\"note\":\"marker-note-value\","
                + "\"headers\":{\"api_key\":\"marker-key-value\"}}"));

        assertEquals(HttpStatus.OK, result.getStatus());
        assertEquals("{\"id\":42,\"name\":\"marker-result-value\"}",
            json(result).at("/result/structuredContent").toString());
        List<String> lines = toolCallAuditLines();
        assertEquals(1, lines.size(), lines.toString());
        String line = lines.get(0);
        assertTrue(line.contains("ZWEAG740"), line);
        assertTrue(line.contains("tool 'getPersonV1'"), line);
        assertTrue(line.contains("service 'persons'"), line);
        assertTrue(line.contains("user '" + USER + "'"), line);
        assertTrue(line.contains("decision 'allowed'"), line);
        assertTrue(line.contains("reason '-'"), line);
        assertTrue(line.contains("\"note\":\"marker-note-value\""), line);
        assertTrue(line.contains("\"api_key\":\"***\""), line);
        assertFalse(line.contains("marker-key-value"), line);
        assertFalse(line.contains("marker-result-value"), "the result of the tool must never be audited");
    }

    @Test
    void givenAuditEnabled_whenGeneratedToolIsDeniedBySaf_thenOneAuditLineNamesTheSafReason() {
        publishService();
        when(safResourceAccessVerifying.hasSafResourceAccess(any(), anyString(), anyString(), anyString()))
            .thenReturn(false);
        auditProperties = auditEnabled();
        McpAggregationController controller = controller(true, new McpResponseProperties(1048576));
        String sessionId = initialize(controller);

        EntityExchangeResult<byte[]> result = post(controller, sessionId, call("41", "persons__getPersonV1",
            "{\"id\":\"42\",\"X-Request-Id\":\"req-7\",\"password\":\"marker-password-value\"}"));

        assertEquals(HttpStatus.FORBIDDEN, result.getStatus());
        List<String> lines = toolCallAuditLines();
        assertEquals(1, lines.size(), lines.toString());
        String line = lines.get(0);
        assertTrue(line.contains("decision 'denied'"), line);
        assertTrue(line.contains("reason 'saf'"), line);
        assertTrue(line.contains("user '" + USER + "'"), line);
        assertTrue(line.contains("\"password\":\"***\""), line);
        assertFalse(line.contains("marker-password-value"), line);
        assertNoRestCalls();
    }

    @Test
    void givenAuditEnabled_whenGeneratedToolIsRejectedByTheRateLimit_thenOneAuditLineNamesTheLimitReason() {
        publishService();
        rest.respond("/persons/api/v1/persons/42", 200, "application/json", "{\"id\":42}");
        auditProperties = auditEnabled();
        McpAggregationController controller = controller(false, new McpResponseProperties(1048576),
            new McpLimitsProperties(true, 1, 10));
        String sessionId = initialize(controller);

        post(controller, sessionId, call("42", "persons__getPersonV1", "{\"id\":\"42\",\"X-Request-Id\":\"req-7\"}"));
        EntityExchangeResult<byte[]> rejected = post(controller, sessionId,
            call("43", "persons__getPersonV1", "{\"id\":\"42\",\"X-Request-Id\":\"req-7\",\"token\":\"marker-token\"}"));

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, rejected.getStatus());
        List<String> lines = toolCallAuditLines();
        assertEquals(2, lines.size(), lines.toString());
        assertEquals(1, lines.stream().filter(line -> line.contains("decision 'allowed'")).count(), lines.toString());
        String denied = lines.stream().filter(line -> line.contains("decision 'denied'"))
            .findFirst().orElseThrow();
        assertTrue(denied.contains("reason 'limit:rate'"), denied);
        assertTrue(denied.contains("\"token\":\"***\""), denied);
        assertFalse(denied.contains("marker-token"), denied);
    }

    @Test
    void givenAuditDisabled_whenGeneratedToolIsAllowedOrDenied_thenNoAuditLineIsWritten() {
        publishService();
        rest.respond("/persons/api/v1/persons/42", 200, "application/json", "{\"id\":42}");
        McpAggregationController allowed = controller();
        String allowedSession = initialize(allowed);

        EntityExchangeResult<byte[]> result = post(allowed, allowedSession, call("44", "persons__getPersonV1",
            "{\"id\":\"42\",\"X-Request-Id\":\"req-7\",\"password\":\"marker-password-value\"}"));

        assertEquals(HttpStatus.OK, result.getStatus());
        assertTrue(toolCallAuditLines().isEmpty(), toolCallAuditLines().toString());
        assertTrue(logs.list.stream().noneMatch(event -> event.getFormattedMessage().contains("marker-")),
            "an argument or a result appeared in a log line");

        when(safResourceAccessVerifying.hasSafResourceAccess(any(), anyString(), anyString(), anyString()))
            .thenReturn(false);
        McpAggregationController denied = controller(true, new McpResponseProperties(1048576));
        String deniedSession = initialize(denied);
        EntityExchangeResult<byte[]> forbidden = post(denied, deniedSession,
            call("45", "persons__getPersonV1", "{\"id\":\"42\",\"X-Request-Id\":\"req-7\"}"));

        assertEquals(HttpStatus.FORBIDDEN, forbidden.getStatus());
        assertTrue(toolCallAuditLines().isEmpty(), toolCallAuditLines().toString());
        assertEquals(1, auditLines().stream().filter(line -> line.contains("ZWEAG731")).count(), auditLines().toString());
    }

    private static final String POLICY_DENY_GET_PERSON = """
        version: 1
        defaultEffect: allow
        rules:
          - id: deny-get-person
            effect: deny
            match:
              service: persons
              tool: getPersonV1
        """;

    private static final String POLICY_DENY_PERSON_42 = """
        version: 1
        defaultEffect: allow
        rules:
          - id: deny-person-42
            effect: deny
            match:
              service: persons
              tool: getPersonV1
              method: tools/call
            when:
              - pointer: /id
                equals: "42"
        """;

    @Test
    void givenPolicyOff_whenGeneratedToolIsCalled_thenTheCallIsUnchangedAndNoPolicyLineIsWritten() {
        publishService();
        rest.respond("/persons/api/v1/persons/42", 200, "application/json", "{\"id\":42}");
        McpAggregationController controller = controller();
        String sessionId = initialize(controller);

        EntityExchangeResult<byte[]> result = post(controller, sessionId,
            call("50", "persons__getPersonV1", "{\"id\":\"42\",\"X-Request-Id\":\"req-7\"}"));

        assertEquals(HttpStatus.OK, result.getStatus());
        assertEquals("{\"id\":42}", json(result).at("/result/structuredContent").toString());
        assertEquals(1, restCalls("/persons/api/v1/persons/42").size());
        assertTrue(auditLines().stream().noneMatch(line -> line.contains("ZWEAG742")), auditLines().toString());
    }

    @Test
    void givenPolicyDeniesGeneratedTool_whenToolCall_then403AuditedAndTheServiceIsNeverCalled() {
        publishService();
        rest.respond("/persons/api/v1/persons/42", 200, "application/json", "{\"id\":42}");
        auditProperties = auditEnabled();
        McpAggregationController controller = controller(false, new McpResponseProperties(1048576),
            McpLimitsProperties.defaults(), policy(POLICY_DENY_GET_PERSON));
        String sessionId = initialize(controller);

        EntityExchangeResult<byte[]> result = post(controller, sessionId, call("51", "persons__getPersonV1",
            "{\"id\":\"42\",\"X-Request-Id\":\"req-7\",\"password\":\"marker-password\"}"));

        assertEquals(HttpStatus.FORBIDDEN, result.getStatus());
        JsonNode response = json(result);
        assertEquals(McpJsonRpc.ACCESS_DENIED_CODE, response.at("/error/code").asInt(), response.toString());
        assertEquals("denied by policy rule deny-get-person", response.at("/error/message").asText());
        assertEquals(51, response.get(McpJsonRpc.FIELD_ID).asInt());
        assertNoRestCalls();
        List<String> info = auditLines();
        assertTrue(info.stream().anyMatch(line -> line.contains("ZWEAG742")
            && line.contains("MCP tool 'getPersonV1' of service 'persons'")
            && line.contains("denied by policy rule deny-get-person")), info.toString());
        List<String> toolCalls = toolCallAuditLines();
        assertEquals(1, toolCalls.size(), toolCalls.toString());
        assertTrue(toolCalls.get(0).contains("decision 'denied'"), toolCalls.get(0));
        assertTrue(toolCalls.get(0).contains("reason 'policy:deny-get-person'"), toolCalls.get(0));
        assertTrue(toolCalls.get(0).contains("\"password\":\"***\""), toolCalls.get(0));
        assertFalse(toolCalls.get(0).contains("marker-password"), toolCalls.get(0));
    }

    @Test
    void givenSafDeniesAndPolicyWouldDenyToo_whenGeneratedToolIsCalled_thenTheSafDenialWinsAndThePolicyIsNotEvaluated() {
        publishService();
        when(safResourceAccessVerifying.hasSafResourceAccess(any(), anyString(), anyString(), anyString()))
            .thenReturn(false);
        auditProperties = auditEnabled();
        McpAggregationController controller = controller(true, new McpResponseProperties(1048576),
            McpLimitsProperties.defaults(), policy(POLICY_DENY_GET_PERSON));
        String sessionId = initialize(controller);

        EntityExchangeResult<byte[]> result = post(controller, sessionId,
            call("52", "persons__getPersonV1", "{\"id\":\"42\",\"X-Request-Id\":\"req-7\"}"));

        assertEquals(HttpStatus.FORBIDDEN, result.getStatus());
        JsonNode response = json(result);
        assertEquals(McpJsonRpc.ACCESS_DENIED_CODE, response.at("/error/code").asInt(), response.toString());
        assertEquals("Access to tool 'getPersonV1' is denied", response.at("/error/message").asText());
        assertTrue(auditLines().stream().noneMatch(line -> line.contains("ZWEAG742")),
            "the policy must not be evaluated after SAF denied the call: " + auditLines());
        List<String> toolCalls = toolCallAuditLines();
        assertEquals(1, toolCalls.size(), toolCalls.toString());
        assertTrue(toolCalls.get(0).contains("reason 'saf'"), toolCalls.get(0));
    }

    @Test
    void givenPolicyDeniesConditionally_whenArgumentsMatch_thenTheCallIsDeniedAndNoLimitTokenIsConsumed() {
        publishService();
        rest.respond("/persons/api/v1/persons/43", 200, "application/json", "{\"id\":43}");
        McpAggregationController controller = controller(false, new McpResponseProperties(1048576),
            new McpLimitsProperties(true, 1, 10), policy(POLICY_DENY_PERSON_42));
        String sessionId = initialize(controller);

        EntityExchangeResult<byte[]> denied = post(controller, sessionId,
            call("53", "persons__getPersonV1", "{\"id\":\"42\",\"X-Request-Id\":\"req-7\"}"));
        EntityExchangeResult<byte[]> allowed = post(controller, sessionId,
            call("54", "persons__getPersonV1", "{\"id\":\"43\",\"X-Request-Id\":\"req-7\"}"));

        assertEquals(HttpStatus.FORBIDDEN, denied.getStatus());
        assertEquals("denied by policy rule deny-person-42", json(denied).at("/error/message").asText());
        assertEquals(HttpStatus.OK, allowed.getStatus(),
            "the denied call must not consume the only token of the one-call-per-minute limit");
        assertEquals("{\"id\":43}", json(allowed).at("/result/structuredContent").toString());
        assertEquals(1, restCalls("/persons/api/v1/persons/43").size());
        assertTrue(rest.requests().stream().noneMatch(request -> "/persons/api/v1/persons/42".equals(request.rawPath())),
            "the denied call must never reach the service");
    }

}
