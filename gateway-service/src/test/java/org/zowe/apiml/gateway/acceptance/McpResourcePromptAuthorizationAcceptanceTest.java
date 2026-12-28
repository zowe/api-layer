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
 * Acceptance test of the SAF authorization and list filtering of MCP resources and prompts
 * (switch {@code apiml.mcp.authorization.enabled} on) against the dummy SAF provider loaded from
 * the test {@code mock-saf.yml}: USER1 may READ the resource {@code file:///a/b.txt} and the
 * prompt {@code greeting} only.
 */
@MicroservicesAcceptanceTest
@TestPropertySource(properties = {
    "apiml.features.mcp.enabled=true",
    "apiml.mcp.authorization.enabled=true",
    "apiml.security.oidc.issuer=" + McpResourcePromptAuthorizationAcceptanceTest.ISSUER
})
class McpResourcePromptAuthorizationAcceptanceTest extends AcceptanceTestWithMockServices {

    static final String ISSUER = "https://idp.example.com/realms/zowe";

    private static final String MCP_SERVICE_ID = "mcpservice";
    private static final String USER_ID = "USER1";
    private static final String AUTHORIZATION = "Bearer valid-token";

    private static final String ALLOWED_URI = "file:///a/b.txt";
    private static final String DENIED_URI = "zos://dataset/USER.JCL(MEMBER)";

    private static final String RESOURCE_READ_REQUEST = "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"resources/read\","
        + "\"params\":{\"uri\":\"%s\"}}";
    private static final String RESOURCES_LIST_REQUEST =
        "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"resources/list\"}";
    private static final String PROMPTS_LIST_REQUEST = "{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"prompts/list\"}";

    private static final String RESOURCE_READ_RESPONSE = "{\"jsonrpc\":\"2.0\",\"id\":4,\"result\":{\"contents\":[{"
        + "\"uri\":\"" + ALLOWED_URI + "\",\"mimeType\":\"text/plain\",\"text\":\"hello\"}]}}";

    private static final String RESOURCES_LIST_RESPONSE = "{\"jsonrpc\":\"2.0\",\"id\":5,\"result\":{\"resources\":["
        + "{\"uri\":\"" + ALLOWED_URI + "\",\"name\":\"b\",\"mimeType\":\"text/plain\"},"
        + "{\"uri\":\"" + DENIED_URI + "\",\"name\":\"jcl\"}],"
        + "\"nextCursor\":\"page-2\"}}";

    private static final String PROMPTS_LIST_RESPONSE = "{\"jsonrpc\":\"2.0\",\"id\":6,\"result\":{\"prompts\":["
        + "{\"name\":\"greeting\",\"title\":\"Greeting\",\"description\":\"Says hello\"},"
        + "{\"name\":\"admin-prompt\",\"title\":\"Admin\",\"description\":\"Admin prompt\"}],"
        + "\"nextCursor\":\"page-3\"}}";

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
            .addEndpoint("/mcpservice/resources").responseCode(200)
                .contentType(MediaType.APPLICATION_JSON_VALUE).body(RESOURCES_LIST_RESPONSE)
            .and()
            .addEndpoint("/mcpservice/resource").responseCode(200)
                .contentType(MediaType.APPLICATION_JSON_VALUE).body(RESOURCE_READ_RESPONSE)
            .and()
            .addEndpoint("/mcpservice/prompts").responseCode(200)
                .contentType(MediaType.APPLICATION_JSON_VALUE).body(PROMPTS_LIST_RESPONSE)
            .and().start();
    }

    private String serviceUrl(String path) {
        return basePath + "/" + MCP_SERVICE_ID + "/api/v1/" + path;
    }

    @Test
    void givenAllowedResourceRead_whenAuthorized_thenForwardedToTheService() throws IOException {
        zaasWithUserId(USER_ID, "resource");
        MockService service = mcpService();

        given()
            .header(HttpHeaders.AUTHORIZATION, AUTHORIZATION)
            .contentType(ContentType.JSON)
            .body(String.format(RESOURCE_READ_REQUEST, ALLOWED_URI))
        .when()
            .post(serviceUrl("resource"))
        .then()
            .statusCode(200)
            .body("result.contents[0].text", is("hello"));

        assertEquals(1, service.getCounter());
    }

    @Test
    void givenDeniedResourceRead_whenAuthorized_thenReturn403AndDoNotForward() throws IOException {
        zaasWithUserId(USER_ID, "resource");
        MockService service = mcpService();

        given()
            .header(HttpHeaders.AUTHORIZATION, AUTHORIZATION)
            .contentType(ContentType.JSON)
            .body(String.format(RESOURCE_READ_REQUEST, DENIED_URI))
        .when()
            .post(serviceUrl("resource"))
        .then()
            .statusCode(403)
            .body("jsonrpc", is("2.0"))
            .body("error.code", is(-32003))
            .body("error.message", is("Access to resource '" + DENIED_URI + "' is denied"))
            .body("id", is(4));

        assertEquals(0, service.getCounter());
    }

    @Test
    void givenMixedResourceList_whenAuthorized_thenDeniedResourceIsRemovedAndCursorIsKept() throws IOException {
        zaasWithUserId(USER_ID, "resources");
        MockService service = mcpService();

        String response = given()
            .header(HttpHeaders.AUTHORIZATION, AUTHORIZATION)
            .contentType(ContentType.JSON)
            .body(RESOURCES_LIST_REQUEST)
        .when()
            .post(serviceUrl("resources"))
        .then()
            .statusCode(200)
            .body("result.resources.size()", is(1))
            .body("result.resources[0].uri", is(ALLOWED_URI))
            .body("result.nextCursor", is("page-2"))
            .extract().asString();

        assertFalse(response.contains(DENIED_URI), response);
        assertEquals(1, service.getCounter());
    }

    @Test
    void givenMixedPromptList_whenAuthorized_thenDeniedPromptIsRemovedAndCursorIsKept() throws IOException {
        zaasWithUserId(USER_ID, "prompts");
        MockService service = mcpService();

        String response = given()
            .header(HttpHeaders.AUTHORIZATION, AUTHORIZATION)
            .contentType(ContentType.JSON)
            .body(PROMPTS_LIST_REQUEST)
        .when()
            .post(serviceUrl("prompts"))
        .then()
            .statusCode(200)
            .body("jsonrpc", is("2.0"))
            .body("id", is(6))
            .body("result.prompts.size()", is(1))
            .body("result.prompts[0].name", is("greeting"))
            .body("result.nextCursor", is("page-3"))
            .extract().asString();

        assertFalse(response.contains("admin-prompt"), response);
        assertEquals(1, service.getCounter());
    }

}
