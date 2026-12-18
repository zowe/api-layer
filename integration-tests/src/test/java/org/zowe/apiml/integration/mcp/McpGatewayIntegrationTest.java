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
import static org.hamcrest.Matchers.anEmptyMap;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.is;

/**
 * The Streamable HTTP MCP endpoint of the mock MCP server ({@code mcpmock}) called through the
 * Gateway: the fail-closed 401 challenge, the RFC 9728 Protected Resource Metadata document, the
 * MCP methods ({@code initialize}, {@code ping}, {@code tools/list}, {@code tools/call} with a
 * JSON and an SSE response), the session end and the method allow-list.
 */
@McpTest
class McpGatewayIntegrationTest {

    private static final String TOOLS_CALL_ECHO_ID = "5";
    private static final String TOOLS_CALL_SSE_ECHO_ID = "6";
    private static final String ECHO_TEXT = "echo through the gateway";
    private static final String SSE_TEXT = "over the event stream";
    private static final String DISALLOWED_METHOD_REQUEST =
        "{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"sampling/createMessage\",\"params\":{}}";

    private static String jwt;

    @BeforeAll
    static void setUp() throws Exception {
        RestAssured.useRelaxedHTTPSValidation();
        RestAssured.enableLoggingOfRequestAndResponseIfValidationFails();
        SslContext.prepareSslAuthentication(ItSslConfigFactory.integrationTests());
        jwt = SecurityUtils.gatewayToken();
    }

    @Test
    void givenNoCredential_whenPostToMcpEndpoint_thenReturn401WithMetadataChallenge() {
        given()
            .contentType(ContentType.JSON)
            .body(McpTestSupport.INITIALIZE)
        .when()
            .post(McpTestSupport.mcpUrl())
        .then()
            .statusCode(HttpStatus.SC_UNAUTHORIZED)
            .header(HttpHeaders.WWW_AUTHENTICATE, is(McpTestSupport.metadataChallenge(McpTestSupport.MCP_PATH)));
    }

    @Test
    void givenMcpEnabledService_whenGetProtectedResourceMetadataOfItsEndpoint_thenReturnTheDocument() {
        given()
        .when()
            .get(McpTestSupport.protectedResourceMetadataUrl(McpTestSupport.MCP_PATH))
        .then()
            .statusCode(HttpStatus.SC_OK)
            .contentType(ContentType.JSON)
            .body("resource", is(McpTestSupport.gatewayBaseUrl() + McpTestSupport.MCP_PATH))
            .body("authorization_servers", contains(McpTestSupport.OIDC_ISSUER))
            .body("bearer_methods_supported", contains("header"))
            .body("resource_name", is(McpTestSupport.SERVICE_TITLE));
    }

    @Test
    void givenMcpEnabledService_whenGetProtectedResourceMetadataOfTheService_thenResourceIsTheServiceRoot() {
        given()
        .when()
            .get(McpTestSupport.protectedResourceMetadataUrl("/" + McpTestSupport.SERVICE_ID))
        .then()
            .statusCode(HttpStatus.SC_OK)
            .contentType(ContentType.JSON)
            .body("resource", is(McpTestSupport.gatewayBaseUrl() + "/" + McpTestSupport.SERVICE_ID))
            .body("resource_name", is(McpTestSupport.SERVICE_TITLE));
    }

    @Test
    void givenAuthenticatedUser_whenInitializeThenPingAndListTools_thenTheMockServerAnswersThroughTheGateway() {
        String sessionId = McpTestSupport.newSession(jwt, McpTestSupport.mcpUrl());

        McpTestSupport.postMcp(jwt, McpTestSupport.mcpUrl(), sessionId, McpTestSupport.PING, Map.of())
            .then()
            .statusCode(HttpStatus.SC_OK)
            .body("jsonrpc", is("2.0"))
            .body("id", is(2))
            .body("result", anEmptyMap());

        McpTestSupport.postMcp(jwt, McpTestSupport.mcpUrl(), sessionId, McpTestSupport.TOOLS_LIST, Map.of())
            .then()
            .statusCode(HttpStatus.SC_OK)
            .body("jsonrpc", is("2.0"))
            .body("id", is(3))
            .body("result.tools.name", hasItems("echo", "whoami", "sse_echo"));
    }

    @Test
    void givenEchoTool_whenToolsCall_thenTheTextIsReturnedThroughTheGateway() {
        String sessionId = McpTestSupport.newSession(jwt, McpTestSupport.mcpUrl());

        McpTestSupport.postMcp(jwt, McpTestSupport.mcpUrl(), sessionId,
                McpTestSupport.toolsCall(TOOLS_CALL_ECHO_ID, "echo", "{\"text\":\"" + ECHO_TEXT + "\"}"), Map.of())
            .then()
            .statusCode(HttpStatus.SC_OK)
            .body("jsonrpc", is("2.0"))
            .body("id", is(Integer.parseInt(TOOLS_CALL_ECHO_ID)))
            .body("result.content[0].type", is("text"))
            .body("result.content[0].text", is(ECHO_TEXT));
    }

    @Test
    void givenSseEchoTool_whenToolsCall_thenTheEventStreamIsReturnedThroughTheGateway() {
        String sessionId = McpTestSupport.newSession(jwt, McpTestSupport.mcpUrl());

        McpTestSupport.postMcp(jwt, McpTestSupport.mcpUrl(), sessionId,
                McpTestSupport.toolsCall(TOOLS_CALL_SSE_ECHO_ID, "sse_echo", "{\"text\":\"" + SSE_TEXT + "\"}"), Map.of())
            .then()
            .statusCode(HttpStatus.SC_OK)
            .contentType(containsString("text/event-stream"))
            .body(containsString("event: message"))
            .body(containsString(SSE_TEXT));
    }

    @Test
    void givenSession_whenDelete_thenTheSessionEnds() {
        String sessionId = McpTestSupport.newSession(jwt, McpTestSupport.mcpUrl());

        McpTestSupport.deleteSession(jwt, McpTestSupport.mcpUrl(), sessionId)
            .then()
            .statusCode(HttpStatus.SC_NO_CONTENT);

        McpTestSupport.deleteSession(jwt, McpTestSupport.mcpUrl(), sessionId)
            .then()
            .statusCode(HttpStatus.SC_NOT_FOUND);
    }

    @Test
    void givenMethodOutsideTheAllowList_whenPost_thenReturn403WithMethodNotFound() {
        String sessionId = McpTestSupport.newSession(jwt, McpTestSupport.mcpUrl());

        McpTestSupport.postMcp(jwt, McpTestSupport.mcpUrl(), sessionId, DISALLOWED_METHOD_REQUEST, Map.of())
            .then()
            .statusCode(HttpStatus.SC_FORBIDDEN)
            .body("jsonrpc", is("2.0"))
            .body("id", is(9))
            .body("error.code", is(-32601))
            .body("error.message", is("Method not found"));
    }

}
