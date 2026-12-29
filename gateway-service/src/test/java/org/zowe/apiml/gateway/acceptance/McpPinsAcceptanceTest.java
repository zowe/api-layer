/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.acceptance;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import org.springframework.test.context.TestPropertySource;
import io.restassured.http.ContentType;
import io.restassured.path.json.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.zowe.apiml.auth.AuthenticationScheme;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.gateway.MockService;
import org.zowe.apiml.gateway.acceptance.common.AcceptanceTestWithMockServices;
import org.zowe.apiml.gateway.acceptance.common.MicroservicesAcceptanceTest;
import org.zowe.apiml.gateway.mcp.McpPinsController;
import org.zowe.apiml.mcp.McpServiceMetadata;
import org.zowe.apiml.security.common.util.JWTTestUtils;
import org.zowe.apiml.zaas.ZaasTokenResponse;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Acceptance test of the pins admin endpoint (decision H2 of #5108) with the pinning of the MCP
 * tool definitions enforced and the dummy SAF provider of the test {@code mock-saf.yml}: USER4 may
 * READ {@code APIML.MCP.PINS} and USER5 may UPDATE it. A changed tool of an MCP-enabled service is
 * hidden from {@code tools/list} and cannot be called until the admin approves its current
 * definition hash; removing the pin hides it again.
 */
@MicroservicesAcceptanceTest
@TestPropertySource(properties = {"apiml.features.mcp.enabled=true"})
class McpPinsAcceptanceTest extends AcceptanceTestWithMockServices {

    private static final String MCP_SERVICE_ID = "mcpservice";
    private static final String TOOL = "weather";
    private static final String OTHER_TOOL = "admin";
    private static final String USER_READ = "USER4";
    private static final String USER_UPDATE = "USER5";
    private static final String WRONG_HASH = "0".repeat(64);

    private static final String PINS_URL = "/gateway/api/v1/mcp/pins";
    private static final String APPROVE_URL = PINS_URL + "/" + MCP_SERVICE_ID + "/" + TOOL + "/approve";
    private static final String REMOVE_URL = PINS_URL + "/" + MCP_SERVICE_ID + "/" + TOOL;

    private static final String TOOLS_CALL_REQUEST =
        "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"%s\"}}";
    private static final String TOOLS_LIST_REQUEST = "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/list\"}";
    private static final String TOOLS_CALL_RESPONSE = "{\"jsonrpc\":\"2.0\",\"id\":3,"
        + "\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"sunny\"}]}}";
    private static final String TOOLS_LIST_RESPONSE = "{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"tools\":["
        + "{\"name\":\"weather\",\"title\":\"Weather\",\"description\":\"Forecast\","
        + "\"inputSchema\":{\"type\":\"object\"}},"
        + "{\"name\":\"admin\",\"title\":\"Administration\",\"description\":\"Administration tool\","
        + "\"inputSchema\":{\"type\":\"object\"}}],"
        + "\"nextCursor\":\"page-2\"}}";

    private static Path pinFile;

    static {
        try {
            pinFile = Files.createTempFile("mcp-pins-acceptance", ".json");
            Files.writeString(pinFile, "{\"" + MCP_SERVICE_ID + "\": {\"" + TOOL + "\": \"" + WRONG_HASH + "\"}}");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @DynamicPropertySource
    static void pinningProperties(DynamicPropertyRegistry registry) {
        registry.add("apiml.mcp.pinning.mode", () -> "enforce");
        registry.add("apiml.mcp.pinning.trustOnFirstUse", () -> "false");
        registry.add("apiml.mcp.pinning.file", () -> pinFile.toString());
    }

    @AfterAll
    void deletePinFile() throws IOException {
        Files.deleteIfExists(pinFile);
    }

    private static String token(String userId) {
        return "Bearer " + JWTTestUtils.createDummyJwtToken(userId, "APIML");
    }

    private MockService zaasFor(String userId) throws IOException {
        return mockService("zaas").scope(MockService.Scope.TEST)
            .addEndpoint("/zaas/api/v1/auth/query").responseCode(200)
                .contentType(MediaType.APPLICATION_JSON_VALUE).body("{\"userId\":\"" + userId + "\"}")
            .and()
            // ZAAS acknowledges the protected resource it authenticated the call for
            .addEndpoint("/zaas/scheme/zoweJwt").responseProvider(exchange -> zoweJwtResponse(userId, exchange))
            .and().start();
    }

    private static MockService.Endpoint.Response zoweJwtResponse(String userId, HttpExchange exchange) {
        Headers responseHeaders = new Headers();
        String resource = exchange.getRequestHeaders().getFirst(ApimlConstants.HEADER_MCP_RESOURCE);
        if (resource != null) {
            responseHeaders.add(ApimlConstants.HEADER_MCP_RESOURCE, resource);
        }
        String body;
        try {
            body = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(
                ZaasTokenResponse.builder()
                    .cookieName("token_cookie").token("jwt").agentId("agent-1").userId(userId).build());
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        return MockService.Endpoint.Response.builder()
            .responseCode(200)
            .contentType(MediaType.APPLICATION_JSON_VALUE)
            .headers(responseHeaders)
            .body(body)
            .build();
    }

    private MockService mcpService() throws IOException {
        return mockService(MCP_SERVICE_ID).scope(MockService.Scope.TEST)
            .authenticationScheme(AuthenticationScheme.ZOWE_JWT)
            .additionalMetadata(Map.of(McpServiceMetadata.MCP_ENABLED, "true"))
            .addEndpoint("/mcpservice/tools").responseCode(200)
                .contentType(MediaType.APPLICATION_JSON_VALUE).body(TOOLS_LIST_RESPONSE)
            .and()
            .addEndpoint("/mcpservice/call").responseCode(200)
                .contentType(MediaType.APPLICATION_JSON_VALUE).body(TOOLS_CALL_RESPONSE)
            .and().start();
    }

    private String serviceUrl(String path) {
        return basePath + "/" + MCP_SERVICE_ID + "/api/v1/" + path;
    }

    private int toolCount(String userId) {
        String response = given()
            .header(HttpHeaders.AUTHORIZATION, token(userId))
            .contentType(ContentType.JSON)
            .body(TOOLS_LIST_REQUEST)
        .when()
            .post(serviceUrl("tools"))
        .then()
            .statusCode(200)
            .extract().asString();
        JsonPath path = JsonPath.from(response);
        return path.getList("result.tools").size();
    }

    @Test
    void givenChangedToolInEnforceMode_whenApproved_thenToolIsListedAndCallableAgain() throws IOException {
        zaasFor(USER_UPDATE);
        MockService service = mcpService();

        assertEquals(0, toolCount(USER_UPDATE), "the changed and the unpinned tool are hidden");

        String pins = given()
            .header(HttpHeaders.AUTHORIZATION, token(USER_UPDATE))
        .when()
            .get(basePath + PINS_URL)
        .then()
            .statusCode(200)
            .body("mode", is("enforce"))
            .body("instanceId", notNullValue())
            .body("pins.size()", is(2))
            .extract().asString();
        JsonPath path = JsonPath.from(pins);
        assertEquals("changed", path.getString("pins.find { it.tool == 'weather' }.status"), pins);
        assertEquals(WRONG_HASH, path.getString("pins.find { it.tool == 'weather' }.pinnedSha256"), pins);
        assertEquals("unpinned", path.getString("pins.find { it.tool == 'admin' }.status"), pins);
        String currentHash = path.getString("pins.find { it.tool == 'weather' }.currentSha256");
        assertTrue(currentHash.matches("[0-9a-f]{64}"), pins);

        given()
            .header(HttpHeaders.AUTHORIZATION, token(USER_UPDATE))
            .contentType(ContentType.JSON)
            .body("{\"definitionSha256\":\"" + currentHash + "\"}")
        .when()
            .post(basePath + APPROVE_URL)
        .then()
            .statusCode(200)
            .body("serviceId", is(MCP_SERVICE_ID))
            .body("tool", is(TOOL))
            .body("pinnedSha256", is(currentHash))
            .body("currentSha256", is(currentHash))
            .body("status", is("pinned"))
            .body("persisted", is(true));

        String tools = given()
            .header(HttpHeaders.AUTHORIZATION, token(USER_UPDATE))
            .contentType(ContentType.JSON)
            .body(TOOLS_LIST_REQUEST)
        .when()
            .post(serviceUrl("tools"))
        .then()
            .statusCode(200)
            .body("result.tools.size()", is(1))
            .body("result.tools[0].name", is(TOOL))
            .body("result.nextCursor", is("page-2"))
            .extract().asString();
        assertTrue(!tools.contains(OTHER_TOOL), tools);

        given()
            .header(HttpHeaders.AUTHORIZATION, token(USER_UPDATE))
            .contentType(ContentType.JSON)
            .body(String.format(TOOLS_CALL_REQUEST, TOOL))
        .when()
            .post(serviceUrl("call"))
        .then()
            .statusCode(200)
            .body("result.content[0].text", is("sunny"));
        assertEquals(3, service.getCounter(), "two tools/list and one tools/call reached the service");

        given()
            .header(HttpHeaders.AUTHORIZATION, token(USER_UPDATE))
            .contentType(ContentType.JSON)
            .body(String.format(TOOLS_CALL_REQUEST, OTHER_TOOL))
        .when()
            .post(serviceUrl("call"))
        .then()
            .statusCode(403)
            .body("jsonrpc", is("2.0"))
            .body("error.code", is(-32003))
            .body("error.message", is("tool definition is not pinned"))
            .body("id", is(3));
        assertEquals(3, service.getCounter(), "the denied call is not forwarded");

        given()
            .header(HttpHeaders.AUTHORIZATION, token(USER_UPDATE))
        .when()
            .delete(basePath + REMOVE_URL)
        .then()
            .statusCode(200)
            .body("serviceId", is(MCP_SERVICE_ID))
            .body("tool", is(TOOL))
            .body("status", is("unpinned"))
            .body("persisted", is(true));

        assertEquals(0, toolCount(USER_UPDATE), "the unpinned tool is hidden again");

        given()
            .header(HttpHeaders.AUTHORIZATION, token(USER_UPDATE))
            .contentType(ContentType.JSON)
            .body(String.format(TOOLS_CALL_REQUEST, TOOL))
        .when()
            .post(serviceUrl("call"))
        .then()
            .statusCode(403)
            .body("error.code", is(-32003))
            .body("error.message", is("tool definition is not pinned"));
        assertEquals(4, service.getCounter(), "the denied call is not forwarded");
    }

    @Test
    void givenReadOnlyUser_whenApproveOrRemove_thenReturn403() throws IOException {
        zaasFor(USER_READ);
        mcpService();

        given()
            .header(HttpHeaders.AUTHORIZATION, token(USER_READ))
        .when()
            .get(basePath + PINS_URL)
        .then()
            .statusCode(200);

        given()
            .header(HttpHeaders.AUTHORIZATION, token(USER_READ))
            .contentType(ContentType.JSON)
            .body("{\"definitionSha256\":\"" + WRONG_HASH + "\"}")
        .when()
            .post(basePath + APPROVE_URL)
        .then()
            .statusCode(403);

        given()
            .header(HttpHeaders.AUTHORIZATION, token(USER_READ))
        .when()
            .delete(basePath + REMOVE_URL)
        .then()
            .statusCode(403);
    }

    @Test
    void givenCertificateOnlyCaller_whenApprove_thenReturn403() {
        given()
            .config(clientCert)
            .contentType(ContentType.JSON)
            .body("{\"definitionSha256\":\"" + WRONG_HASH + "\"}")
        .when()
            .post(basePath + APPROVE_URL)
        .then()
            .statusCode(403);
    }

    @Test
    void givenNoCredentials_whenGetPins_thenReturn401() {
        given()
        .when()
            .get(basePath + PINS_URL)
        .then()
            .statusCode(401);
    }

    @Test
    void givenHashOfAnotherDefinition_whenApprove_thenReturn409() throws IOException {
        zaasFor(USER_UPDATE);
        mcpService();
        toolCount(USER_UPDATE);

        given()
            .header(HttpHeaders.AUTHORIZATION, token(USER_UPDATE))
            .contentType(ContentType.JSON)
            .body("{\"definitionSha256\":\"" + WRONG_HASH + "\"}")
        .when()
            .post(basePath + APPROVE_URL)
        .then()
            .statusCode(409)
            .body("messages[0].messageKey", is(McpPinsController.HASH_MISMATCH_KEY));
    }

    @Test
    void givenUnknownTool_whenApprove_thenReturn404() throws IOException {
        zaasFor(USER_UPDATE);
        mcpService();

        given()
            .header(HttpHeaders.AUTHORIZATION, token(USER_UPDATE))
            .contentType(ContentType.JSON)
            .body("{\"definitionSha256\":\"" + WRONG_HASH + "\"}")
        .when()
            .post(basePath + PINS_URL + "/" + MCP_SERVICE_ID + "/unknown/approve")
        .then()
            .statusCode(404)
            .body("messages[0].messageKey", is(McpPinsController.TOOL_NOT_FOUND_KEY));
    }

}
