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
import org.zowe.apiml.auth.AuthenticationScheme;
import org.zowe.apiml.gateway.McpOidcAssertions;
import org.zowe.apiml.gateway.MockService;
import org.zowe.apiml.mcp.McpServiceMetadata;

import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;

@AcceptanceTest
@TestPropertySource(properties = {"apiml.features.mcp.enabled=true", ProtectedResourceMetadataAcceptanceTest.ISSUER_PROPERTY})
class ProtectedResourceMetadataAcceptanceTest extends AcceptanceTestWithMockServices {

    static final String ISSUER = "https://idp.example.com/realms/zowe";
    static final String ISSUER_PROPERTY = "apiml.security.oidc.issuer=" + ISSUER;

    private static final String SERVICE_ID = "mcpservice";

    @Value("${apiml.service.externalUrl}")
    private String externalUrl;

    private String normalizedExternalUrl() {
        while (externalUrl.endsWith("/")) {
            externalUrl = externalUrl.substring(0, externalUrl.length() - 1);
        }
        return externalUrl;
    }

    @Test
    void nativeOidcForwardsOnlyBearerCredentials() {
        McpOidcAssertions.assertBearerForwarding(mockService(McpOidcAssertions.SERVICE_ID), basePath);
    }

    @Test
    void nativeOidcChallengesMissingAndMalformedCredentials() {
        McpOidcAssertions.assertGatewayChallenges(mockService(McpOidcAssertions.SERVICE_ID), basePath, normalizedExternalUrl());
    }

    @Test
    void nativeOidcPreservesServiceRejection() {
        McpOidcAssertions.assertBackendChallenge(mockService(McpOidcAssertions.SERVICE_ID), basePath);
    }

    @Test
    void givenMcpService_whenGetMetadataWithoutCredentials_thenReturnExactMetadata() {
        mockService(SERVICE_ID).scope(MockService.Scope.TEST)
            .additionalMetadata(Map.of(
                McpServiceMetadata.MCP_ENABLED, "true",
                "apiml.service.title", "MCP Tools"
            ))
            .addEndpoint("/mcpservice/tools").responseCode(200).and().start();

        given()
        .when()
            .get(basePath + "/.well-known/oauth-protected-resource/" + SERVICE_ID + "/api/v1/tools")
        .then()
            .statusCode(200)
            .contentType(ContentType.JSON)
            .body("resource", is(normalizedExternalUrl() + "/" + SERVICE_ID + "/api/v1/tools"))
            .body("authorization_servers", contains(ISSUER))
            .body("bearer_methods_supported", contains("header"))
            .body("resource_name", is("MCP Tools"));
    }

    @Test
    void givenMcpService_whenNoCredential_thenReturn401WithWwwAuthenticateAndDoNotForward() {
        MockService service = mockService(SERVICE_ID).scope(MockService.Scope.TEST)
            .authenticationScheme(AuthenticationScheme.ZOWE_JWT)
            .additionalMetadata(Map.of(McpServiceMetadata.MCP_ENABLED, "true"))
            .addEndpoint("/mcpservice/test").responseCode(200).and().start();

        given()
        .when()
            .get(basePath + "/mcpservice/api/v1/test")
        .then()
            .statusCode(401)
            .header(HttpHeaders.WWW_AUTHENTICATE, is("Bearer resource_metadata=\"" + normalizedExternalUrl()
                + "/.well-known/oauth-protected-resource/" + SERVICE_ID + "/api/v1/test\""));

        assertEquals(0, service.getCounter());
    }

    @Test
    void givenNonMcpService_whenGetMetadata_thenReturn404() {
        mockService("ordinaryservice").scope(MockService.Scope.TEST)
            .addEndpoint("/ordinaryservice/tools").responseCode(200).and().start();

        given()
        .when()
            .get(basePath + "/.well-known/oauth-protected-resource/ordinaryservice/api/v1/tools")
        .then()
            .statusCode(404);
    }

}
