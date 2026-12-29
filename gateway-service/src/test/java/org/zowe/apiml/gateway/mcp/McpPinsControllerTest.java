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
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.zowe.apiml.mcp.McpServiceMetadata;
import org.zowe.apiml.message.yaml.YamlMessageService;
import org.zowe.apiml.security.common.token.X509AuthenticationToken;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Admin endpoint of the pins of the MCP tool definitions (decision H2 of #5108): the list with
 * the statuses of the pins, approving a hash that matches the current definition, the 409 of a
 * hash mismatch and of the pinning off, the 404 of an unknown service or tool, the 403 of a
 * certificate-only caller and the INFO audit line of every change.
 */
class McpPinsControllerTest {

    private static final String SERVICE_ID = "mcpservice";
    private static final String TOOL = "weather";
    private static final String OTHER_TOOL = "admin";
    private static final String USER_ID = "USER1";
    private static final String INSTANCE_ID = "localhost:gateway:10010";
    private static final String OTHER_HASH = "0".repeat(64);
    private static final String PINS_URL = McpPinsController.MCP_PINS_URL;
    private static final String APPROVE_URL = PINS_URL + "/" + SERVICE_ID + "/" + TOOL + "/approve";
    private static final String REMOVE_URL = PINS_URL + "/" + SERVICE_ID + "/" + TOOL;
    private static final String UNKNOWN_TOOL_URL = PINS_URL + "/" + SERVICE_ID + "/unknown";
    private static final String UNKNOWN_TOOL_APPROVE_URL = UNKNOWN_TOOL_URL + "/approve";
    private static final String UNKNOWN_SERVICE_URL = PINS_URL + "/unknown/" + TOOL;
    private static final String UNKNOWN_SERVICE_APPROVE_URL = UNKNOWN_SERVICE_URL + "/approve";

    private static final String PIN_APPROVED_NUMBER = "ZWEAG745";
    private static final String PIN_REMOVED_NUMBER = "ZWEAG746";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final McpToolRegistry registry = new McpToolRegistry(objectMapper);
    private final YamlMessageService messageService = new YamlMessageService("/gateway-log-messages.yml");
    private final List<Path> filesToDelete = new ArrayList<>();

    private ReactiveDiscoveryClient discoveryClient;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        discoveryClient = mock(ReactiveDiscoveryClient.class);
        lenient().when(discoveryClient.getInstances(anyString())).thenReturn(Flux.empty());
        when(discoveryClient.getInstances(SERVICE_ID)).thenReturn(Flux.just(instance(SERVICE_ID, true)));
        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(McpPinsController.class)).addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(McpPinsController.class)).detachAppender(logs);
        for (Path file : filesToDelete) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                // the temporary pin files are removed on a best effort basis
            }
        }
    }

    private static ServiceInstance instance(String serviceId, boolean mcpEnabled) {
        Map<String, String> metadata = new HashMap<>();
        if (mcpEnabled) {
            metadata.put(McpServiceMetadata.MCP_ENABLED, "true");
        }
        return new DefaultServiceInstance("instance-1", serviceId, "localhost", 1234, true, metadata);
    }

    private McpPinsController controller(McpPinningProperties properties) {
        return new McpPinsController(discoveryClient, pinning(properties), messageService, INSTANCE_ID);
    }

    private McpToolPinning pinning(McpPinningProperties properties) {
        return new McpToolPinning(properties, registry, objectMapper, messageService);
    }

    private McpPinsController controller() {
        return controller(new McpPinningProperties("enforce", null, false));
    }

    private String pinFile(String content) {
        try {
            Path file = Files.createTempFile("mcp-pins", ".json");
            Files.writeString(file, content);
            filesToDelete.add(file);
            return file.toString();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private void recordTools() {
        try {
            registry.recordPage(SERVICE_ID, null, objectMapper.readTree("{\"tools\":["
                + "{\"name\":\"" + TOOL + "\",\"title\":\"Weather\",\"description\":\"Forecast\","
                + "\"inputSchema\":{\"type\":\"object\"}},"
                + "{\"name\":\"" + OTHER_TOOL + "\",\"title\":\"Administration\",\"description\":\"Administration tool\","
                + "\"inputSchema\":{\"type\":\"object\"}}]}"));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String hash(String tool) {
        McpTool recorded = registry.getTools(SERVICE_ID).get(tool);
        assertNotNull(recorded, "the tool must be recorded");
        return recorded.definitionHash();
    }

    private JsonNode toolsOf(String... names) {
        StringBuilder json = new StringBuilder("{\"tools\":[");
        for (int i = 0; i < names.length; i++) {
            if (i > 0) {
                json.append(',');
            }
            json.append("{\"name\":\"").append(names[i]).append("\",\"inputSchema\":{\"type\":\"object\"}}");
        }
        try {
            return objectMapper.readTree(json.append("]}").toString());
        } catch (Exception e) {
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

    private WebTestClient client(McpPinsController controller, Authentication authentication) {
        return WebTestClient.bindToController(controller)
            .webFilter((exchange, chain) -> chain.filter(exchange)
                .contextWrite(ReactiveSecurityContextHolder.withAuthentication(authentication)))
            .build();
    }

    private JsonNode body(byte[] body) {
        assertNotNull(body);
        try {
            return objectMapper.readTree(body);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private JsonNode get(McpPinsController controller, Authentication authentication, String url, int status) {
        byte[] body = client(controller, authentication)
            .get().uri(url)
            .exchange()
            .expectStatus().isEqualTo(status)
            .expectHeader().contentType(MediaType.APPLICATION_JSON)
            .expectBody(byte[].class)
            .returnResult().getResponseBody();
        return body(body);
    }

    private JsonNode post(McpPinsController controller, Authentication authentication, String url, String json,
                          int status) {
        WebTestClient.RequestHeadersSpec<?> request = client(controller, authentication)
            .post().uri(url)
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(json);
        byte[] body = request.exchange()
            .expectStatus().isEqualTo(status)
            .expectHeader().contentType(MediaType.APPLICATION_JSON)
            .expectBody(byte[].class)
            .returnResult().getResponseBody();
        return body(body);
    }

    private JsonNode delete(McpPinsController controller, Authentication authentication, String url, int status) {
        byte[] body = client(controller, authentication)
            .delete().uri(url)
            .exchange()
            .expectStatus().isEqualTo(status)
            .expectHeader().contentType(MediaType.APPLICATION_JSON)
            .expectBody(byte[].class)
            .returnResult().getResponseBody();
        return body(body);
    }

    private static String approveBody(String hash) {
        return "{\"definitionSha256\":\"" + hash + "\"}";
    }

    private List<String> infoLogs() {
        return logs.list.stream()
            .filter(event -> event.getLevel() == Level.INFO)
            .map(ILoggingEvent::getFormattedMessage)
            .toList();
    }

    private List<String> errorLogs() {
        return logs.list.stream()
            .filter(event -> event.getLevel() == Level.ERROR)
            .map(ILoggingEvent::getFormattedMessage)
            .toList();
    }

    @Test
    void givenPinningOff_whenGetPins_thenModeOffAndEmptyList() {
        recordTools();

        JsonNode json = get(controller(new McpPinningProperties("off", null, true)), user(USER_ID), PINS_URL, 200);

        assertEquals("off", json.get("mode").asText());
        assertEquals(INSTANCE_ID, json.get("instanceId").asText());
        assertTrue(json.get("pins").isArray(), json.toString());
        assertEquals(0, json.get("pins").size());
        assertEquals(List.of(), infoLogs());
    }

    @Test
    void givenPinnedChangedAndUnpinnedTools_whenGetPins_thenReturnStatusesAndHashes() {
        recordTools();
        String pins = pinFile("{\"" + SERVICE_ID + "\": {\"" + TOOL + "\": \"" + hash(TOOL) + "\", \""
            + OTHER_TOOL + "\": \"" + OTHER_HASH + "\", \"gone\": \"" + OTHER_HASH + "\"}}");
        registry.recordPage("otherservice", null, toolsOf("lonely"));

        JsonNode json = get(controller(new McpPinningProperties("enforce", pins, false)), user(USER_ID), PINS_URL, 200);

        assertEquals("enforce", json.get("mode").asText());
        assertEquals(INSTANCE_ID, json.get("instanceId").asText());
        JsonNode entries = json.get("pins");
        assertEquals(4, entries.size(), json.toString());
        assertEquals(OTHER_TOOL, entries.get(0).get("tool").asText());
        assertEquals(SERVICE_ID, entries.get(0).get("serviceId").asText());
        assertEquals("changed", entries.get(0).get("status").asText());
        assertEquals(OTHER_HASH, entries.get(0).get("pinnedSha256").asText());
        assertEquals(hash(OTHER_TOOL), entries.get(0).get("currentSha256").asText());
        assertEquals("gone", entries.get(1).get("tool").asText());
        assertEquals("changed", entries.get(1).get("status").asText());
        assertTrue(entries.get(1).get("currentSha256").isNull(), json.toString());
        assertEquals(TOOL, entries.get(2).get("tool").asText());
        assertEquals("pinned", entries.get(2).get("status").asText());
        assertEquals(hash(TOOL), entries.get(2).get("pinnedSha256").asText());
        assertEquals(hash(TOOL), entries.get(2).get("currentSha256").asText());
        assertEquals("otherservice", entries.get(3).get("serviceId").asText());
        assertEquals("lonely", entries.get(3).get("tool").asText());
        assertEquals("unpinned", entries.get(3).get("status").asText());
        assertTrue(entries.get(3).get("pinnedSha256").isNull(), json.toString());
    }

    @Test
    void givenCertificateCaller_whenGetPins_thenListIsReturned() {
        recordTools();

        JsonNode json = get(controller(), certificate(), PINS_URL, 200);

        assertEquals("enforce", json.get("mode").asText());
        assertEquals(2, json.get("pins").size());
    }

    @Test
    void givenChangedTool_whenApproveCurrentHash_thenPinIsSetAndAuditLineIsWritten() {
        recordTools();
        String pins = pinFile("{\"" + SERVICE_ID + "\": {\"" + TOOL + "\": \"" + OTHER_HASH + "\"}}");
        McpPinsController controller = controller(new McpPinningProperties("enforce", pins, false));

        JsonNode json = post(controller, user(USER_ID), APPROVE_URL, approveBody(hash(TOOL)), 200);

        assertEquals(SERVICE_ID, json.get("serviceId").asText());
        assertEquals(TOOL, json.get("tool").asText());
        assertEquals(hash(TOOL), json.get("pinnedSha256").asText());
        assertEquals(hash(TOOL), json.get("currentSha256").asText());
        assertEquals("pinned", json.get("status").asText());
        assertTrue(json.get("persisted").asBoolean(), json.toString());
        List<String> audit = infoLogs();
        assertEquals(1, audit.size(), audit.toString());
        assertTrue(audit.get(0).contains(PIN_APPROVED_NUMBER), audit.toString());
        assertTrue(audit.get(0).contains(TOOL), audit.toString());
        assertTrue(audit.get(0).contains(SERVICE_ID), audit.toString());
        assertTrue(audit.get(0).contains(USER_ID), audit.toString());
        assertTrue(audit.get(0).contains(hash(TOOL)), audit.toString());
        assertTrue(audit.get(0).contains(OTHER_HASH), audit.toString());
    }

    @Test
    void givenChangedToolWithoutPinFile_whenApproveCurrentHash_thenPersistedIsFalse() {
        recordTools();

        JsonNode json = post(controller(), user(USER_ID), APPROVE_URL, approveBody(hash(TOOL)), 200);

        assertFalse(json.get("persisted").asBoolean(), json.toString());
        assertEquals("pinned", json.get("status").asText());
    }

    @Test
    void givenHashOfAnotherDefinition_whenApprove_thenReturn409WithMessage() {
        recordTools();

        JsonNode json = post(controller(), user(USER_ID), APPROVE_URL, approveBody(OTHER_HASH), 409);

        assertEquals("org.zowe.apiml.gateway.mcp.pinHashMismatch", json.at("/messages/0/messageKey").asText());
        assertEquals("ZWEAG742E", json.at("/messages/0/messageNumber").asText());
        assertTrue(json.at("/messages/0/messageContent").asText().contains(OTHER_HASH), json.toString());
        assertEquals(List.of(), infoLogs());
    }

    @Test
    void givenMissingHash_whenApprove_thenReturn409WithMessage() {
        recordTools();

        JsonNode json = post(controller(), user(USER_ID), APPROVE_URL, "{}", 409);

        assertEquals("org.zowe.apiml.gateway.mcp.pinHashMismatch", json.at("/messages/0/messageKey").asText());
        assertEquals(List.of(), infoLogs());
    }

    @Test
    void givenUnknownTool_whenApproveOrRemove_thenReturn404WithMessage() {
        recordTools();

        JsonNode approved = post(controller(), user(USER_ID), UNKNOWN_TOOL_APPROVE_URL, approveBody(hash(TOOL)), 404);
        assertEquals("org.zowe.apiml.gateway.mcp.toolNotFound", approved.at("/messages/0/messageKey").asText());
        assertEquals("ZWEAG741E", approved.at("/messages/0/messageNumber").asText());

        JsonNode removed = delete(controller(), user(USER_ID), UNKNOWN_TOOL_URL, 404);
        assertEquals("org.zowe.apiml.gateway.mcp.toolNotFound", removed.at("/messages/0/messageKey").asText());
        assertEquals(List.of(), infoLogs());
    }

    @Test
    void givenUnknownService_whenApproveOrRemove_thenReturn404WithMessage() {
        recordTools();

        JsonNode approved = post(controller(), user(USER_ID), UNKNOWN_SERVICE_APPROVE_URL, approveBody(hash(TOOL)), 404);
        assertEquals("org.zowe.apiml.gateway.mcp.serviceNotFound", approved.at("/messages/0/messageKey").asText());
        assertEquals("ZWEAG734E", approved.at("/messages/0/messageNumber").asText());

        JsonNode removed = delete(controller(), user(USER_ID), UNKNOWN_SERVICE_URL, 404);
        assertEquals("org.zowe.apiml.gateway.mcp.serviceNotFound", removed.at("/messages/0/messageKey").asText());
    }

    @Test
    void givenNonMcpService_whenApprove_thenReturn404WithMessage() {
        recordTools();
        when(discoveryClient.getInstances("ordinary")).thenReturn(Flux.just(instance("ordinary", false)));

        JsonNode json = post(controller(), user(USER_ID), PINS_URL + "/ordinary/" + TOOL + "/approve",
            approveBody(hash(TOOL)), 404);

        assertEquals("org.zowe.apiml.gateway.mcp.serviceNotFound", json.at("/messages/0/messageKey").asText());
    }

    @Test
    void givenPinningOff_whenApproveOrRemove_thenReturn409WithMessage() {
        recordTools();
        McpPinsController controller = controller(new McpPinningProperties("off", null, true));

        JsonNode approved = post(controller, user(USER_ID), APPROVE_URL, approveBody(hash(TOOL)), 409);
        assertEquals("org.zowe.apiml.gateway.mcp.pinningDisabled", approved.at("/messages/0/messageKey").asText());
        assertEquals("ZWEAG743E", approved.at("/messages/0/messageNumber").asText());

        JsonNode removed = delete(controller, user(USER_ID), REMOVE_URL, 409);
        assertEquals("org.zowe.apiml.gateway.mcp.pinningDisabled", removed.at("/messages/0/messageKey").asText());
        assertEquals(List.of(), infoLogs());
    }

    @Test
    void givenCertificateCallerWithoutUser_whenApproveOrRemove_thenReturn403AndChangeNothing() {
        recordTools();
        String pins = pinFile("{\"" + SERVICE_ID + "\": {\"" + TOOL + "\": \"" + OTHER_HASH + "\"}}");
        McpPinsController controller = controller(new McpPinningProperties("enforce", pins, false));

        JsonNode approved = post(controller, certificate(), APPROVE_URL, approveBody(hash(TOOL)), 403);
        assertEquals("org.zowe.apiml.gateway.mcp.pinsUserRequired", approved.at("/messages/0/messageKey").asText());
        assertEquals("ZWEAG744E", approved.at("/messages/0/messageNumber").asText());

        JsonNode removed = delete(controller, certificate(), REMOVE_URL, 403);
        assertEquals("org.zowe.apiml.gateway.mcp.pinsUserRequired", removed.at("/messages/0/messageKey").asText());
        JsonNode listed = get(controller, user(USER_ID), PINS_URL, 200);
        assertEquals("unpinned", listed.at("/pins/0/status").asText());
        assertEquals("changed", listed.at("/pins/1/status").asText());
        assertEquals(List.of(), infoLogs());
    }

    @Test
    void givenPinnedTool_whenRemove_thenPinIsRemovedAndAuditLineIsWritten() {
        recordTools();
        String pins = pinFile("{\"" + SERVICE_ID + "\": {\"" + TOOL + "\": \"" + hash(TOOL) + "\"}}");
        McpPinsController controller = controller(new McpPinningProperties("enforce", pins, false));

        JsonNode json = delete(controller, user(USER_ID), REMOVE_URL, 200);

        assertEquals(SERVICE_ID, json.get("serviceId").asText());
        assertEquals(TOOL, json.get("tool").asText());
        assertTrue(json.get("pinnedSha256").isNull(), json.toString());
        assertEquals(hash(TOOL), json.get("currentSha256").asText());
        assertEquals("unpinned", json.get("status").asText());
        assertTrue(json.get("persisted").asBoolean(), json.toString());
        List<String> audit = infoLogs();
        assertEquals(1, audit.size(), audit.toString());
        assertTrue(audit.get(0).contains(PIN_REMOVED_NUMBER), audit.toString());
        assertTrue(audit.get(0).contains(TOOL), audit.toString());
        assertTrue(audit.get(0).contains(SERVICE_ID), audit.toString());
        assertTrue(audit.get(0).contains(USER_ID), audit.toString());
        assertTrue(audit.get(0).contains(hash(TOOL)), audit.toString());
        JsonNode listed = get(controller, user(USER_ID), PINS_URL, 200);
        assertEquals("unpinned", listed.at("/pins/0/status").asText());
        assertTrue(listed.at("/pins/0/pinnedSha256").isNull(), listed.toString());
    }

}
