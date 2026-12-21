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
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.client.WebClient;
import org.zowe.apiml.constants.EurekaMetadataDefinition;
import org.zowe.apiml.mcp.McpServiceMetadata;
import org.zowe.apiml.product.version.VersionInfo;
import org.zowe.apiml.product.version.VersionInfoDetails;
import org.zowe.apiml.product.version.VersionService;
import org.zowe.apiml.security.common.auth.saf.SafResourceAccessVerifying;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import org.zowe.apiml.message.yaml.YamlMessageService;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Wiring of the generated OpenAPI tools into the aggregated {@code tools/list}: the tools appear
 * prefixed by the service ID, a failing or erroring OpenAPI source leaves the list working
 * (fail closed), and a REST service that did not opt in is never fetched.
 */
class McpAggregationGeneratedToolsTest {

    private static final String USER = "USER1";
    private static final String MCP_URL = McpAggregationController.MCP_URL;
    private static final String INITIALIZE = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\","
        + "\"params\":{\"protocolVersion\":\"2025-11-25\",\"capabilities\":{},\"clientInfo\":{\"name\":\"test\",\"version\":\"1\"}}}";
    private static final String TOOLS_LIST = "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final VersionService versionService = mock(VersionService.class);
    private final ReactiveDiscoveryClient discoveryClient = mock(ReactiveDiscoveryClient.class);
    private final SafResourceAccessVerifying safResourceAccessVerifying = mock(SafResourceAccessVerifying.class);
    private final Map<String, List<ServiceInstance>> services = new HashMap<>();
    private final List<java.nio.file.Path> filesToDelete = new ArrayList<>();

    private FakeOpenApiServer server;
    private McpAggregationProperties aggregationProperties;
    private McpOpenApiTools openApiTools;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() throws Exception {
        when(versionService.getVersion())
            .thenReturn(new VersionInfo(null, new VersionInfoDetails("3.5.0", "1", "abc1234")));
        when(discoveryClient.getServices())
            .thenAnswer(invocation -> Flux.fromIterable(new ArrayList<>(services.keySet())));
        when(discoveryClient.getInstances(anyString()))
            .thenAnswer(invocation -> Flux.fromIterable(services.getOrDefault(invocation.getArgument(0), List.of())));
        server = new FakeOpenApiServer();
        aggregationProperties = new McpAggregationProperties(true, Duration.ofMinutes(30), 1000, "__", Duration.ofSeconds(5));
        openApiTools = openApiTools(McpPolicyTestSupport.disabled(
            new YamlMessageService("/gateway-log-messages.yml")));
        logs = new ListAppender<>();
        logs.start();
        loggedClasses().forEach(type -> ((Logger) LoggerFactory.getLogger(type)).addAppender(logs));
    }

    @AfterEach
    void tearDown() {
        loggedClasses().forEach(type -> ((Logger) LoggerFactory.getLogger(type)).detachAppender(logs));
        server.close();
        for (java.nio.file.Path file : filesToDelete) {
            try {
                java.nio.file.Files.deleteIfExists(file);
            } catch (IOException e) {
                // the temporary policy files are removed on a best effort basis
            }
        }
    }

    private static List<Class<?>> loggedClasses() {
        return List.of(McpAggregationController.class, McpOpenApiTools.class);
    }

    private McpOpenApiTools openApiTools(McpPolicyEnforcement policy) {
        return new McpOpenApiTools(
            discoveryClient, WebClient.builder().build(), new McpOpenApiProperties(Duration.ofMinutes(10)),
            new McpOpenApiToolGenerator(objectMapper),
            new McpAuthorizer(safResourceAccessVerifying, "ZOWE", "APIML."),
            new McpAuthorizationProperties(false), aggregationProperties, new McpResponseProperties(1048576),
            policy, new MutableClock(Instant.parse("2026-01-01T00:00:00Z")));
    }

    /**
     * @param content YAML of the policy file
     * @return enforcement of the policy engine switched on with the given policy
     */
    private McpPolicyEnforcement policy(String content) {
        String file;
        try {
            java.nio.file.Path path = java.nio.file.Files.createTempFile("mcp-policy", ".yml");
            java.nio.file.Files.writeString(path, content);
            filesToDelete.add(path);
            file = path.toString();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        YamlMessageService messageService = new YamlMessageService("/gateway-log-messages.yml");
        return new McpPolicyEnforcement(new McpPolicyEngine(new McpPolicyProperties(true, file), messageService),
            messageService, new McpAuditLog(McpAuditProperties.defaults()));
    }

    private static String fixture(String name) {
        try (InputStream input = McpAggregationGeneratedToolsTest.class.getResourceAsStream("/mcp/openapi/" + name)) {
            if (input == null) {
                throw new IllegalStateException("missing fixture " + name);
            }
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private McpAggregationController controller() {
        return controller(openApiTools);
    }

    private McpAggregationController controller(McpOpenApiTools tools) {
        McpProperties mcpProperties = new McpProperties("", server.url(""));
        McpAggregationSessionRegistry registry = new McpAggregationSessionRegistry(aggregationProperties,
            new MutableClock(Instant.parse("2026-01-01T00:00:00Z")));
        McpAggregationBackendClient backendClient = new McpAggregationBackendClient(
            WebClient.builder().build(), mcpProperties, aggregationProperties,
            new McpResponseProperties(1048576), objectMapper);
        return new McpAggregationController(
            aggregationProperties, registry, new McpMessageProperties(1048576, ""),
            objectMapper, versionService, mcpProperties,
            new McpAggregationBackends(discoveryClient), backendClient, tools,
            mock(McpOpenApiToolExecutor.class));
    }

    private void publishOpenApiService(String serviceId, String swaggerUrl, boolean optedIn) {
        Map<String, String> metadata = new HashMap<>();
        if (optedIn) {
            metadata.put(McpServiceMetadata.MCP_OPENAPI_ENABLED, "true");
        }
        metadata.put(EurekaMetadataDefinition.API_INFO + ".0." + EurekaMetadataDefinition.API_INFO_API_ID,
            "apiml." + serviceId);
        metadata.put(EurekaMetadataDefinition.API_INFO + ".0." + EurekaMetadataDefinition.API_INFO_SWAGGER_URL,
            swaggerUrl);
        services.computeIfAbsent(serviceId, key -> new ArrayList<>())
            .add(new DefaultServiceInstance(serviceId + "-1", serviceId, "localhost", 8080, false, metadata));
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
            .contentType(MediaType.APPLICATION_JSON);
        if (sessionId != null) {
            request = request.header(McpMessage.SESSION_ID_HEADER, sessionId);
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
        EntityExchangeResult<byte[]> result = post(controller, null, INITIALIZE);
        String sessionId = result.getResponseHeaders().getFirst(McpMessage.SESSION_ID_HEADER);
        assertNotNull(sessionId);
        return sessionId;
    }

    private List<String> toolNames(JsonNode response) {
        List<String> names = new ArrayList<>();
        response.path(McpJsonRpc.FIELD_RESULT).path("tools").forEach(tool -> names.add(tool.path("name").asText()));
        return names;
    }

    private long warnCount() {
        return logs.list.stream().filter(event -> event.getLevel() == Level.WARN).count();
    }

    @Test
    void givenOpenApiService_whenToolsList_thenGeneratedToolsAreAppendedWithTheServicePrefix() {
        server.respond("/openapi.json", 200, "application/json", fixture("openapi30.json"));
        publishOpenApiService("persons", server.url("/openapi.json"), true);
        McpAggregationController controller = controller();
        String sessionId = initialize(controller);

        JsonNode response = json(post(controller, sessionId, TOOLS_LIST));

        assertEquals(List.of("persons__getPersons", "persons__getPerson", "persons__get__persons__id__tags"),
            toolNames(response));
        assertEquals(List.of("/openapi.json"), server.requests());
        assertEquals(2, response.get(McpJsonRpc.FIELD_ID).asInt());
        assertFalse(response.path(McpJsonRpc.FIELD_RESULT).has("nextCursor"));
        assertEquals("object", response.path(McpJsonRpc.FIELD_RESULT).path("tools").get(0)
            .path("inputSchema").path("type").asText());
    }

    @Test
    void givenNotOptedInRestService_whenToolsList_thenItIsEmptyAndTheServiceIsNeverFetched() {
        server.respond("/openapi.json", 200, "application/json", fixture("openapi30.json"));
        publishOpenApiService("persons", server.url("/openapi.json"), false);
        McpAggregationController controller = controller();
        String sessionId = initialize(controller);

        JsonNode response = json(post(controller, sessionId, TOOLS_LIST));

        assertEquals(List.of(), toolNames(response));
        assertEquals("[]", response.path(McpJsonRpc.FIELD_RESULT).path("tools").toString());
        assertEquals(List.of(), server.requests());
        assertEquals(0, warnCount());
    }

    @Test
    void givenOpenApiFetchFailure_whenToolsList_thenTheListStillSucceedsWithoutTheService() {
        server.respond("/openapi.json", 500, "application/json", "{\"error\":\"boom\"}");
        publishOpenApiService("persons", server.url("/openapi.json"), true);
        McpAggregationController controller = controller();
        String sessionId = initialize(controller);

        JsonNode response = json(post(controller, sessionId, TOOLS_LIST));

        assertEquals(List.of(), toolNames(response));
        assertEquals(1, warnCount());
    }

    @Test
    void givenOpenApiToolsError_whenToolsList_thenTheListStillSucceedsWithEmptyTools() {
        McpOpenApiTools failing = mock(McpOpenApiTools.class);
        when(failing.list(anyString(), any())).thenReturn(Mono.error(new IllegalStateException("discovery down")));
        McpAggregationController controller = controller(failing);
        String sessionId = initialize(controller);

        JsonNode response = json(post(controller, sessionId, TOOLS_LIST));

        assertEquals(List.of(), toolNames(response));
        assertEquals(1, warnCount());
    }

    @Test
    void givenUnconditionalDenyRule_whenToolsList_thenTheDeniedGeneratedToolIsOmitted() {
        server.respond("/openapi.json", 200, "application/json", fixture("openapi30.json"));
        publishOpenApiService("persons", server.url("/openapi.json"), true);
        McpPolicyEnforcement policy = policy("""
            version: 1
            defaultEffect: allow
            rules:
              - id: deny-get-person
                effect: deny
                match:
                  service: persons
                  tool: getPerson
            """);
        McpAggregationController controller = controller(openApiTools(policy));
        String sessionId = initialize(controller);

        JsonNode response = json(post(controller, sessionId, TOOLS_LIST));

        assertEquals(List.of("persons__getPersons", "persons__get__persons__id__tags"), toolNames(response));
    }

    @Test
    void givenConditionalDenyRule_whenToolsList_thenTheGeneratedToolStaysListed() {
        server.respond("/openapi.json", 200, "application/json", fixture("openapi30.json"));
        publishOpenApiService("persons", server.url("/openapi.json"), true);
        McpPolicyEnforcement policy = policy("""
            version: 1
            defaultEffect: allow
            rules:
              - id: deny-get-person-one
                effect: deny
                match:
                  service: persons
                  tool: getPerson
                when:
                  - pointer: /id
                    equals: "1"
            """);
        McpAggregationController controller = controller(openApiTools(policy));
        String sessionId = initialize(controller);

        JsonNode response = json(post(controller, sessionId, TOOLS_LIST));

        assertEquals(List.of("persons__getPersons", "persons__getPerson", "persons__get__persons__id__tags"),
            toolNames(response));
    }

}
