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

import io.restassured.response.Response;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.zowe.apiml.security.common.auth.saf.SafResourceAccessVerifying;
import org.zowe.apiml.zaas.security.mapping.AuthenticationMapper;

import static io.restassured.RestAssured.given;
import static org.apache.http.HttpStatus.SC_FORBIDDEN;
import static org.apache.http.HttpStatus.SC_NO_CONTENT;
import static org.apache.http.HttpStatus.SC_UNAUTHORIZED;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SAF resource access check through the modulith gateway ({@code /gateway/auth/check}, the ZAAS
 * {@code /zaas/auth/check} endpoint of the standalone service).
 * <p>
 * The endpoint is protected by the x509 security chain: without a client certificate the request is rejected by the
 * security filter chain, with a client certificate mapped to a mainframe user the request is granted (204) or denied
 * (401 with the unauthorized message) depending on the SAF resource access verifier.
 * <p>
 * Note: x509 client certificate authentication is disabled by default in the acceptance-test profile
 * ({@code apiml.security.x509.enabled=false}), so the test enables it and mocks the certificate mapper and the SAF
 * resource access verifier.
 */
@AcceptanceTest
@TestPropertySource(properties = {
    "apiml.security.x509.enabled=true"
})
class SafResourceAccessCheckTest extends AcceptanceTestWithMockServices {

    private static final String CHECK_PATH = "/gateway/auth/check";
    private static final String USERNAME = "USER";
    private static final String RESOURCE_CLASS = "ZOWE";
    private static final String RESOURCE_NAME = "APIML.SERVICES";
    private static final String ACCESS_LEVEL = "READ";
    private static final String BODY = """
        {
          "resourceClass": "ZOWE",
          "resourceName": "APIML.SERVICES",
          "accessLevel": "READ"
        }
        """;

    @MockitoBean(name = "x509Mapper")
    private AuthenticationMapper x509Mapper;

    @MockitoBean(name = "safResourceAccessVerifying")
    private SafResourceAccessVerifying safResourceAccessVerifying;

    @Test
    void givenNoClientCertificate_whenCallingSafCheck_thenForbidden() {
        given()
            .contentType("application/json")
            .body(BODY)
        .when()
            .post(basePath + CHECK_PATH)
        .then()
            .statusCode(SC_FORBIDDEN);

        verify(safResourceAccessVerifying, never()).hasSafResourceAccess(any(), any(), any(), any());
    }

    @Test
    void givenUnmappedClientCertificate_whenCallingSafCheck_thenUnauthorized() {
        when(x509Mapper.mapToMainframeUserId(any())).thenReturn(null);

        Response response = given()
            .config(ClientCertificateConfig.forAlias("unknownuser"))
            .contentType("application/json")
            .body(BODY)
        .when()
            .post(basePath + CHECK_PATH)
        .then()
            .statusCode(SC_UNAUTHORIZED)
            .extract().response();

        assertTrue(response.asString().isEmpty() || !response.asString().contains("USER"),
            "an unmapped certificate must not produce a mapped user, unexpected body: " + response.asString());
        verify(safResourceAccessVerifying, never()).hasSafResourceAccess(any(), any(), any(), any());
    }

    @Test
    void givenMappedClientCertificateWithSafAccess_whenCallingSafCheck_thenNoContent() {
        when(x509Mapper.mapToMainframeUserId(any())).thenReturn(USERNAME);
        when(safResourceAccessVerifying.hasSafResourceAccess(any(), eq(RESOURCE_CLASS), eq(RESOURCE_NAME), eq(ACCESS_LEVEL)))
            .thenReturn(true);

        given()
            .config(ClientCertificateConfig.forAlias("user"))
            .contentType("application/json")
            .body(BODY)
        .when()
            .post(basePath + CHECK_PATH)
        .then()
            .statusCode(SC_NO_CONTENT);

        verify(safResourceAccessVerifying).hasSafResourceAccess(
            org.mockito.ArgumentMatchers.argThat(authentication ->
                authentication != null && USERNAME.equals(authentication.getPrincipal())),
            eq(RESOURCE_CLASS), eq(RESOURCE_NAME), eq(ACCESS_LEVEL));
    }

    @Test
    void givenMappedClientCertificateWithoutSafAccess_whenCallingSafCheck_thenUnauthorized() {
        when(x509Mapper.mapToMainframeUserId(any())).thenReturn(USERNAME);
        when(safResourceAccessVerifying.hasSafResourceAccess(any(), eq(RESOURCE_CLASS), eq(RESOURCE_NAME), eq(ACCESS_LEVEL)))
            .thenReturn(false);

        given()
            .config(ClientCertificateConfig.forAlias("user"))
            .contentType("application/json")
            .body(BODY)
        .when()
            .post(basePath + CHECK_PATH)
        .then()
            .statusCode(SC_UNAUTHORIZED)
            .body("messages[0].messageKey", is("org.zowe.apiml.security.unauthorized"));

        verify(safResourceAccessVerifying).hasSafResourceAccess(
            org.mockito.ArgumentMatchers.argThat(authentication ->
                authentication != null && USERNAME.equals(authentication.getPrincipal())),
            eq(RESOURCE_CLASS), eq(RESOURCE_NAME), eq(ACCESS_LEVEL));
    }

}
