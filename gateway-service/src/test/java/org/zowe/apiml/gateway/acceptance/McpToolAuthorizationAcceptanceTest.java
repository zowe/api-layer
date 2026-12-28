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
import io.restassured.http.ContentType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.zowe.apiml.auth.AuthenticationScheme;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.gateway.MockService;
import org.zowe.apiml.gateway.acceptance.common.AcceptanceTestWithMockServices;
import org.zowe.apiml.gateway.acceptance.common.MicroservicesAcceptanceTest;
import org.zowe.apiml.mcp.McpServiceMetadata;
import org.zowe.apiml.zaas.ZaasTokenResponse;

import java.io.IOException;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Acceptance test of the per-tool SAF authorization of MCP-enabled services (switch
 * {@code apiml.mcp.authorization.enabled} on) against the dummy SAF provider loaded from the test
 * {@code mock-saf.yml}: USER1 may READ {@code APIML.MCP.MCPSERVICE.WEATHER} only.
 */
@MicroservicesAcceptanceTest
@TestPropertySource(properties = {
    "apiml.features.mcp.enabled=true",
    "apiml.mcp.authorization.enabled=true",
    "apiml.security.oidc.issuer=" + McpToolAuthorizationAcceptanceTest.ISSUER
})
class McpToolAuthorizationAcceptanceTest extends AcceptanceTestWithMockServices {

    static final String ISSUER = "https://idp.example.com/realms/zowe";

    private static final String MCP_SERVICE_ID = "mcpservice";
    private static final String USER_ID = "USER1";
    private static final String AUTHORIZATION = "Bearer valid-token";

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

    @Value("${apiml.service.externalUrl}")
    private String externalUrl;

    private String normalizedExternalUrl() {
        while (externalUrl.endsWith("/")) {
            externalUrl = externalUrl.substring(0, externalUrl.length() - 1);
        }
        return externalUrl;
    }

    private MockService zaasWithUserId(String userId, String path) throws IOException {
        Headers headers = new Headers();
        headers.add(ApimlConstants.HEADER_MCP_RESOURCE,
            normalizedExternalUrl() + "/" + MCP_SERVICE_ID + "/api/v1/" + path);
        return mockService("zaas").scope(MockService.Scope.TEST)
            .addEndpoint("/zaas/scheme/zoweJwt").responseCode(200)
            .headers(headers)
            .bodyJson(ZaasTokenResponse.builder()
                .cookieName("token_cookie").token("jwt").agentId("agent-1").userId(userId).build())
            .and().start();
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

    @Test
    void givenAllowedToolCall_whenAuthorized_thenForwardedToTheService() throws IOException {
        zaasWithUserId(USER_ID, "call");
        MockService service = mcpService();

        given()
            .header(HttpHeaders.AUTHORIZATION, AUTHORIZATION)
            .contentType(ContentType.JSON)
            .body(String.format(TOOLS_CALL_REQUEST, "weather"))
        .when()
            .post(serviceUrl("call"))
        .then()
            .statusCode(200)
            .body("result.content[0].text", is("sunny"));

        assertEquals(1, service.getCounter());
    }

    @Test
    void givenDeniedToolCall_whenAuthorized_thenReturn403AndDoNotForward() throws IOException {
        zaasWithUserId(USER_ID, "call");
        MockService service = mcpService();

        given()
            .header(HttpHeaders.AUTHORIZATION, AUTHORIZATION)
            .contentType(ContentType.JSON)
            .body(String.format(TOOLS_CALL_REQUEST, "admin"))
        .when()
            .post(serviceUrl("call"))
        .then()
            .statusCode(403)
            .body("jsonrpc", is("2.0"))
            .body("error.code", is(-32003))
            .body("error.message", is("Access to tool 'admin' is denied"))
            .body("id", is(3));

        assertEquals(0, service.getCounter());
    }

    @Test
    void givenMixedToolList_whenAuthorized_thenDeniedToolIsRemovedAndCursorIsKept() throws IOException {
        zaasWithUserId(USER_ID, "tools");
        MockService service = mcpService();

        String response = given()
            .header(HttpHeaders.AUTHORIZATION, AUTHORIZATION)
            .contentType(ContentType.JSON)
            .body(TOOLS_LIST_REQUEST)
        .when()
            .post(serviceUrl("tools"))
        .then()
            .statusCode(200)
            .body("jsonrpc", is("2.0"))
            .body("id", is(7))
            .body("result.tools.size()", is(1))
            .body("result.tools[0].name", is("weather"))
            .body("result.nextCursor", is("page-2"))
            .extract().asString();

        assertFalse(response.contains("admin"), response);
        assertEquals(1, service.getCounter());
    }

}
