/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.acceptance;

import io.restassured.http.ContentType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.zowe.apiml.gateway.controllers.ProtectedResourceMetadataController;
import org.zowe.apiml.gateway.mcp.McpAggregationController;
import org.zowe.apiml.gateway.mcp.McpMessage;
import org.zowe.apiml.gateway.mcp.McpPinsController;
import org.zowe.apiml.security.common.util.JWTTestUtils;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;

/**
 * Boots the modulith with {@code apiml.mcp.aggregation.enabled=true} and proves that the
 * aggregated MCP endpoint, its security filter chain and its RFC 9728 Protected Resource
 * Metadata are wired together in one context: the context starts, an unauthenticated request
 * to the aggregated endpoint is answered with HTTP 401 and the metadata challenge, a request
 * authenticated with a Zowe JWT passes the security chain and is served by the endpoint, and
 * the other Gateway routes keep their previous protection.
 */
@AcceptanceTest
@TestPropertySource(properties = {
    "apiml.features.mcp.enabled=true",
    "apiml.mcp.aggregation.enabled=true",
    "apiml.security.oidc.issuer=" + McpAggregationModulithAcceptanceTest.ISSUER
})
class McpAggregationModulithAcceptanceTest extends AcceptanceTestWithBasePath {

    static final String ISSUER = "https://idp.example.com/realms/zowe";
    private static final String INITIALIZE = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\"}";

    @Value("${apiml.service.externalUrl}")
    private String externalUrl;

    private String normalizedExternalUrl() {
        String url = externalUrl;
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }

    @Test
    void givenAggregationEnabled_whenUnauthenticatedPostToAggregatedEndpoint_thenReturn401WithMetadataChallenge() {
        given()
            .contentType(ContentType.JSON)
            .body(INITIALIZE)
        .when()
            .post(basePath + McpAggregationController.MCP_URL)
        .then()
            .statusCode(401)
            .header(HttpHeaders.WWW_AUTHENTICATE, equalTo("Bearer resource_metadata=\""
                + normalizedExternalUrl() + "/.well-known/oauth-protected-resource"
                + McpAggregationController.MCP_URL + "\""));
    }

    @Test
    void givenAggregationEnabled_whenAuthenticatedInitialize_thenTheSecurityChainAuthenticatesAndServesTheSession() {
        String token = JWTTestUtils.createZoweJwtToken("USER1", "z/OS", "ltpa", httpConfig.getHttpsConfig());

        given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
            .contentType(ContentType.JSON)
            .body(INITIALIZE)
        .when()
            .post(basePath + McpAggregationController.MCP_URL)
        .then()
            .statusCode(200)
            .header(McpMessage.SESSION_ID_HEADER, notNullValue())
            .body("result.serverInfo.name", is(McpAggregationController.SERVER_NAME));
    }

    @Test
    void givenAggregationEnabled_whenGetMetadataOfAggregatedEndpoint_thenReturnExactDocument() {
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
    void givenAggregationEnabled_whenUnauthenticatedGetOfAnotherProtectedGatewayRoute_thenKeepItsPreviousProtection() {
        given()
        .when()
            .get(basePath + "/gateway/api/v1/registry")
        .then()
            .statusCode(401)
            .header(HttpHeaders.WWW_AUTHENTICATE, not(containsString("resource_metadata")));
    }

    @Test
    void givenAggregationEnabled_whenUnauthenticatedGetOfASiblingMcpPath_thenKeepItsPreviousProtection() {
        given()
        .when()
            .get(basePath + "/gateway/api/v1/mcp/services/unknown/tools")
        .then()
            .statusCode(401)
            .header(HttpHeaders.WWW_AUTHENTICATE, not(containsString("resource_metadata")));
    }

    @Test
    void givenAggregationEnabled_whenUnauthenticatedGetOfThePinsEndpoint_thenReturn401() {
        given()
        .when()
            .get(basePath + McpPinsController.MCP_PINS_URL)
        .then()
            .statusCode(401)
            .header(HttpHeaders.WWW_AUTHENTICATE, not(containsString("resource_metadata")));
    }

    @Test
    void givenAggregationEnabled_whenAuthenticatedGetOfThePinsEndpointWithoutSafAccess_thenReturn403() {
        String token = JWTTestUtils.createZoweJwtToken("USER1", "z/OS", "ltpa", httpConfig.getHttpsConfig());

        given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
        .when()
            .get(basePath + McpPinsController.MCP_PINS_URL)
        .then()
            .statusCode(403);
    }

}
