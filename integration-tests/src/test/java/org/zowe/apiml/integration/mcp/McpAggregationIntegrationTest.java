/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.integration.mcp;

import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import org.apache.http.HttpStatus;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.zowe.apiml.util.SecurityUtils;
import org.zowe.apiml.util.categories.McpTest;
import org.zowe.apiml.util.config.ItSslConfigFactory;
import org.zowe.apiml.util.config.SslContext;

import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The aggregated MCP endpoint of the Gateway ({@value McpTestSupport#AGGREGATED_MCP_PATH}) with
 * {@code apiml.mcp.aggregation.enabled} on: the fail-closed 401 challenge, its RFC 9728 Protected
 * Resource Metadata document and the tools of the mock MCP server listed with the service ID
 * prefix ({@code mcpmock__<tool>}).
 */
@McpTest
class McpAggregationIntegrationTest {

    private static final String AGGREGATED_ECHO_TOOL = McpTestSupport.SERVICE_ID + "__echo";
    private static final String AGGREGATED_RESTRICTED_TOOL = McpTestSupport.SERVICE_ID + "__restricted_tool";

    private static String jwt;

    @BeforeAll
    static void setUp() throws Exception {
        RestAssured.useRelaxedHTTPSValidation();
        RestAssured.enableLoggingOfRequestAndResponseIfValidationFails();
        SslContext.prepareSslAuthentication(ItSslConfigFactory.integrationTests());
        jwt = SecurityUtils.gatewayToken();
    }

    @Test
    void givenNoCredential_whenPostToAggregatedEndpoint_thenReturn401WithItsMetadataChallenge() {
        given()
            .contentType(ContentType.JSON)
            .body(McpTestSupport.INITIALIZE)
        .when()
            .post(McpTestSupport.aggregatedMcpUrl())
        .then()
            .statusCode(HttpStatus.SC_UNAUTHORIZED)
            .header(HttpHeaders.WWW_AUTHENTICATE,
                is(McpTestSupport.metadataChallenge(McpTestSupport.AGGREGATED_MCP_PATH)));
    }

    @Test
    void givenNoCredential_whenGetAggregatedProtectedResourceMetadata_thenReturnTheDocument() {
        given()
        .when()
            .get(McpTestSupport.protectedResourceMetadataUrl(McpTestSupport.AGGREGATED_MCP_PATH))
        .then()
            .statusCode(HttpStatus.SC_OK)
            .contentType(ContentType.JSON)
            .body("resource", is(McpTestSupport.gatewayBaseUrl() + McpTestSupport.AGGREGATED_MCP_PATH))
            .body("authorization_servers", contains(McpTestSupport.OIDC_ISSUER))
            .body("bearer_methods_supported", contains("header"))
            .body("resource_name", is(McpTestSupport.AGGREGATED_RESOURCE_NAME));
    }

    @Test
    void givenAuthenticatedUser_whenInitializeThenListTools_thenTheMockServerToolsAreAggregated() {
        String sessionId = McpTestSupport.initialize(jwt, McpTestSupport.aggregatedMcpUrl());

        Response response = McpTestSupport.postMcp(jwt, McpTestSupport.aggregatedMcpUrl(), sessionId,
            McpTestSupport.TOOLS_LIST, Map.of());
        assertEquals(HttpStatus.SC_OK, response.statusCode(), response.asString());

        response.then()
            .body("jsonrpc", is("2.0"))
            .body("result.tools.name", hasItem(AGGREGATED_ECHO_TOOL));

        String body = response.asString();
        assertFalse(body.contains(AGGREGATED_RESTRICTED_TOOL), body);
    }

}
