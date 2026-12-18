/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.controllers.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.zowe.apiml.apicatalog.mcp.McpToolsService;
import org.zowe.apiml.apicatalog.model.McpCatalogTool;
import org.zowe.apiml.apicatalog.model.McpServiceToolsResponse;
import org.zowe.apiml.message.api.ApiMessageView;
import org.zowe.apiml.message.yaml.YamlMessageService;
import reactor.core.publisher.Mono;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class McpServicesControllerTest {

    private static final String MICROSERVICE_URL = "/apicatalog/mcp/services/mcpservice/tools";
    private static final String MODULITH_URL = "/apicatalog/api/v1/mcp/services/mcpservice/tools";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private McpToolsService toolsService;
    private WebTestClient client;

    @BeforeEach
    void setUp() {
        toolsService = mock(McpToolsService.class);
        client = WebTestClient.bindToController(new McpServicesControllerMicroservice(toolsService)).build();
    }

    private JsonNode getJson(String url, int expectedStatus) {
        byte[] body = client.get().uri(url)
            .header(HttpHeaders.AUTHORIZATION, "Bearer caller-token")
            .exchange()
            .expectStatus().isEqualTo(expectedStatus)
            .expectHeader().contentType(MediaType.APPLICATION_JSON)
            .expectBody(byte[].class)
            .returnResult().getResponseBody();
        try {
            return objectMapper.readTree(body);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private JsonNode givenResponse(McpServiceToolsResponse response) {
        when(toolsService.getServiceTools(eq("mcpservice"), any()))
            .thenReturn(Mono.just(ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body((Object) response)));
        return getJson(MICROSERVICE_URL, 200);
    }

    private static McpCatalogTool tool(String name) {
        return new McpCatalogTool(name, "Weather", "Forecast", java.util.Map.of("type", "object"));
    }

    @Test
    void givenCatalogDiscoverySource_whenGetTools_thenReturnsCatalogDiscoveryPayload() throws Exception {
        JsonNode json = givenResponse(new McpServiceToolsResponse(
            "mcpservice", McpServiceToolsResponse.SOURCE_CATALOG_DISCOVERY, "ZWEUSER",
            "2026-12-18T10:00:00Z", null, List.of(tool("weather"))));

        assertEquals("mcpservice", json.get("serviceId").asText());
        assertEquals("catalog-discovery", json.get("source").asText());
        assertEquals("ZWEUSER", json.get("discoveredAs").asText());
        assertEquals("2026-12-18T10:00:00Z", json.get("lastRefresh").asText());
        assertTrue(json.get("error").isNull());
        assertEquals(1, json.get("tools").size());
        JsonNode tool = json.get("tools").get(0);
        assertEquals("weather", tool.get("name").asText());
        assertEquals("Weather", tool.get("title").asText());
        assertEquals("Forecast", tool.get("description").asText());
        assertEquals("object", tool.get("inputSchema").path("type").asText());
    }

    @Test
    void givenGatewayRegistrySource_whenGetTools_thenReturnsGatewayRegistryPayload() throws Exception {
        JsonNode json = givenResponse(new McpServiceToolsResponse(
            "mcpservice", McpServiceToolsResponse.SOURCE_GATEWAY_REGISTRY, null, null, null, List.of(tool("weather"))));

        assertEquals("gateway-registry", json.get("source").asText());
        assertTrue(json.get("discoveredAs").isNull());
        assertTrue(json.get("lastRefresh").isNull());
        assertTrue(json.get("error").isNull());
        assertEquals("weather", json.at("/tools/0/name").asText());
    }

    @Test
    void givenUnavailableSource_whenGetTools_thenReturnsUnavailableWithReason() {
        JsonNode json = givenResponse(new McpServiceToolsResponse(
            "mcpservice", McpServiceToolsResponse.SOURCE_UNAVAILABLE, null, null,
            McpToolsService.UNAVAILABLE_REASON, List.of()));

        assertEquals("unavailable", json.get("source").asText());
        assertEquals(McpToolsService.UNAVAILABLE_REASON, json.get("error").asText());
        assertEquals(0, json.get("tools").size());
    }

    @Test
    void givenUnknownOrNonMcpService_whenGetTools_thenReturns404ApiMessage() {
        ApiMessageView message = new YamlMessageService("/apicatalog-log-messages.yml")
            .createMessage(McpToolsService.SERVICE_NOT_FOUND_KEY, "unknown").mapToView();
        when(toolsService.getServiceTools(eq("unknown"), any()))
            .thenReturn(Mono.just(ResponseEntity.status(HttpStatus.NOT_FOUND)
                .contentType(MediaType.APPLICATION_JSON).body(message)));

        JsonNode json = getJson("/apicatalog/mcp/services/unknown/tools", 404);

        assertEquals(McpToolsService.SERVICE_NOT_FOUND_KEY, json.at("/messages/0/messageKey").asText());
    }

    @Test
    void givenCatalogRequest_whenGetTools_thenForwardsCallerHeadersToService() {
        givenResponse(new McpServiceToolsResponse(
            "mcpservice", McpServiceToolsResponse.SOURCE_GATEWAY_REGISTRY, null, null, null, List.of()));

        ArgumentCaptor<HttpHeaders> headers = ArgumentCaptor.forClass(HttpHeaders.class);
        verify(toolsService).getServiceTools(eq("mcpservice"), headers.capture());
        assertEquals("Bearer caller-token", headers.getValue().getFirst(HttpHeaders.AUTHORIZATION));
    }

    @Test
    void givenModulithDeployment_whenGetTools_thenEndpointIsUnderApiV1() {
        WebTestClient modulithClient = WebTestClient.bindToController(
            new McpServicesControllerModulith(toolsService)).build();
        when(toolsService.getServiceTools(eq("mcpservice"), any()))
            .thenReturn(Mono.just(ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON)
                .body((Object) new McpServiceToolsResponse("mcpservice",
                    McpServiceToolsResponse.SOURCE_GATEWAY_REGISTRY, null, null, null, List.of()))));

        modulithClient.get().uri(MODULITH_URL)
            .exchange()
            .expectStatus().isOk()
            .expectBody().jsonPath("source").isEqualTo("gateway-registry");
    }

}
