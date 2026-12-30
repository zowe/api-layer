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
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.zowe.apiml.apicatalog.model.McpCatalogTool;
import org.zowe.apiml.apicatalog.model.McpServiceToolsResponse;
import org.zowe.apiml.mcp.McpServiceMetadata;
import org.zowe.apiml.message.yaml.YamlMessageService;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class McpToolsServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-18T10:00:00Z");
    private static final String USER_ID = McpTestSupport.USER_ID;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final YamlMessageService messageService = new YamlMessageService("/apicatalog-log-messages.yml");

    private DiscoveryClient discoveryClient;
    private McpToolsDiscoveryClient discovery;
    private McpRegistryProxy registryProxy;
    private MutableClock clock;

    @BeforeEach
    void setUp() {
        discoveryClient = mock(DiscoveryClient.class);
        discovery = mock(McpToolsDiscoveryClient.class);
        registryProxy = mock(McpRegistryProxy.class);
        clock = new MutableClock(NOW);
    }

    private static McpDiscoveryProperties properties(boolean enabled) {
        return new McpDiscoveryProperties(
            enabled, Duration.ofMinutes(10), "/catalog.p12", "PKCS12", "secret", "mcpuser",
            "/trust.p12", "PKCS12", "trustsecret", true, false
        );
    }

    private McpToolsService service(boolean enabled) {
        return new McpToolsService(properties(enabled), discoveryClient, discovery, registryProxy,
            messageService, objectMapper, clock);
    }

    private static ServiceInstance instance(String serviceId, Map<String, String> metadata) {
        return new DefaultServiceInstance("instance-1", serviceId, "localhost", 1234, true, metadata);
    }

    private void givenMcpService(String mcpPath) {
        Map<String, String> metadata = (mcpPath == null)
            ? Map.of(McpServiceMetadata.MCP_ENABLED, "true")
            : Map.of(McpServiceMetadata.MCP_ENABLED, "true", McpServiceMetadata.MCP_PATH, mcpPath);
        when(discoveryClient.getInstances(McpTestSupport.SERVICE_ID))
            .thenReturn(List.of(instance(McpTestSupport.SERVICE_ID, metadata)));
    }

    private JsonNode asJson(ResponseEntity<Object> response) {
        return objectMapper.valueToTree(response.getBody());
    }

    private static McpCatalogTool tool(String name) {
        return new McpCatalogTool(name, "Title of " + name, "Description of " + name, Map.of("type", "object"));
    }

    @Test
    void givenDiscoveryOff_whenToolsRequested_thenProxiesGatewayRegistryAndMapsTools() {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, "Bearer caller-token");
        String gatewayBody = "{\"serviceId\":\"mcpservice\",\"mcpPath\":\"/mcpservice/api/v1/mcp\",\"source\":\"gateway-registry\","
            + "\"tools\":[{\"name\":\"weather\",\"title\":\"Weather\",\"description\":\"Forecast\","
            + "\"inputSchema\":{\"type\":\"object\",\"properties\":{\"city\":{\"type\":\"string\"}}},"
            + "\"inputSchemaSha256\":\"abc\",\"lastSeen\":\"2026-12-18T09:00:00Z\"}]}";
        when(registryProxy.fetch(McpTestSupport.SERVICE_ID, headers))
            .thenReturn(new McpRegistryProxy.ProxyResponse(200, gatewayBody));

        ResponseEntity<Object> response = service(false).getServiceTools(McpTestSupport.SERVICE_ID, headers).block();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        McpServiceToolsResponse body = assertInstanceOf(McpServiceToolsResponse.class, response.getBody());
        assertEquals(McpTestSupport.SERVICE_ID, body.serviceId());
        assertEquals(McpServiceToolsResponse.SOURCE_GATEWAY_REGISTRY, body.source());
        assertNull(body.discoveredAs());
        assertNull(body.lastRefresh());
        assertNull(body.error());
        assertEquals(1, body.tools().size());
        assertEquals("weather", body.tools().get(0).name());
        assertEquals("Weather", body.tools().get(0).title());
        assertEquals("Forecast", body.tools().get(0).description());
        assertEquals("string", objectMapper.valueToTree(body.tools().get(0).inputSchema()).at("/properties/city/type").asText());

        JsonNode json = asJson(response);
        assertEquals("weather", json.at("/tools/0/name").asText());
        assertNull(json.at("/tools/0").get("inputSchemaSha256"), "Gateway-only fields must not leak: " + json);
        assertNull(json.at("/tools/0").get("lastSeen"), "Gateway-only fields must not leak: " + json);
        verifyNoInteractions(discoveryClient, discovery);
    }

    @Test
    void givenDiscoveryOffAndGatewayNotFound_whenToolsRequested_thenRelays404Body() {
        when(registryProxy.fetch(eq(McpTestSupport.SERVICE_ID), any()))
            .thenReturn(new McpRegistryProxy.ProxyResponse(404,
                "{\"messages\":[{\"messageKey\":\"org.zowe.apiml.gateway.mcp.serviceNotFound\"}]}"));

        ResponseEntity<Object> response = service(false).getServiceTools(McpTestSupport.SERVICE_ID, new HttpHeaders()).block();

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        JsonNode json = asJson(response);
        assertEquals("org.zowe.apiml.gateway.mcp.serviceNotFound", json.at("/messages/0/messageKey").asText());
    }

    @Test
    void givenDiscoveryOffAndGatewayUnavailable_whenToolsRequested_thenReturns502Message() {
        when(registryProxy.fetch(eq(McpTestSupport.SERVICE_ID), any()))
            .thenThrow(new McpDiscoveryException("Gateway request failed (IllegalStateException)"));

        ResponseEntity<Object> response = service(false).getServiceTools(McpTestSupport.SERVICE_ID, new HttpHeaders()).block();

        assertEquals(HttpStatus.BAD_GATEWAY, response.getStatusCode());
        JsonNode json = asJson(response);
        assertEquals(McpToolsService.MCP_TOOLS_RETRIEVAL_FAILED_KEY, json.at("/messages/0/messageKey").asText());
        assertTrue(json.at("/messages/0/messageContent").asText().contains("Gateway request failed (IllegalStateException)"), json.toString());
    }

    @Test
    void givenDiscoveryOnAndUnknownService_whenToolsRequested_thenReturns404Message() {
        when(discoveryClient.getInstances(McpTestSupport.SERVICE_ID)).thenReturn(List.of());

        ResponseEntity<Object> response = service(true).getServiceTools(McpTestSupport.SERVICE_ID, new HttpHeaders()).block();

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        JsonNode json = asJson(response);
        assertEquals(McpToolsService.SERVICE_NOT_FOUND_KEY, json.at("/messages/0/messageKey").asText());
        verifyNoInteractions(discovery);
    }

    @Test
    void givenDiscoveryOnAndNonMcpService_whenToolsRequested_thenReturns404Message() {
        when(discoveryClient.getInstances(McpTestSupport.SERVICE_ID))
            .thenReturn(List.of(instance(McpTestSupport.SERVICE_ID, Map.of("apiml.service.title", "Not MCP"))));

        ResponseEntity<Object> response = service(true).getServiceTools(McpTestSupport.SERVICE_ID, new HttpHeaders()).block();

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        JsonNode json = asJson(response);
        assertEquals(McpToolsService.SERVICE_NOT_FOUND_KEY, json.at("/messages/0/messageKey").asText());
        verifyNoInteractions(discovery);
    }

    @Test
    void givenDiscoveryOnAndServiceWithoutMcpPath_whenToolsRequested_thenReturnsUnavailableWithReason() {
        givenMcpService(null);

        ResponseEntity<Object> response = service(true).getServiceTools(McpTestSupport.SERVICE_ID, new HttpHeaders()).block();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        McpServiceToolsResponse body = assertInstanceOf(McpServiceToolsResponse.class, response.getBody());
        assertEquals(McpServiceToolsResponse.SOURCE_UNAVAILABLE, body.source());
        assertEquals(McpToolsService.UNAVAILABLE_REASON, body.error());
        assertTrue(body.tools().isEmpty());
        assertNull(body.discoveredAs());
        assertNull(body.lastRefresh());
        verifyNoInteractions(discovery);
    }

    @Test
    void givenDiscoveryOn_whenToolsRequested_thenCachesUntilRefreshIntervalAndRefreshesOnDemand() {
        givenMcpService(McpTestSupport.MCP_PATH);
        when(discovery.discover(McpTestSupport.SERVICE_ID, McpTestSupport.MCP_PATH))
            .thenReturn(new McpToolsDiscoveryClient.DiscoveryResult(List.of(tool("weather")), USER_ID));
        McpToolsService service = service(true);

        ResponseEntity<Object> first = service.getServiceTools(McpTestSupport.SERVICE_ID, new HttpHeaders()).block();
        McpServiceToolsResponse firstBody = assertInstanceOf(McpServiceToolsResponse.class, first.getBody());
        assertEquals(McpServiceToolsResponse.SOURCE_CATALOG_DISCOVERY, firstBody.source());
        assertEquals(USER_ID, firstBody.discoveredAs());
        assertEquals(NOW.toString(), firstBody.lastRefresh());
        assertNull(firstBody.error());
        assertEquals(1, firstBody.tools().size());
        assertEquals("weather", firstBody.tools().get(0).name());

        clock.set(NOW.plus(Duration.ofMinutes(9)));
        ResponseEntity<Object> cached = service.getServiceTools(McpTestSupport.SERVICE_ID, new HttpHeaders()).block();
        assertEquals(NOW.toString(), assertInstanceOf(McpServiceToolsResponse.class, cached.getBody()).lastRefresh());
        verify(discovery, times(1)).discover(McpTestSupport.SERVICE_ID, McpTestSupport.MCP_PATH);

        clock.set(NOW.plus(Duration.ofMinutes(10)));
        when(discovery.discover(McpTestSupport.SERVICE_ID, McpTestSupport.MCP_PATH))
            .thenReturn(new McpToolsDiscoveryClient.DiscoveryResult(List.of(tool("admin")), USER_ID));
        ResponseEntity<Object> refreshed = service.getServiceTools(McpTestSupport.SERVICE_ID, new HttpHeaders()).block();
        McpServiceToolsResponse refreshedBody = assertInstanceOf(McpServiceToolsResponse.class, refreshed.getBody());
        assertEquals(NOW.plus(Duration.ofMinutes(10)).toString(), refreshedBody.lastRefresh());
        assertEquals("admin", refreshedBody.tools().get(0).name());
        verify(discovery, times(2)).discover(McpTestSupport.SERVICE_ID, McpTestSupport.MCP_PATH);
    }

    @Test
    void givenDiscoveryOnAndFirstDiscoveryFails_whenToolsRequested_thenReturnsErrorWithEmptyTools() {
        givenMcpService(McpTestSupport.MCP_PATH);
        when(discovery.discover(McpTestSupport.SERVICE_ID, McpTestSupport.MCP_PATH))
            .thenThrow(new McpDiscoveryException("initialize failed: HTTP 502 Bad Gateway"));

        ResponseEntity<Object> response = service(true).getServiceTools(McpTestSupport.SERVICE_ID, new HttpHeaders()).block();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        McpServiceToolsResponse body = assertInstanceOf(McpServiceToolsResponse.class, response.getBody());
        assertEquals(McpServiceToolsResponse.SOURCE_CATALOG_DISCOVERY, body.source());
        assertEquals("initialize failed: HTTP 502 Bad Gateway", body.error());
        assertTrue(body.tools().isEmpty());
        assertNull(body.discoveredAs());
        assertNull(body.lastRefresh());
    }

    @Test
    void givenDiscoveryOnAndRefreshFails_whenToolsRequested_thenKeepsLastGoodResultAndRecordsError() {
        givenMcpService(McpTestSupport.MCP_PATH);
        when(discovery.discover(McpTestSupport.SERVICE_ID, McpTestSupport.MCP_PATH))
            .thenReturn(new McpToolsDiscoveryClient.DiscoveryResult(List.of(tool("weather")), USER_ID));
        McpToolsService service = service(true);
        service.getServiceTools(McpTestSupport.SERVICE_ID, new HttpHeaders()).block();

        clock.set(NOW.plus(Duration.ofMinutes(10)));
        doThrow(new McpDiscoveryException("tools/list failed: HTTP 500 Internal Server Error"))
            .when(discovery).discover(McpTestSupport.SERVICE_ID, McpTestSupport.MCP_PATH);
        ResponseEntity<Object> failed = service.getServiceTools(McpTestSupport.SERVICE_ID, new HttpHeaders()).block();

        McpServiceToolsResponse failedBody = assertInstanceOf(McpServiceToolsResponse.class, failed.getBody());
        assertEquals("tools/list failed: HTTP 500 Internal Server Error", failedBody.error());
        assertEquals(1, failedBody.tools().size());
        assertEquals("weather", failedBody.tools().get(0).name());
        assertEquals(USER_ID, failedBody.discoveredAs());
        assertEquals(NOW.toString(), failedBody.lastRefresh());

        clock.set(NOW.plus(Duration.ofMinutes(20)));
        doReturn(new McpToolsDiscoveryClient.DiscoveryResult(List.of(tool("admin")), USER_ID))
            .when(discovery).discover(McpTestSupport.SERVICE_ID, McpTestSupport.MCP_PATH);
        ResponseEntity<Object> recovered = service.getServiceTools(McpTestSupport.SERVICE_ID, new HttpHeaders()).block();
        McpServiceToolsResponse recoveredBody = assertInstanceOf(McpServiceToolsResponse.class, recovered.getBody());
        assertNull(recoveredBody.error());
        assertEquals("admin", recoveredBody.tools().get(0).name());
    }

    @Test
    void givenDiscoveryOnAndDiscoveryClientFails_whenToolsRequested_thenReturns500Message() {
        when(discoveryClient.getInstances(McpTestSupport.SERVICE_ID)).thenThrow(new IllegalStateException("Eureka down"));

        ResponseEntity<Object> response = service(true).getServiceTools(McpTestSupport.SERVICE_ID, new HttpHeaders()).block();

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        JsonNode json = asJson(response);
        assertEquals(McpToolsService.SERVICE_RETRIEVAL_FAILED_KEY, json.at("/messages/0/messageKey").asText());
        verify(discovery, never()).discover(any(), any());
    }

    private static final class MutableClock extends Clock {

        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        void set(Instant instant) {
            this.instant = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }

    }

}
