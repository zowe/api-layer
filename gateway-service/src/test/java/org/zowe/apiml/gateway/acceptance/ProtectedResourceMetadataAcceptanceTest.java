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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.context.TestPropertySource;
import org.zowe.apiml.gateway.MockService;
import org.zowe.apiml.gateway.acceptance.common.AcceptanceTestWithMockServices;
import org.zowe.apiml.gateway.acceptance.common.MicroservicesAcceptanceTest;
import org.zowe.apiml.mcp.McpServiceMetadata;

import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;

@MicroservicesAcceptanceTest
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

    private void registerMcpService() {
        mockService(SERVICE_ID).scope(MockService.Scope.TEST)
            .additionalMetadata(Map.of(
                McpServiceMetadata.MCP_ENABLED, "true",
                "apiml.service.title", "MCP Tools"
            ))
            .addEndpoint("/mcpservice/tools").responseCode(200).and().start();
    }

    @Test
    void givenMcpService_whenGetMetadataWithoutCredentials_thenReturnExactMetadata() {
        registerMcpService();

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
    void givenMcpService_whenGetMetadataForServiceRoot_thenResourceIsServiceRoot() {
        registerMcpService();

        given()
        .when()
            .get(basePath + "/.well-known/oauth-protected-resource/" + SERVICE_ID)
        .then()
            .statusCode(200)
            .contentType(ContentType.JSON)
            .body("resource", is(normalizedExternalUrl() + "/" + SERVICE_ID))
            .body("resource_name", is("MCP Tools"));
    }

    @Test
    void givenUnknownService_whenGetMetadata_thenReturn404() {
        given()
        .when()
            .get(basePath + "/.well-known/oauth-protected-resource/unknown/api/v1/tools")
        .then()
            .statusCode(404);
    }

    @Test
    void givenNonMcpService_whenGetMetadata_thenReturn404() {
        mockService("ordinaryservice").scope(MockService.Scope.TEST)
            .additionalMetadata(Map.of("apiml.service.title", "Ordinary Service"))
            .addEndpoint("/ordinaryservice/tools").responseCode(200).and().start();

        given()
        .when()
            .get(basePath + "/.well-known/oauth-protected-resource/ordinaryservice/api/v1/tools")
        .then()
            .statusCode(404);
    }

}
