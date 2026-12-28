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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.zowe.apiml.auth.AuthenticationScheme;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.gateway.McpOidcAssertions;
import org.zowe.apiml.gateway.MockService;
import org.zowe.apiml.gateway.acceptance.common.AcceptanceTestWithMockServices;
import org.zowe.apiml.gateway.acceptance.common.MicroservicesAcceptanceTest;
import org.zowe.apiml.mcp.McpServiceMetadata;
import org.zowe.apiml.zaas.ZaasTokenResponse;

import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;

@MicroservicesAcceptanceTest
@TestPropertySource(properties = {"apiml.features.mcp.enabled=true", "apiml.security.oidc.issuer=" + McpFailClosedAcceptanceTest.ISSUER})
class McpFailClosedAcceptanceTest extends AcceptanceTestWithMockServices {

    static final String ISSUER = "https://idp.example.com/realms/zowe";

    private static final String MCP_SERVICE_ID = "mcpservice";
    private static final String ORDINARY_SERVICE_ID = "ordinaryservice";

    @Value("${apiml.service.externalUrl}")
    private String externalUrl;

    private String normalizedExternalUrl() {
        while (externalUrl.endsWith("/")) {
            externalUrl = externalUrl.substring(0, externalUrl.length() - 1);
        }
        return externalUrl;
    }

    private String expectedMetadataUrl(String serviceId, String restOfPath) {
        return "Bearer resource_metadata=\"" + normalizedExternalUrl()
            + "/.well-known/oauth-protected-resource/" + serviceId + restOfPath + "\"";
    }

    private MockService mcpService() {
        return mockService(MCP_SERVICE_ID).scope(MockService.Scope.TEST)
            .authenticationScheme(AuthenticationScheme.ZOWE_JWT)
            .additionalMetadata(Map.of(McpServiceMetadata.MCP_ENABLED, "true"))
            .addEndpoint("/mcpservice/test").responseCode(200)
            .and().start();
    }

    private MockService failZaas() {
        return mockService("zaas").scope(MockService.Scope.TEST)
            .addEndpoint("/zaas/scheme/zoweJwt").responseCode(401)
            .and().start();
    }

    @Test
    void headerRouteUsesRegisteredServiceForDiscoveryAfterAuthenticationFails() {
        failZaas();
        MockService service = mcpService();
        String challenge = given()
            .header("X-Forward-To", MCP_SERVICE_ID + "/next")
            .header(HttpHeaders.AUTHORIZATION, "Bearer invalid-token")
            .get(basePath + "/api/v1/tools")
        .then()
            .statusCode(401)
            .header(HttpHeaders.WWW_AUTHENTICATE, is(expectedMetadataUrl(MCP_SERVICE_ID, "/api/v1/tools")))
            .extract().header(HttpHeaders.WWW_AUTHENTICATE);

        String metadataPath = challenge.substring(challenge.indexOf("/.well-known/"), challenge.length() - 1);
        given().get(basePath + metadataPath).then()
            .statusCode(200)
            .body("resource", is(normalizedExternalUrl() + "/mcpservice/api/v1/tools"));
        assertEquals(0, service.getCounter());
    }

    @Test
    void headerRouteDoesNotDuplicateExistingServicePrefix() {
        mcpService();
        given().header("X-Forward-To", MCP_SERVICE_ID)
            .get(basePath + "/mcpservice/api/v1/test").then()
            .statusCode(401)
            .header(HttpHeaders.WWW_AUTHENTICATE, is(expectedMetadataUrl(MCP_SERVICE_ID, "/api/v1/test")));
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
    void givenMcpService_whenNoCredential_thenReturn401WithWwwAuthenticateAndDoNotForward() {
        MockService service = mcpService();

        given()
        .when()
            .get(basePath + "/mcpservice/api/v1/test")
        .then()
            .statusCode(401)
            .header(HttpHeaders.WWW_AUTHENTICATE, is(expectedMetadataUrl(MCP_SERVICE_ID, "/api/v1/test")));

        assertEquals(0, service.getCounter());
    }

    @Test
    void givenMcpServiceAndFailingScheme_whenInvalidCredential_thenReturn401AndDoNotForward() {
        MockService zaas = failZaas();
        MockService service = mcpService();

        given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer invalid-token")
        .when()
            .get(basePath + "/mcpservice/api/v1/test")
        .then()
            .statusCode(401)
            .header(HttpHeaders.WWW_AUTHENTICATE, is(expectedMetadataUrl(MCP_SERVICE_ID, "/api/v1/test")));

        assertEquals(1, zaas.getCounter());
        assertEquals(0, service.getCounter());
    }

    @Test
    void givenMcpService_whenZaasIgnoresResource_thenChallengeWithoutForwarding() throws Exception {
        mockService("zaas").scope(MockService.Scope.TEST)
            .addEndpoint("/zaas/scheme/zoweJwt").responseCode(200)
            .bodyJson(ZaasTokenResponse.builder().cookieName("token_cookie").token("jwt").build())
            .and().start();
        MockService service = mcpService();

        given().header(HttpHeaders.AUTHORIZATION, "Bearer token").get(basePath + "/mcpservice/api/v1/test")
            .then().statusCode(401)
            .header(HttpHeaders.WWW_AUTHENTICATE, is(expectedMetadataUrl(MCP_SERVICE_ID, "/api/v1/test")));
        assertEquals(0, service.getCounter());
    }

    @Test
    void givenValidTokenWithoutSafMapping_thenForbidWithoutChallengeOrForwarding() {
        Headers headers = new Headers();
        headers.add(ApimlConstants.HEADER_OIDC_TOKEN, "valid-token");
        headers.add(ApimlConstants.AUTH_FAIL_HEADER, "No mainframe identity found.");
        mockService("zaas").scope(MockService.Scope.TEST)
            .addEndpoint("/zaas/scheme/zoweJwt").responseCode(401).headers(headers).and().start();
        MockService service = mcpService();

        given().header(HttpHeaders.AUTHORIZATION, "Bearer valid-token").get(basePath + "/mcpservice/api/v1/test")
            .then().statusCode(403).header(HttpHeaders.WWW_AUTHENTICATE, nullValue());
        assertEquals(0, service.getCounter());
    }

    @Test
    void givenMcpService_whenAuthenticationSucceeds_thenForwardToService() throws Exception {
        String resource = normalizedExternalUrl() + "/mcpservice/api/v1/test";
        Headers headers = new Headers();
        headers.add(ApimlConstants.HEADER_MCP_RESOURCE, resource);
        MockService zaas = mockService("zaas").scope(MockService.Scope.TEST)
            .addEndpoint("/zaas/scheme/zoweJwt").responseCode(200).headers(headers)
            .assertion(exchange -> assertEquals(java.util.List.of(resource),
                exchange.getRequestHeaders().get(ApimlConstants.HEADER_MCP_RESOURCE)))
            .bodyJson(ZaasTokenResponse.builder().cookieName("token_cookie").token("jwt").build())
            .and().start();
        MockService service = mcpService();

        given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer valid-token")
            .header(ApimlConstants.HEADER_MCP_RESOURCE, "https://wrong.example")
        .when()
            .get(basePath + "/mcpservice/api/v1/test")
        .then()
            .statusCode(200);

        assertEquals(1, zaas.getCounter());
        assertEquals(1, service.getCounter());
    }

    @Test
    void givenNonMcpService_whenNoCredential_thenBehaveAsBefore() {
        failZaas();
        MockService service = mockService(ORDINARY_SERVICE_ID).scope(MockService.Scope.TEST)
            .authenticationScheme(AuthenticationScheme.ZOWE_JWT)
            .addEndpoint("/ordinaryservice/test").responseCode(200).and().start();

        given()
        .when()
            .get(basePath + "/ordinaryservice/api/v1/test")
        .then()
            .statusCode(200)
            .header(ApimlConstants.AUTH_FAIL_HEADER, notNullValue())
            .header(HttpHeaders.WWW_AUTHENTICATE, nullValue());

        assertEquals(1, service.getCounter());
    }

    @Test
    void givenNonMcpServiceAndFailingScheme_whenInvalidCredential_thenBehaveAsBefore() {
        failZaas();
        MockService service = mockService(ORDINARY_SERVICE_ID).scope(MockService.Scope.TEST)
            .authenticationScheme(AuthenticationScheme.ZOWE_JWT)
            .addEndpoint("/ordinaryservice/test").responseCode(200)
            .assertion(he -> assertEquals("Bearer invalid-token", he.getRequestHeaders().getFirst(HttpHeaders.AUTHORIZATION)))
            .and().start();

        given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer invalid-token")
        .when()
            .get(basePath + "/ordinaryservice/api/v1/test")
        .then()
            .statusCode(200)
            .header(ApimlConstants.AUTH_FAIL_HEADER, notNullValue())
            .header(HttpHeaders.WWW_AUTHENTICATE, nullValue());

        assertEquals(1, service.getCounter());
    }

}
