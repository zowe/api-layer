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

import io.restassured.http.ContentType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.zowe.apiml.gateway.MockService;
import org.zowe.apiml.gateway.acceptance.common.AcceptanceTestWithMockServices;
import org.zowe.apiml.gateway.acceptance.common.MicroservicesAcceptanceTest;
import org.zowe.apiml.gateway.controllers.ProtectedResourceMetadataController;
import org.zowe.apiml.gateway.mcp.McpAggregationController;
import org.zowe.apiml.gateway.mcp.McpMessage;
import org.zowe.apiml.security.common.util.JWTTestUtils;

import java.io.IOException;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;

/**
 * End-to-end security of the aggregated MCP endpoint: the 401 challenge points to the RFC 9728
 * Protected Resource Metadata of the endpoint, the metadata document is served without
 * credentials, a session is bound to the principal that created it, and the other Gateway
 * endpoints keep their protection.
 */
@MicroservicesAcceptanceTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestPropertySource(properties = {
    "apiml.features.mcp.enabled=true",
    "apiml.mcp.aggregation.enabled=true",
    "apiml.security.oidc.issuer=" + McpAggregationEndpointAcceptanceTest.ISSUER
})
class McpAggregationEndpointAcceptanceTest extends AcceptanceTestWithMockServices {

    static final String ISSUER = "https://idp.example.com/realms/zowe";
    private static final String INITIALIZE = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\","
        + "\"params\":{\"protocolVersion\":\"2025-11-25\",\"capabilities\":{},\"clientInfo\":{\"name\":\"test\",\"version\":\"1\"}}}";
    private static final String PING = "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"ping\"}";

    @Value("${apiml.service.externalUrl}")
    private String externalUrl;

    private String normalizedExternalUrl() {
        String url = externalUrl;
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }

    @BeforeAll
    void setup() throws IOException {
        mockService("zaas").scope(MockService.Scope.CLASS)
            .addEndpoint("/zaas/api/v1/auth/query")
                .responseCode(200)
                .contentType("application/json")
                .body("{\"userId\":\"USER1\"}")
            .and().start();
    }

    private static String token(String userId) {
        return JWTTestUtils.createDummyJwtToken(userId, "APIML");
    }

    private String initialize(String userId) {
        return given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(userId))
            .contentType(ContentType.JSON)
            .body(INITIALIZE)
        .when()
            .post(basePath + McpAggregationController.MCP_URL)
        .then()
            .statusCode(200)
            .extract().header(McpMessage.SESSION_ID_HEADER);
    }

    @Test
    void givenNoCredentials_whenInitialize_thenReturn401WithTheMetadataChallenge() {
        given()
            .contentType(ContentType.JSON)
            .body(INITIALIZE)
        .when()
            .post(basePath + McpAggregationController.MCP_URL)
        .then()
            .statusCode(401)
            .header(HttpHeaders.WWW_AUTHENTICATE, equalTo("Bearer resource_metadata=\""
                + normalizedExternalUrl() + "/.well-known/oauth-protected-resource" + McpAggregationController.MCP_URL + "\""));
    }

    @Test
    void givenNoCredentials_whenGetMetadataOfTheAggregatedEndpoint_thenReturnExactDocument() {
        given()
        .when()
            .get(basePath + "/.well-known/oauth-protected-resource" + McpAggregationController.MCP_URL)
        .then()
            .statusCode(200)
            .contentType(ContentType.JSON)
            .body("resource", is(normalizedExternalUrl() + McpAggregationController.MCP_URL))
            .body("authorization_servers", contains(ISSUER))
            .body("bearer_methods_supported", contains("header"))
            .body("resource_name", is(ProtectedResourceMetadataController.AGGREGATED_RESOURCE_NAME));
    }

    @Test
    void givenAuthenticatedUser_whenInitializePingAndListTools_thenServeTheSession() {
        String sessionId = initialize("USER1");

        given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token("USER1"))
            .header(McpMessage.SESSION_ID_HEADER, sessionId)
            .contentType(ContentType.JSON)
            .body(PING)
        .when()
            .post(basePath + McpAggregationController.MCP_URL)
        .then()
            .statusCode(200)
            .body("result.size()", is(0));

        given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token("USER1"))
            .header(McpMessage.SESSION_ID_HEADER, sessionId)
            .contentType(ContentType.JSON)
            .body("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/list\"}")
        .when()
            .post(basePath + McpAggregationController.MCP_URL)
        .then()
            .statusCode(200)
            .body("result.tools.size()", is(0));
    }

    @Test
    void givenSessionOfAnotherUser_whenPing_thenReturn404() {
        String sessionId = initialize("USER1");

        given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token("USER2"))
            .header(McpMessage.SESSION_ID_HEADER, sessionId)
            .contentType(ContentType.JSON)
            .body(PING)
        .when()
            .post(basePath + McpAggregationController.MCP_URL)
        .then()
            .statusCode(404);
    }

    @Test
    void givenNoCredentials_whenListToolsWithoutASession_thenReturn401BeforeAnySessionCheck() {
        given()
            .contentType(ContentType.JSON)
            .body("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}")
        .when()
            .post(basePath + McpAggregationController.MCP_URL)
        .then()
            .statusCode(401)
            .header(HttpHeaders.WWW_AUTHENTICATE, notNullValue());
    }

    @Test
    void givenNoCredentials_whenGetAnotherProtectedGatewayEndpoint_thenItKeepsItsOwn401() {
        given()
        .when()
            .get(basePath + "/gateway/api/v1/services")
        .then()
            .statusCode(401);
    }

}
