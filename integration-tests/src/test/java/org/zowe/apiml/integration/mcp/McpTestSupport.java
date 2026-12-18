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

import io.restassured.http.ContentType;
import io.restassured.response.Response;
import org.zowe.apiml.util.SecurityUtils;
import org.zowe.apiml.util.config.ConfigReader;
import org.zowe.apiml.util.config.GatewayServiceConfiguration;

import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.emptyOrNullString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;

/**
 * Shared constants and requests of the MCP integration tests: the statically defined mock MCP
 * server {@value #SERVICE_ID} ({@code /mcpmock/api/v1/mcp}) and the JSON-RPC 2.0 messages of the
 * MCP protocol version {@value #PROTOCOL_VERSION}.
 * <p>
 * Every helper creates its own HTTP request, so the tests share no session state and are
 * independent of each other and of their order.
 */
final class McpTestSupport {

    /**
     * Service ID of the mock MCP server registered by the IT static definitions.
     */
    static final String SERVICE_ID = "mcpmock";

    /**
     * Gateway path of the MCP endpoint of the mock server ({@code apiml.mcp.path}).
     */
    static final String MCP_PATH = "/" + SERVICE_ID + "/api/v1/mcp";

    /**
     * Gateway path of the aggregated MCP endpoint.
     */
    static final String AGGREGATED_MCP_PATH = "/gateway/api/v1/mcp";

    /**
     * Gateway path of the MCP tool definition pins admin endpoint.
     */
    static final String PINS_PATH = "/gateway/api/v1/mcp/pins";

    /**
     * Gateway path of the MCP tool registry of one service.
     */
    static final String REGISTRY_SERVICES_PATH = "/gateway/api/v1/mcp/services";

    /**
     * Prefix of the RFC 9728 Protected Resource Metadata endpoint.
     */
    static final String PROTECTED_RESOURCE_METADATA_PATH = "/.well-known/oauth-protected-resource";

    /**
     * MCP protocol version implemented by the mock MCP server.
     */
    static final String PROTOCOL_VERSION = "2025-11-25";

    /**
     * Header carrying the Streamable HTTP session ID.
     */
    static final String SESSION_ID_HEADER = "Mcp-Session-Id";

    /**
     * Header carrying the MCP protocol version of a request after initialization.
     */
    static final String PROTOCOL_VERSION_HEADER = "MCP-Protocol-Version";

    /**
     * Header carrying the agent identity the Gateway forwards to MCP-enabled services.
     */
    static final String AGENT_ID_HEADER = "X-Zowe-Agent-Id";

    /**
     * OIDC issuer the CITests jobs configure on the Gateway ({@code apiml.security.oidc.issuer}),
     * the authorization server of the Protected Resource Metadata documents.
     */
    static final String OIDC_ISSUER = "https://idp.example.com/realms/zowe";

    /**
     * Human-readable name of the resource of the aggregated MCP endpoint.
     */
    static final String AGGREGATED_RESOURCE_NAME = "Zowe API Mediation Layer MCP";

    /**
     * Title of the mock MCP service in the static definition ({@code apiml.service.title}).
     */
    static final String SERVICE_TITLE = "Mock MCP";

    static final String INITIALIZE = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\","
        + "\"params\":{\"protocolVersion\":\"" + PROTOCOL_VERSION + "\",\"capabilities\":{},"
        + "\"clientInfo\":{\"name\":\"integration-tests\",\"version\":\"1.0.0\"}}}";

    static final String INITIALIZED_NOTIFICATION = "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}";

    static final String PING = "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"ping\"}";

    static final String TOOLS_LIST = "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/list\"}";

    private McpTestSupport() {
        throw new IllegalStateException("Utility class");
    }

    static String gatewayBaseUrl() {
        GatewayServiceConfiguration configuration = ConfigReader.environmentConfiguration().getGatewayServiceConfiguration();
        return String.format("%s://%s:%d", configuration.getScheme(), configuration.getHost(), configuration.getPort());
    }

    static String mcpUrl() {
        return gatewayBaseUrl() + MCP_PATH;
    }

    static String aggregatedMcpUrl() {
        return gatewayBaseUrl() + AGGREGATED_MCP_PATH;
    }

    static String protectedResourceMetadataUrl(String restOfPath) {
        return gatewayBaseUrl() + PROTECTED_RESOURCE_METADATA_PATH + restOfPath;
    }

    /**
     * @return value of the {@code WWW-Authenticate} header of an unauthenticated request to the
     *     given path (path-insertion form of RFC 9728)
     */
    static String metadataChallenge(String path) {
        return "Bearer resource_metadata=\"" + gatewayBaseUrl() + PROTECTED_RESOURCE_METADATA_PATH + path + "\"";
    }

    static String toolsCall(String id, String tool, String argumentsJson) {
        return "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"method\":\"tools/call\",\"params\":{\"name\":\""
            + tool + "\",\"arguments\":" + argumentsJson + "}}";
    }

    static String toolsCall(String id, String tool) {
        return toolsCall(id, tool, "{}");
    }

    /**
     * Opens a session of the MCP endpoint at the given URL: {@code initialize} and the
     * {@code notifications/initialized} acknowledgement.
     *
     * @return the {@code Mcp-Session-Id} issued by the server
     */
    static String newSession(String jwt, String url) {
        String sessionId = initialize(jwt, url);
        postMcp(jwt, url, sessionId, INITIALIZED_NOTIFICATION, Map.of())
            .then()
            .statusCode(202);
        return sessionId;
    }

    /**
     * Sends {@code initialize} to the MCP endpoint at the given URL.
     *
     * @return the {@code Mcp-Session-Id} issued by the server
     */
    static String initialize(String jwt, String url) {
        return given()
            .cookie(SecurityUtils.COOKIE_NAME, jwt)
            .contentType(ContentType.JSON)
            .body(INITIALIZE)
        .when()
            .post(url)
        .then()
            .statusCode(200)
            .body("jsonrpc", is("2.0"))
            .body("result.protocolVersion", is(PROTOCOL_VERSION))
            .header(SESSION_ID_HEADER, not(emptyOrNullString()))
            .extract().header(SESSION_ID_HEADER);
    }

    static Response postMcp(String jwt, String url, String sessionId, String body, Map<String, String> headers) {
        var request = given()
            .cookie(SecurityUtils.COOKIE_NAME, jwt)
            .contentType(ContentType.JSON)
            .header(SESSION_ID_HEADER, sessionId)
            .header(PROTOCOL_VERSION_HEADER, PROTOCOL_VERSION);
        headers.forEach(request::header);
        return request
            .body(body)
        .when()
            .post(url);
    }

    static Response deleteSession(String jwt, String url, String sessionId) {
        return given()
            .cookie(SecurityUtils.COOKIE_NAME, jwt)
            .header(SESSION_ID_HEADER, sessionId)
        .when()
            .delete(url);
    }

    /**
     * Calls the {@code whoami} tool and returns the JSON document it answers with: the names of
     * the HTTP request headers the mock server received and the value of the
     * {@code X-Zowe-Agent-Id} header.
     */
    static Response whoamiCall(String jwt, String url, String sessionId, Map<String, String> headers) {
        return postMcp(jwt, url, sessionId, toolsCall("4", "whoami"), headers);
    }

}
