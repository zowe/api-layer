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
import com.netflix.appinfo.InstanceInfo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.ReactiveDiscoveryClient;
import org.springframework.cloud.netflix.eureka.EurekaServiceInstance;
import org.springframework.security.core.Authentication;
import org.springframework.web.reactive.function.client.WebClient;
import org.zowe.apiml.constants.EurekaMetadataDefinition;
import org.zowe.apiml.mcp.McpServiceMetadata;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class McpOpenApiToolsTest {

    private static final String USER = "USER1";
    private static final String API_ID = "apiml.persons";
    private static final Duration CACHE_TTL = Duration.ofMinutes(10);

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ReactiveDiscoveryClient discoveryClient = mock(ReactiveDiscoveryClient.class);
    private final SafResourceAccessVerifying safResourceAccessVerifying = mock(SafResourceAccessVerifying.class);
    private final McpAuthorizer authorizer = new McpAuthorizer(safResourceAccessVerifying, "ZOWE", "APIML.");
    private final Map<String, List<ServiceInstance>> services = new HashMap<>();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));

    private FakeOpenApiServer server;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() throws Exception {
        when(discoveryClient.getServices())
            .thenAnswer(invocation -> Flux.fromIterable(new ArrayList<>(services.keySet())));
        when(discoveryClient.getInstances(anyString()))
            .thenAnswer(invocation -> Flux.fromIterable(services.getOrDefault(invocation.getArgument(0), List.of())));
        server = new FakeOpenApiServer();
        Logger logger = (Logger) LoggerFactory.getLogger(McpOpenApiTools.class);
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(McpOpenApiTools.class)).detachAppender(logs);
        server.close();
    }

    private static String fixture(String name) {
        try (InputStream input = McpOpenApiToolsTest.class.getResourceAsStream("/mcp/openapi/" + name)) {
            if (input == null) {
                throw new IllegalStateException("missing fixture " + name);
            }
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private McpOpenApiTools tools(boolean authorizationEnabled) {
        return new McpOpenApiTools(
            discoveryClient,
            WebClient.builder().build(),
            new McpOpenApiProperties(CACHE_TTL),
            new McpOpenApiToolGenerator(objectMapper),
            authorizer,
            new McpAuthorizationProperties(authorizationEnabled),
            new McpAggregationProperties(true, Duration.ofMinutes(30), 1000, "__", Duration.ofSeconds(5)),
            new McpResponseProperties(1048576),
            clock);
    }

    private static Map<String, String> metadata(String swaggerUrl) {
        Map<String, String> metadata = new HashMap<>();
        metadata.put(McpServiceMetadata.MCP_OPENAPI_ENABLED, "true");
        if (swaggerUrl != null) {
            metadata.put(EurekaMetadataDefinition.API_INFO + ".0." + EurekaMetadataDefinition.API_INFO_API_ID, API_ID);
            metadata.put(EurekaMetadataDefinition.API_INFO + ".0."
                + EurekaMetadataDefinition.API_INFO_SWAGGER_URL, swaggerUrl);
        }
        return metadata;
    }

    private ServiceInstance publish(String serviceId, ServiceInstance instance) {
        services.computeIfAbsent(serviceId, key -> new ArrayList<>()).add(instance);
        return instance;
    }

    private ServiceInstance publish(String serviceId, String swaggerUrl) {
        return publish(serviceId, new DefaultServiceInstance(serviceId + "-1", serviceId, "localhost", 8080, false,
            metadata(swaggerUrl)));
    }

    private long warnCount() {
        return logs.list.stream().filter(event -> event.getLevel() == Level.WARN).count();
    }

    private static List<String> names(List<JsonNode> tools) {
        List<String> names = new ArrayList<>();
        tools.forEach(tool -> names.add(tool.path("name").asText()));
        return names;
    }

    @Test
    void givenOptedInService_whenList_thenToolsAreFetchedOnceAndCachedUntilTtlExpires() {
        server.respond("/openapi.json", 200, "application/json", fixture("openapi30.json"));
        publish("persons", server.url("/openapi.json"));
        McpOpenApiTools tools = tools(false);

        List<JsonNode> first = tools.list(USER).block();
        assertEquals(List.of("persons__getPersons", "persons__getPerson", "persons__get__persons__id__tags"), names(first));
        assertEquals(1, server.requests().size());
        assertEquals(List.of("/openapi.json"), server.requests());
        assertEquals("object", first.get(0).path("inputSchema").path("type").asText());
        assertTrue(first.get(0).path("annotations").path("readOnlyHint").asBoolean());

        List<JsonNode> second = tools.list(USER).block();
        assertEquals(3, second.size());
        assertEquals(1, server.requests().size());
        assertEquals(0, warnCount());

        clock.advance(CACHE_TTL);

        List<JsonNode> afterExpiry = tools.list(USER).block();
        assertEquals(3, afterExpiry.size());
        assertEquals(2, server.requests().size());
    }

    @Test
    void givenNotOptedInService_whenList_thenServiceIsNeverFetched() {
        server.respond("/openapi.json", 200, "application/json", fixture("openapi30.json"));
        Map<String, String> metadata = metadata(server.url("/openapi.json"));
        metadata.remove(McpServiceMetadata.MCP_OPENAPI_ENABLED);
        publish("persons", new DefaultServiceInstance("persons-1", "persons", "localhost", 8080, false, metadata));
        Map<String, String> disabled = metadata(server.url("/openapi.json"));
        disabled.put(McpServiceMetadata.MCP_OPENAPI_ENABLED, "false");
        publish("bytes", new DefaultServiceInstance("bytes-1", "bytes", "localhost", 8080, false, disabled));

        List<JsonNode> tools = tools(false).list(USER).block();

        assertTrue(tools.isEmpty());
        assertTrue(server.requests().isEmpty());
        assertEquals(0, warnCount());
    }

    @Test
    void givenNotUpInstance_whenList_thenServiceIsNeverFetched() {
        server.respond("/openapi.json", 200, "application/json", fixture("openapi30.json"));
        InstanceInfo instanceInfo = mock(InstanceInfo.class);
        when(instanceInfo.getStatus()).thenReturn(InstanceInfo.InstanceStatus.DOWN);
        EurekaServiceInstance down = mock(EurekaServiceInstance.class);
        when(down.getInstanceInfo()).thenReturn(instanceInfo);
        publish("persons", down);

        List<JsonNode> tools = tools(false).list(USER).block();

        assertTrue(tools.isEmpty());
        assertTrue(server.requests().isEmpty());
    }

    @Test
    void givenFetchFailure_whenList_thenServiceIsOmittedWithOneWarn() {
        server.respond("/openapi.json", 500, "application/json", "{\"error\":\"boom\"}");
        publish("persons", server.url("/openapi.json"));

        List<JsonNode> tools = tools(false).list(USER).block();

        assertTrue(tools.isEmpty());
        assertEquals(1, server.requests().size());
        assertEquals(1, warnCount());
    }

    @Test
    void givenInvalidDocument_whenList_thenFailingServiceIsOmittedAndOtherServicesStillListed() {
        server.respond("/broken.json", 200, "application/json", "not a document");
        server.respond("/openapi.json", 200, "application/json", fixture("swagger20.json"));
        publish("broken", server.url("/broken.json"));
        publish("persons", server.url("/openapi.json"));

        List<JsonNode> tools = tools(false).list(USER).block();

        assertEquals(List.of("persons__listPersons", "persons__getPerson"), names(tools));
        assertEquals(2, server.requests().size());
        assertEquals(1, warnCount());
    }

    @Test
    void givenServiceWithoutSwaggerUrl_whenList_thenOmittedWithoutHttpRequest() {
        publish("persons", new DefaultServiceInstance("persons-1", "persons", "localhost", 8080, false,
            metadata(null)));

        List<JsonNode> tools = tools(false).list(USER).block();

        assertTrue(tools.isEmpty());
        assertTrue(server.requests().isEmpty());
        assertEquals(1, warnCount());
    }

    @Test
    void givenApiIdConfigured_whenResolvingDocumentUrl_thenSelectedApiInfoIsUsed() {
        Map<String, String> metadata = new HashMap<>();
        metadata.put(EurekaMetadataDefinition.API_INFO + ".0." + EurekaMetadataDefinition.API_INFO_API_ID, "first.api");
        metadata.put(EurekaMetadataDefinition.API_INFO + ".0." + EurekaMetadataDefinition.API_INFO_SWAGGER_URL,
            "https://first.example.com/openapi.json");
        metadata.put(EurekaMetadataDefinition.API_INFO + ".1." + EurekaMetadataDefinition.API_INFO_API_ID, "second.api");
        metadata.put(EurekaMetadataDefinition.API_INFO + ".1." + EurekaMetadataDefinition.API_INFO_SWAGGER_URL,
            "https://second.example.com/openapi.json");
        metadata.put(McpServiceMetadata.MCP_OPENAPI_API_ID, "SECOND.API");

        ServiceInstance instance = new DefaultServiceInstance("svc-1", "svc", "localhost", 8080, false, metadata);
        assertEquals("https://second.example.com/openapi.json", McpOpenApiTools.documentUrl(instance));

        metadata.remove(McpServiceMetadata.MCP_OPENAPI_API_ID);
        assertEquals("https://first.example.com/openapi.json", McpOpenApiTools.documentUrl(instance));

        metadata.put(McpServiceMetadata.MCP_OPENAPI_API_ID, "unknown.api");
        assertNull(McpOpenApiTools.documentUrl(instance));
    }

    @Test
    void givenRelativeSwaggerUrl_whenResolvingDocumentUrl_thenItIsResolvedAgainstTheInstance() {
        Map<String, String> metadata = new HashMap<>();
        metadata.put(EurekaMetadataDefinition.API_INFO + ".0." + EurekaMetadataDefinition.API_INFO_SWAGGER_URL,
            "/v3/api-docs");

        ServiceInstance http = new DefaultServiceInstance("svc-1", "svc", "host.example.com", 8080, false, metadata);
        assertEquals("http://host.example.com:8080/v3/api-docs", McpOpenApiTools.documentUrl(http));

        ServiceInstance https = new DefaultServiceInstance("svc-1", "svc", "host.example.com", 8443, true, metadata);
        assertEquals("https://host.example.com:8443/v3/api-docs", McpOpenApiTools.documentUrl(https));

        Map<String, String> unsupported = new HashMap<>();
        unsupported.put(EurekaMetadataDefinition.API_INFO + ".0." + EurekaMetadataDefinition.API_INFO_SWAGGER_URL,
            "file:/etc/passwd");
        assertNull(McpOpenApiTools.documentUrl(
            new DefaultServiceInstance("svc-1", "svc", "host.example.com", 8080, false, unsupported)));

        assertNull(McpOpenApiTools.documentUrl(
            new DefaultServiceInstance("svc-1", "svc", "host.example.com", 8080, false, new HashMap<>())));
        ServiceInstance withoutMetadata = mock(ServiceInstance.class);
        when(withoutMetadata.getMetadata()).thenReturn(null);
        assertNull(McpOpenApiTools.documentUrl(withoutMetadata));
    }

    @Test
    void givenAuthorizationEnabled_whenList_thenAllowedToolsOnlyAndProfileUsesGeneratedName() {
        server.respond("/openapi.json", 200, "application/json", fixture("openapi30.json"));
        publish("persons", server.url("/openapi.json"));
        when(safResourceAccessVerifying.hasSafResourceAccess(any(), eq("ZOWE"),
            eq("APIML.MCP.PERSONS.GETPERSONS"), eq("READ"))).thenReturn(true);

        List<JsonNode> tools = tools(true).list(USER).block();

        assertEquals(List.of("persons__getPersons"), names(tools));
        ArgumentCaptor<Authentication> authentication = ArgumentCaptor.forClass(Authentication.class);
        verify(safResourceAccessVerifying).hasSafResourceAccess(authentication.capture(), eq("ZOWE"),
            eq("APIML.MCP.PERSONS.GETPERSONS"), eq("READ"));
        assertEquals(USER, authentication.getValue().getName());
    }

    @Test
    void givenAuthorizationEnabled_whenSafProviderThrows_thenOnlyThatToolIsOmitted() {
        server.respond("/openapi.json", 200, "application/json", fixture("openapi30.json"));
        publish("persons", server.url("/openapi.json"));
        when(safResourceAccessVerifying.hasSafResourceAccess(any(), eq("ZOWE"),
            eq("APIML.MCP.PERSONS.GETPERSONS"), eq("READ"))).thenThrow(new IllegalStateException("SAF down"));
        when(safResourceAccessVerifying.hasSafResourceAccess(any(), eq("ZOWE"),
            eq("APIML.MCP.PERSONS.GETPERSON"), eq("READ"))).thenReturn(true);

        List<JsonNode> tools = tools(true).list(USER).block();

        assertEquals(List.of("persons__getPerson"), names(tools));
    }

    @Test
    void givenAuthorizationDisabled_whenList_thenAuthorizerIsNeverCalled() {
        server.respond("/openapi.json", 200, "application/json", fixture("openapi30.json"));
        publish("persons", server.url("/openapi.json"));

        List<JsonNode> tools = tools(false).list(USER).block();

        assertEquals(3, tools.size());
        verifyNoInteractions(safResourceAccessVerifying);
    }

    @Test
    void givenGeneratedTool_whenPublished_thenServiceIdIsLowerCasedAndUsedAsPrefix() {
        server.respond("/openapi.json", 200, "application/json", fixture("openapi30.json"));
        publish("PERSONS", new DefaultServiceInstance("PERSONS-1", "PERSONS", "localhost", 8080, false,
            metadata(server.url("/openapi.json"))));

        List<JsonNode> tools = tools(false).list(USER).block();

        assertEquals(List.of("persons__getPersons", "persons__getPerson", "persons__get__persons__id__tags"), names(tools));
    }

}
