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

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.context.TestPropertySource;

import java.util.Base64;

import static io.restassured.RestAssured.given;

/**
 * With certificate verification disabled the registry falls back to HTTP basic authentication, but that fallback has
 * no built-in credentials: while the operator has not configured {@code apiml.discovery.userid} and
 * {@code apiml.discovery.password} every request has to be refused, including the formerly published
 * {@code eureka}/{@code password} pair.
 */
@AcceptanceTest
@TestPropertySource(properties = {
    "apiml.security.ssl.verifySslCertificatesOfServices=false",
    "apiml.discovery.userid=",
    "apiml.discovery.password="
})
class EurekaAuthDisabledWithoutCredentialsTest extends AcceptanceTestWithBasePath {

    @ParameterizedTest
    @CsvSource({
        "eureka:password, 401",
        "user:pass, 401",
        "eureka:, 401",
        "':', 401"
    })
    void givenNoConfiguredCredentials_whenBasicAuthIsSentToTheRegistry_thenItIsRejected(String credentials,
                                                                                       int statusCode) {
        given()
            .when()
            .header("Authorization", "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes()))
            .get("https://localhost:" + DISCOVERY_PORT + "/eureka/apps")
            .then()
            .statusCode(statusCode);
    }

}
