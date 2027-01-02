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

import io.restassured.RestAssured;
import org.apache.http.HttpStatus;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.boot.test.web.server.LocalServerPort;

import static io.restassured.RestAssured.given;

@AcceptanceTest
class ApiCatalogUiSecurityHeaderTest {

    private static final String X_FRAME_OPTIONS = "X-Frame-Options";
    private static final String X_CONTENT_TYPE_OPTIONS = "X-Content-Type-Options";
    private static final String SAMEORIGIN = "SAMEORIGIN";
    private static final String DEFAULT_SRC_SELF = "default-src 'self'";
    private static final String CONTENT_SECURITY_POLICY = "Content-Security-Policy";

    @LocalServerPort
    private int port;

    @BeforeEach
    void setUp() {
        RestAssured.useRelaxedHTTPSValidation();
    }

    @Test
    void shouldReturnContentSecurityPolicyHeaderForUiIndex() {
        given().
        when()
            .get("https://localhost:" + port + "/apicatalog/ui/v1/index.html")
        .then()
            .statusCode(HttpStatus.SC_OK)
            .header("Strict-Transport-Security", "max-age=31536000; includeSubDomains")
            .header(CONTENT_SECURITY_POLICY, Matchers.containsString(DEFAULT_SRC_SELF))
            .header(X_FRAME_OPTIONS, Matchers.equalTo(SAMEORIGIN))
            .header(X_CONTENT_TYPE_OPTIONS, Matchers.equalTo("nosniff"));
    }

    @Test
    void shouldReturnContentSecurityPolicyHeaderForRoot() {
        given().
        when()
            .get("https://localhost:" + port + "/")
        .then()
            .statusCode(HttpStatus.SC_OK)
            .contentType(Matchers.containsString("text/html"))
            .header("Cache-Control", Matchers.equalTo("no-store, must-revalidate, private"))
            .header("Strict-Transport-Security", "max-age=31536000; includeSubDomains")
            .header(CONTENT_SECURITY_POLICY, Matchers.containsString(DEFAULT_SRC_SELF))
            .header(X_FRAME_OPTIONS, Matchers.equalTo(SAMEORIGIN))
            .header(X_CONTENT_TYPE_OPTIONS, Matchers.equalTo("nosniff"));
    }

}
