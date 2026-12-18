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
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import org.apache.http.HttpStatus;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.util.SecurityUtils;
import org.zowe.apiml.util.categories.McpTest;
import org.zowe.apiml.util.config.ItSslConfigFactory;
import org.zowe.apiml.util.config.SslContext;

import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The per-tool SAF authorization and the identity handling of the MCP-ready routes of the Gateway
 * against the mock MCP server. The CITests jobs run the Gateway with
 * {@code apiml.mcp.authorization.enabled} on and the dummy SAF definition
 * ({@code config/saf.yml}) grants the integration test user READ on the tools {@code echo},
 * {@code whoami} and {@code sse_echo} of the service {@code mcpmock} only, so
 * {@code restricted_tool} is denied and filtered out of {@code tools/list}.
 * <p>
 * The SAF profile of a tool is {@code APIML.MCP.<SERVICEID>.<TOOL>} in the {@code ZOWE} class.
 */
@McpTest
class McpAuthorizationIntegrationTest {

    private static final String RESTRICTED_TOOL = "restricted_tool";
    private static final String CALL_ID = "6";
    private static final String SPOOFED_AGENT_ID = "spoofed-agent";

    private static String jwt;

    @BeforeAll
    static void setUp() throws Exception {
        RestAssured.useRelaxedHTTPSValidation();
        RestAssured.enableLoggingOfRequestAndResponseIfValidationFails();
        SslContext.prepareSslAuthentication(ItSslConfigFactory.integrationTests());
        jwt = SecurityUtils.gatewayToken();
    }

    @Test
    void givenAuthorizedTool_whenToolsCallEcho_thenTheToolIsAllowed() {
        String sessionId = McpTestSupport.newSession(jwt, McpTestSupport.mcpUrl());

        McpTestSupport.postMcp(jwt, McpTestSupport.mcpUrl(), sessionId,
                McpTestSupport.toolsCall("5", "echo", "{\"text\":\"allowed\"}"), Map.of())
            .then()
            .statusCode(HttpStatus.SC_OK)
            .body("result.content[0].text", is("allowed"));
    }

    @Test
    void givenToolWithoutSafAccess_whenToolsCall_thenReturn403AccessDenied() {
        String sessionId = McpTestSupport.newSession(jwt, McpTestSupport.mcpUrl());

        McpTestSupport.postMcp(jwt, McpTestSupport.mcpUrl(), sessionId,
                McpTestSupport.toolsCall(CALL_ID, RESTRICTED_TOOL), Map.of())
            .then()
            .statusCode(HttpStatus.SC_FORBIDDEN)
            .body("jsonrpc", is("2.0"))
            .body("id", is(Integer.parseInt(CALL_ID)))
            .body("error.code", is(-32003))
            .body("error.message", is("Access to tool '" + RESTRICTED_TOOL + "' is denied"));
    }

    @Test
    void givenToolWithoutSafAccess_whenToolsList_thenTheToolIsFilteredOut() {
        String sessionId = McpTestSupport.newSession(jwt, McpTestSupport.mcpUrl());

        String body = McpTestSupport.postMcp(jwt, McpTestSupport.mcpUrl(), sessionId, McpTestSupport.TOOLS_LIST, Map.of())
            .then()
            .statusCode(HttpStatus.SC_OK)
            .body("result.tools.size()", is(3))
            .body("result.tools.name", containsInAnyOrder("echo", "whoami", "sse_echo"))
            .extract().asString();

        assertFalse(body.contains(RESTRICTED_TOOL), body);
    }

    @Test
    void givenCookieCredential_whenToolsCallWhoami_thenTheServerSeesTheGatewayCredentialNotTheClientAuthorization() {
        String sessionId = McpTestSupport.newSession(jwt, McpTestSupport.mcpUrl());

        // The client sends no Authorization header at all, only the credential cookie. The server
        // still reports an authorization header: the Gateway replaces the client credential with
        // its own credential for the zoweJwt scheme. The value of the client credential is never
        // reported because the whoami tool returns the header names only.
        Response response = McpTestSupport.whoamiCall(jwt, McpTestSupport.mcpUrl(), sessionId, Map.of());
        assertEquals(HttpStatus.SC_OK, response.statusCode(), response.asString());

        JsonPath whoami = whoami(response);
        assertThat(whoami.getList("headers", String.class), hasItem("authorization"));
        assertNull(whoami.get("xZoweAgentId"), response.asString());
        assertFalse(response.asString().contains(jwt), "the client credential value must not reach the server");
    }

    @Test
    void givenSpoofedAgentIdHeader_whenToolsCallWhoami_thenTheSpoofIsStripped() {
        String sessionId = McpTestSupport.newSession(jwt, McpTestSupport.mcpUrl());

        Response response = McpTestSupport.whoamiCall(jwt, McpTestSupport.mcpUrl(), sessionId,
            Map.of(McpTestSupport.AGENT_ID_HEADER, SPOOFED_AGENT_ID));
        assertEquals(HttpStatus.SC_OK, response.statusCode(), response.asString());

        JsonPath whoami = whoami(response);
        assertNull(whoami.get("xZoweAgentId"), response.asString());
        assertFalse(response.asString().contains(SPOOFED_AGENT_ID), "the spoofed agent identity must not reach the server");
    }

    @Test
    void givenUserWithServiceAccess_whenGetGatewayToolRegistry_thenTheAuthorizedToolsAreListed() {
        String sessionId = McpTestSupport.newSession(jwt, McpTestSupport.mcpUrl());
        McpTestSupport.postMcp(jwt, McpTestSupport.mcpUrl(), sessionId, McpTestSupport.TOOLS_LIST, Map.of())
            .then()
            .statusCode(HttpStatus.SC_OK);

        given()
            .cookie(SecurityUtils.COOKIE_NAME, jwt)
        .when()
            .get(McpTestSupport.gatewayBaseUrl() + McpTestSupport.REGISTRY_SERVICES_PATH
                + "/" + McpTestSupport.SERVICE_ID + "/tools")
        .then()
            .statusCode(HttpStatus.SC_OK)
            .body("serviceId", is(McpTestSupport.SERVICE_ID))
            .body("mcpPath", is(McpTestSupport.MCP_PATH))
            .body("source", is("gateway-registry"))
            .body("tools.size()", is(3))
            .body("tools.name", containsInAnyOrder("echo", "whoami", "sse_echo"));
    }

    private static JsonPath whoami(Response response) {
        String text = response.jsonPath().getString("result.content[0].text");
        assertTrue(text != null && !text.isBlank(), response.asString());
        return JsonPath.from(text);
    }

}
