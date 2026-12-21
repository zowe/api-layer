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
import org.springframework.http.HttpHeaders;
import org.zowe.apiml.gateway.MockService;
import org.zowe.apiml.gateway.acceptance.common.AcceptanceTestWithMockServices;
import org.zowe.apiml.gateway.acceptance.common.MicroservicesAcceptanceTest;
import org.zowe.apiml.gateway.mcp.McpAggregationController;
import org.zowe.apiml.security.common.util.JWTTestUtils;

import java.io.IOException;

import static io.restassured.RestAssured.given;

/**
 * With the default configuration ({@code apiml.mcp.aggregation.enabled=false}) the aggregated MCP
 * endpoint does not exist: the Gateway answers exactly like for any unknown path and the
 * Protected Resource Metadata of the endpoint is not served.
 */
@MicroservicesAcceptanceTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class McpAggregationDisabledAcceptanceTest extends AcceptanceTestWithMockServices {

    private static final String INITIALIZE = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\"}";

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

    @Test
    void givenSwitchOff_whenAuthenticatedPost_thenReturn404() {
        given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token("USER1"))
            .contentType(ContentType.JSON)
            .body(INITIALIZE)
        .when()
            .post(basePath + McpAggregationController.MCP_URL)
        .then()
            .statusCode(404);
    }

    @Test
    void givenSwitchOff_whenGetMetadataOfTheEndpoint_thenReturn404() {
        given()
        .when()
            .get(basePath + "/.well-known/oauth-protected-resource" + McpAggregationController.MCP_URL)
        .then()
            .statusCode(404);
    }

    @Test
    void givenSwitchOff_whenUnauthenticatedPost_thenReturn404() {
        given()
            .contentType(ContentType.JSON)
            .body(INITIALIZE)
        .when()
            .post(basePath + McpAggregationController.MCP_URL)
        .then()
            .statusCode(404);
    }

}
