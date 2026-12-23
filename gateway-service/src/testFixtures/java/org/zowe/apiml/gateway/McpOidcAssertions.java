/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway;

import com.sun.net.httpserver.Headers;
import org.springframework.http.HttpHeaders;
import org.zowe.apiml.auth.AuthenticationScheme;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.gateway.mcp.McpAgentIdentity;
import org.zowe.apiml.mcp.McpServiceMetadata;

import java.util.List;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Exercises the same native OIDC contract in the standalone gateway and the modulith. */
public final class McpOidcAssertions {

    public static final String SERVICE_ID = "nativemcp";

    private McpOidcAssertions() {
    }

    private static MockService.MockServiceBuilder nativeService(MockService.MockServiceBuilder builder) {
        return builder.scope(MockService.Scope.TEST)
            .authenticationScheme(AuthenticationScheme.BYPASS)
            .additionalMetadata(Map.of(
                McpServiceMetadata.MCP_ENABLED, "true",
                McpServiceMetadata.MCP_AUTHENTICATION, "oidc"
            ));
    }

    public static void assertBearerForwarding(MockService.MockServiceBuilder builder, String basePath) {
        MockService service = nativeService(builder)
            .addEndpoint("/nativemcp/tools").responseCode(200)
            .assertion(exchange -> {
                var headers = exchange.getRequestHeaders();
                assertEquals(List.of("Bearer client-access-token"), headers.get(HttpHeaders.AUTHORIZATION));
                assertNull(headers.getFirst(ApimlConstants.HEADER_OIDC_TOKEN));
                assertNull(headers.getFirst(ApimlConstants.PAT_HEADER_NAME));
                assertNull(headers.getFirst(McpAgentIdentity.HEADER));
                assertEquals("session", headers.getFirst("Mcp-Session-Id"));
            }).and().start();

        given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer client-access-token")
            .header(ApimlConstants.HEADER_OIDC_TOKEN, "legacy")
            .header(ApimlConstants.PAT_HEADER_NAME, "other-credential")
            .header(McpAgentIdentity.HEADER, "caller-supplied")
            .header("Mcp-Session-Id", "session")
        .when()
            .get(basePath + "/nativemcp/api/v1/tools")
        .then()
            .statusCode(200);
        assertEquals(1, service.getCounter());
    }

    public static void assertGatewayChallenges(MockService.MockServiceBuilder builder, String basePath, String externalUrl) {
        MockService service = nativeService(builder).addEndpoint("/nativemcp/tools").responseCode(200).and().start();
        String path = "/nativemcp/api/v1/tools";
        String challenge = "Bearer resource_metadata=\"" + externalUrl + "/.well-known/oauth-protected-resource" + path + "\"";

        given().get(basePath + path).then()
            .statusCode(401).header(HttpHeaders.WWW_AUTHENTICATE, is(challenge));
        given().header(HttpHeaders.AUTHORIZATION, "Bearer malformed token")
            .header("X-Forward-To", SERVICE_ID)
            .get(basePath + "/api/v1/tools").then()
            .statusCode(401).header(HttpHeaders.WWW_AUTHENTICATE, is(challenge));
        assertEquals(0, service.getCounter());
    }

    public static void assertBackendChallenge(MockService.MockServiceBuilder builder, String basePath) {
        String challenge = "Bearer error=\"invalid_token\"";
        Headers headers = new Headers();
        headers.add(HttpHeaders.WWW_AUTHENTICATE, challenge);
        MockService service = nativeService(builder)
            .addEndpoint("/nativemcp/tools").responseCode(401).headers(headers).and().start();

        given().header(HttpHeaders.AUTHORIZATION, "Bearer expired-token")
            .get(basePath + "/nativemcp/api/v1/tools").then()
            .statusCode(401).header(HttpHeaders.WWW_AUTHENTICATE, is(challenge));
        assertEquals(1, service.getCounter());
    }
}
