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

import org.junit.jupiter.api.Test;
import org.zowe.apiml.security.common.login.LoginRequest;

import static io.restassured.RestAssured.given;
import static io.restassured.http.ContentType.JSON;
import static org.apache.http.HttpStatus.SC_FORBIDDEN;
import static org.apache.http.HttpStatus.SC_UNAUTHORIZED;

/**
 * Refresh of an access token (Personal Access Token) through the modulith gateway.
 * <p>
 * The endpoint replaces the ZAAS {@code /zaas/api/v1/auth/refresh} endpoint and requires a client certificate
 * (x509 authentication) of the token owner. Without a client certificate the request is forbidden, and with a
 * client certificate but without a token the request is unauthorized.
 */
@AcceptanceTest
class RefreshEndpointTest extends AcceptanceTestWithBasePath {

    private static final String REFRESH_PATH = "/gateway/api/v1/auth/refresh";
    private static final String USERNAME = "USER";
    private static final char[] PASSWORD = "validPassword".toCharArray();

    @Test
    void noClientCertificateGivesForbidden() {
        given()
        .when()
            .post(basePath + REFRESH_PATH)
        .then()
            .statusCode(SC_FORBIDDEN);
    }

    @Test
    void clientCertificateWithoutTokenGivesUnauthorized() {
        given()
            .config(ClientCertificateConfig.forAlias("apimtst"))
            .contentType(JSON)
            .body(new LoginRequest(USERNAME, PASSWORD))
        .when()
            .post(basePath + REFRESH_PATH)
        .then()
            .statusCode(SC_UNAUTHORIZED);
    }

}
