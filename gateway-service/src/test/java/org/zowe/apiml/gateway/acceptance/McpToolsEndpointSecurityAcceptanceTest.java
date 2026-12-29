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

import org.springframework.test.context.TestPropertySource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.http.HttpHeaders;
import org.zowe.apiml.gateway.MockService;
import org.zowe.apiml.gateway.acceptance.common.AcceptanceTestWithMockServices;
import org.zowe.apiml.gateway.acceptance.common.MicroservicesAcceptanceTest;
import org.zowe.apiml.gateway.mcp.McpToolsController;
import org.zowe.apiml.mcp.McpServiceMetadata;
import org.zowe.apiml.security.common.util.JWTTestUtils;

import java.io.IOException;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;

/**
 * Security of the Gateway-owned MCP tools endpoint: unauthenticated callers receive 401,
 * authenticated callers without READ access to APIML.SERVICES receive 403, and callers with
 * the SAF access receive the tools of the MCP-enabled service.
 */
@MicroservicesAcceptanceTest
@TestPropertySource(properties = {"apiml.features.mcp.enabled=true"})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class McpToolsEndpointSecurityAcceptanceTest extends AcceptanceTestWithMockServices {

    private static final String SERVICE_ID = "mcpservice";
    private static final String TOOLS_URL = "/gateway/api/v1/mcp/services/" + SERVICE_ID + "/tools";

    @BeforeAll
    void setup() throws IOException {
        mockService("zaas").scope(MockService.Scope.CLASS)
            .addEndpoint("/zaas/api/v1/auth/query")
                .responseCode(200)
                .contentType("application/json")
                .body("{\"userId\":\"USER1\"}")
            .and().start();
        mockService(SERVICE_ID).scope(MockService.Scope.CLASS)
            .additionalMetadata(Map.of(
                McpServiceMetadata.MCP_ENABLED, "true",
                McpServiceMetadata.MCP_PATH, "/mcpservice/api/v1/mcp"
            ))
            .addEndpoint("/mcpservice/test").responseCode(200)
            .and().start();
    }

    private static String token(String userId) {
        return JWTTestUtils.createDummyJwtToken(userId, "APIML");
    }

    @Test
    void givenNoCredentials_whenGetTools_thenReturn401() {
        given()
        .when()
            .get(basePath + TOOLS_URL)
        .then()
            .statusCode(401);
    }

    @Test
    void givenAuthenticatedUserWithoutSafAccess_whenGetTools_thenReturn403() {
        given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token("USER1"))
        .when()
            .get(basePath + TOOLS_URL)
        .then()
            .statusCode(403);
    }

    @Test
    void givenAuthenticatedUserWithSafAccess_whenGetTools_thenReturnTools() {
        given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token("USER2"))
        .when()
            .get(basePath + TOOLS_URL)
        .then()
            .statusCode(200)
            .body("serviceId", is(SERVICE_ID))
            .body("mcpPath", is("/mcpservice/api/v1/mcp"))
            .body("source", is(McpToolsController.SOURCE_GATEWAY_REGISTRY))
            .body("tools.size()", is(0));
    }

}
