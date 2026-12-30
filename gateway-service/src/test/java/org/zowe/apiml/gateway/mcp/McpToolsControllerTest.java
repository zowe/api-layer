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
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.ReactiveDiscoveryClient;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.zowe.apiml.mcp.McpServiceMetadata;
import org.zowe.apiml.message.yaml.YamlMessageService;
import org.zowe.apiml.security.common.auth.saf.SafResourceAccessVerifying;
import org.zowe.apiml.security.common.token.X509AuthenticationToken;
import reactor.core.publisher.Flux;

import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class McpToolsControllerTest {

    private static final String SERVICE_ID = "mcpservice";
    private static final String MCP_PATH = "/mcpservice/api/v1/mcp";
    private static final String USER_ID = "USER1";
    private static final String TOOLS_URL = McpToolsController.MCP_SERVICES_URL + "/" + SERVICE_ID + "/tools";
    private static final String UNKNOWN_URL = McpToolsController.MCP_SERVICES_URL + "/unknown/tools";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final McpToolRegistry registry = new McpToolRegistry(objectMapper);

    private ReactiveDiscoveryClient discoveryClient;
    private SafResourceAccessVerifying saf;
    private YamlMessageService messageService;
    private final List<java.nio.file.Path> filesToDelete = new java.util.ArrayList<>();

    @BeforeEach
    void setUp() {
        discoveryClient = mock(ReactiveDiscoveryClient.class);
        saf = mock(SafResourceAccessVerifying.class);
        messageService = new YamlMessageService("/gateway-log-messages.yml");
        lenient().when(discoveryClient.getInstances(anyString())).thenReturn(Flux.empty());
    }

    @org.junit.jupiter.api.AfterEach
    void tearDown() {
        for (java.nio.file.Path file : filesToDelete) {
            try {
                java.nio.file.Files.deleteIfExists(file);
            } catch (java.io.IOException e) {
                // the temporary pin file is removed on a best effort basis
            }
        }
    }

    private McpToolsController controller(boolean authorizationEnabled) {
        return controller(authorizationEnabled, McpPinningProperties.defaults());
    }

    private McpToolsController controller(boolean authorizationEnabled, McpPinningProperties pinningProperties) {
        return controller(authorizationEnabled, pinningProperties,
            McpPolicyTestSupport.disabled(messageService));
    }

    private McpToolsController controller(
        boolean authorizationEnabled,
        McpPinningProperties pinningProperties,
        McpPolicyEnforcement policy
    ) {
        return new McpToolsController(
            discoveryClient,
            registry,
            objectMapper,
            new McpAuthorizer(saf, "ZOWE", "APIML."),
            new McpAuthorizationProperties(authorizationEnabled),
            new McpToolPinning(pinningProperties, registry, objectMapper, messageService),
            policy,
            messageService
        );
    }

    private McpPolicyEnforcement policy(String content) {
        String file = pinFile(content);
        return new McpPolicyEnforcement(new McpPolicyEngine(new McpPolicyProperties(true, file), messageService),
            messageService, new McpAuditLog(McpAuditProperties.defaults()));
    }

    private String pinFile(String content) {
        try {
            java.nio.file.Path file = java.nio.file.Files.createTempFile("mcp-pins", ".json");
            java.nio.file.Files.writeString(file, content);
            filesToDelete.add(file);
            return file.toString();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Authentication user(String userId) {
        return UsernamePasswordAuthenticationToken.authenticated(userId, null, List.of());
    }

    private static Authentication certificate() {
        X509AuthenticationToken authentication = new X509AuthenticationToken(
            List.<GrantedAuthority>of(new SimpleGrantedAuthority("TRUSTED_CERTIFICATE")),
            new X509Certificate[0]
        );
        authentication.setAuthenticated(true);
        return authentication;
    }

    private static ServiceInstance instance(String serviceId, Map<String, String> metadata) {
        return new DefaultServiceInstance("instance-1", serviceId, "localhost", 1234, true, metadata);
    }

    private void givenService(String serviceId, Map<String, String> metadata) {
        when(discoveryClient.getInstances(serviceId)).thenReturn(Flux.just(instance(serviceId, metadata)));
    }

    private void givenMcpService(Map<String, String> extraMetadata) {
        Map<String, String> metadata = new HashMap<>();
        metadata.put(McpServiceMetadata.MCP_ENABLED, "true");
        metadata.putAll(extraMetadata);
        givenService(SERVICE_ID, metadata);
    }

    private void recordWeatherAndAdmin() {
        try {
            registry.recordPage(SERVICE_ID, null, objectMapper.readTree("{\"tools\":["
                + "{\"name\":\"weather\",\"title\":\"Weather\",\"description\":\"Forecast\","
                + "\"inputSchema\":{\"type\":\"object\",\"properties\":{\"city\":{\"type\":\"string\"}}}},"
                + "{\"name\":\"admin\",\"title\":\"Administration\",\"description\":\"Administration tool\","
                + "\"inputSchema\":{\"type\":\"object\"}}]}"));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private WebTestClient client(McpToolsController controller, Authentication authentication) {
        return WebTestClient.bindToController(controller)
            .webFilter((exchange, chain) -> chain.filter(exchange)
                .contextWrite(ReactiveSecurityContextHolder.withAuthentication(authentication)))
            .build();
    }

    private JsonNode getJson(McpToolsController controller, Authentication authentication, String url, int status) {
        byte[] body = client(controller, authentication)
            .get().uri(url)
            .exchange()
            .expectStatus().isEqualTo(status)
            .expectHeader().contentType(MediaType.APPLICATION_JSON)
            .expectBody(byte[].class)
            .returnResult().getResponseBody();
        assertNotNull(body);
        try {
            return objectMapper.readTree(body);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void givenMcpServiceWithTools_whenGetTools_thenReturnJsonWithSchemas() {
        givenMcpService(Map.of(McpServiceMetadata.MCP_PATH, MCP_PATH));
        recordWeatherAndAdmin();

        JsonNode json = getJson(controller(false), user(USER_ID), TOOLS_URL, 200);

        assertEquals(SERVICE_ID, json.get("serviceId").asText());
        assertEquals(MCP_PATH, json.get("mcpPath").asText());
        assertEquals(McpToolsController.SOURCE_GATEWAY_REGISTRY, json.get("source").asText());
        JsonNode tools = json.get("tools");
        assertTrue(tools.isArray(), json.toString());
        assertEquals(2, tools.size());

        JsonNode weather = tools.get(0);
        assertEquals("weather", weather.get("name").asText());
        assertEquals("Weather", weather.get("title").asText());
        assertEquals("Forecast", weather.get("description").asText());
        assertNotNull(weather.get("inputSchema"), json.toString());
        assertEquals("object", weather.get("inputSchema").path("type").asText(), json.toString());
        assertEquals("string", weather.get("inputSchema").at("/properties/city/type").asText());
        assertTrue(weather.get("inputSchemaSha256").asText().matches("[0-9a-f]{64}"), weather.toString());
        assertNull(weather.get("inputSchemaHash"));
        assertTrue(weather.get("definitionSha256").asText().matches("[0-9a-f]{64}"), weather.toString());
        assertNotEquals(weather.get("inputSchemaSha256").asText(), weather.get("definitionSha256").asText());
        assertEquals("off", weather.get("pinStatus").asText(), weather.toString());
        assertNotNull(Instant.parse(weather.get("lastSeen").asText()));
        assertEquals("admin", tools.get(1).get("name").asText());

        verifyNoInteractions(saf);
    }

    @Test
    void givenMcpServiceWithoutPathAndNoTools_whenGetTools_thenReturnEmptyToolsAndNullPath() {
        givenMcpService(Map.of());

        JsonNode json = getJson(controller(false), user(USER_ID), TOOLS_URL, 200);

        assertEquals(SERVICE_ID, json.get("serviceId").asText());
        assertTrue(json.get("mcpPath").isNull(), json.toString());
        assertTrue(json.get("tools").isArray());
        assertEquals(0, json.get("tools").size());
        verifyNoInteractions(saf);
    }

    @Test
    void givenUnknownService_whenGetTools_thenReturn404ApiMessage() {
        JsonNode json = getJson(controller(false), user(USER_ID), UNKNOWN_URL, 404);

        assertEquals("org.zowe.apiml.gateway.mcp.serviceNotFound", json.at("/messages/0/messageKey").asText());
        assertEquals("ZWEAG734E", json.at("/messages/0/messageNumber").asText());
        assertTrue(json.at("/messages/0/messageContent").asText().contains("unknown"), json.toString());
        verifyNoInteractions(saf);
    }

    @Test
    void givenNonMcpService_whenGetTools_thenReturn404ApiMessage() {
        givenService(SERVICE_ID, new HashMap<>(Map.of("apiml.service.title", "Not MCP")));

        JsonNode json = getJson(controller(false), user(USER_ID), TOOLS_URL, 404);

        assertEquals("org.zowe.apiml.gateway.mcp.serviceNotFound", json.at("/messages/0/messageKey").asText());
        verifyNoInteractions(saf);
    }

    @Test
    void givenSwitchOff_whenGetTools_thenReturnUnfilteredToolsWithoutSafCalls() {
        givenMcpService(Map.of());
        recordWeatherAndAdmin();

        JsonNode json = getJson(controller(false), user(USER_ID), TOOLS_URL, 200);

        assertEquals(2, json.get("tools").size());
        verifyNoInteractions(saf);
    }

    @Test
    void givenSwitchOn_whenGetTools_thenEachToolIsAuthorizedOnceAndDeniedToolIsOmitted() {
        givenMcpService(Map.of());
        recordWeatherAndAdmin();
        when(saf.hasSafResourceAccess(matchesAuthentication(USER_ID), eq("ZOWE"), eq("APIML.MCP.MCPSERVICE.WEATHER"), eq("READ")))
            .thenReturn(true);
        when(saf.hasSafResourceAccess(matchesAuthentication(USER_ID), eq("ZOWE"), eq("APIML.MCP.MCPSERVICE.ADMIN"), eq("READ")))
            .thenReturn(false);

        JsonNode json = getJson(controller(true), user(USER_ID), TOOLS_URL, 200);

        assertEquals(1, json.get("tools").size(), json.toString());
        assertEquals("weather", json.at("/tools/0/name").asText());

        ArgumentCaptor<Authentication> authentication = ArgumentCaptor.forClass(Authentication.class);
        verify(saf, times(2)).hasSafResourceAccess(authentication.capture(), eq("ZOWE"), anyString(), eq("READ"));
        verify(saf).hasSafResourceAccess(org.mockito.ArgumentMatchers.any(), eq("ZOWE"), eq("APIML.MCP.MCPSERVICE.WEATHER"), eq("READ"));
        verify(saf).hasSafResourceAccess(org.mockito.ArgumentMatchers.any(), eq("ZOWE"), eq("APIML.MCP.MCPSERVICE.ADMIN"), eq("READ"));
        verifyNoMoreInteractions(saf);
        authentication.getAllValues().forEach(auth -> assertEquals(USER_ID, auth.getName()));
    }

    @Test
    void givenSwitchOnAndSafException_whenGetTools_thenOmitFailingTool() {
        givenMcpService(Map.of());
        recordWeatherAndAdmin();
        when(saf.hasSafResourceAccess(org.mockito.ArgumentMatchers.any(), eq("ZOWE"), eq("APIML.MCP.MCPSERVICE.WEATHER"), eq("READ")))
            .thenReturn(true);
        when(saf.hasSafResourceAccess(org.mockito.ArgumentMatchers.any(), eq("ZOWE"), eq("APIML.MCP.MCPSERVICE.ADMIN"), eq("READ")))
            .thenThrow(new RuntimeException("SAF failure"));

        JsonNode json = getJson(controller(true), user(USER_ID), TOOLS_URL, 200);

        assertEquals(1, json.get("tools").size(), json.toString());
        assertEquals("weather", json.at("/tools/0/name").asText());
        verify(saf, times(2)).hasSafResourceAccess(
            org.mockito.ArgumentMatchers.any(), eq("ZOWE"), anyString(), eq("READ"));
    }

    @Test
    void givenSwitchOnAndCertificateCallerWithoutUser_whenGetTools_thenReturnUnfilteredToolsWithoutSafCalls() {
        givenMcpService(Map.of());
        recordWeatherAndAdmin();

        JsonNode json = getJson(controller(true), certificate(), TOOLS_URL, 200);

        assertEquals(2, json.get("tools").size());
        verifyNoInteractions(saf);
    }

    @Test
    void givenSwitchOnAndCallerWithoutUserNorCertificate_whenGetTools_thenOmitAllToolsWithoutSafCalls() {
        givenMcpService(Map.of());
        recordWeatherAndAdmin();
        Authentication caller = new UsernamePasswordAuthenticationToken(null, null, List.of());

        JsonNode json = getJson(controller(true), caller, TOOLS_URL, 200);

        assertEquals(0, json.get("tools").size(), json.toString());
        verifyNoInteractions(saf);
    }

    @Test
    void givenSwitchOnAndEmptyRegistry_whenGetTools_thenReturnEmptyToolsWithoutSafCalls() {
        givenMcpService(Map.of());

        JsonNode json = getJson(controller(true), user(USER_ID), TOOLS_URL, 200);

        assertEquals(0, json.get("tools").size());
        verifyNoInteractions(saf);
    }

    @Test
    void givenPinningEnforcedAndTrustOnFirstUseOff_whenGetTools_thenToolsAreUnpinned() {
        givenMcpService(Map.of());
        recordWeatherAndAdmin();

        JsonNode json = getJson(controller(false, new McpPinningProperties("enforce", null, false)),
            user(USER_ID), TOOLS_URL, 200);

        assertEquals(2, json.get("tools").size(), json.toString());
        assertEquals("unpinned", json.at("/tools/0/pinStatus").asText(), json.toString());
        assertEquals("unpinned", json.at("/tools/1/pinStatus").asText(), json.toString());
        verifyNoInteractions(saf);
    }

    @Test
    void givenPinningWithTrustOnFirstUse_whenGetTools_thenFirstSightPinsTheTool() {
        givenMcpService(Map.of());
        recordWeatherAndAdmin();

        JsonNode json = getJson(controller(false, new McpPinningProperties("warn", null, true)),
            user(USER_ID), TOOLS_URL, 200);

        assertEquals("pinned", json.at("/tools/0/pinStatus").asText(), json.toString());
        assertEquals("pinned", json.at("/tools/1/pinStatus").asText(), json.toString());
        assertEquals(registry.getTools(SERVICE_ID).get("weather").definitionHash(),
            json.at("/tools/0/definitionSha256").asText());
    }

    @Test
    void givenPinFileWithMatchingAndChangedPin_whenGetTools_thenReportPinnedAndChanged() {
        givenMcpService(Map.of());
        recordWeatherAndAdmin();
        String weatherHash = registry.getTools(SERVICE_ID).get("weather").definitionHash();
        String pins = pinFile("{\"" + SERVICE_ID + "\": {\"weather\": \"" + weatherHash
            + "\", \"admin\": \"" + "0".repeat(64) + "\"}}");

        JsonNode json = getJson(controller(false, new McpPinningProperties("enforce", pins, true)),
            user(USER_ID), TOOLS_URL, 200);

        assertEquals(2, json.get("tools").size(), json.toString());
        assertEquals("pinned", json.at("/tools/0/pinStatus").asText(), json.toString());
        assertEquals("changed", json.at("/tools/1/pinStatus").asText(), json.toString());
        assertEquals(weatherHash, json.at("/tools/0/definitionSha256").asText());
        verifyNoInteractions(saf);
    }

    private static Authentication matchesAuthentication(String userId) {
        return org.mockito.ArgumentMatchers.argThat(auth -> (auth != null) && userId.equals(auth.getName()));
    }

    private static final String POLICY = """
        version: 1
        defaultEffect: allow
        rules:
          - id: deny-admin
            effect: deny
            match:
              service: mcpservice
              tool: admin
          - id: deny-weather-heavy
            effect: deny
            match:
              tool: weather
            when:
              - pointer: /heavy
                equals: "true"
        """;

    @Test
    void givenPolicyDeniesToolUnconditionally_whenGetTools_thenTheDeniedToolIsOmitted() {
        givenMcpService(Map.of());
        recordWeatherAndAdmin();

        JsonNode json = getJson(controller(false, McpPinningProperties.defaults(), policy(POLICY)),
            user(USER_ID), TOOLS_URL, 200);

        assertEquals(1, json.get("tools").size(), json.toString());
        assertEquals("weather", json.at("/tools/0/name").asText(),
            "the conditionally denied weather stays listed, the unconditionally denied admin is omitted");
        verifyNoInteractions(saf);
    }

    @Test
    void givenPolicyDeniesToolUnconditionally_whenCertificateCallerReadsTheCatalog_thenTheDeniedToolIsOmitted() {
        givenMcpService(Map.of());
        recordWeatherAndAdmin();

        JsonNode json = getJson(controller(true, McpPinningProperties.defaults(), policy(POLICY)),
            certificate(), TOOLS_URL, 200);

        assertEquals(1, json.get("tools").size(), json.toString());
        assertEquals("weather", json.at("/tools/0/name").asText());
        verifyNoInteractions(saf);
    }

    @Test
    void givenPolicyAllowsEveryTool_whenGetTools_thenEveryToolIsReturned() {
        givenMcpService(Map.of());
        recordWeatherAndAdmin();
        String policy = """
            version: 1
            defaultEffect: allow
            rules:
              - id: deny-other
                effect: deny
                match:
                  tool: other
            """;

        JsonNode json = getJson(controller(false, McpPinningProperties.defaults(), policy(policy)),
            user(USER_ID), TOOLS_URL, 200);

        assertEquals(2, json.get("tools").size(), json.toString());
        verifyNoInteractions(saf);
    }

}
