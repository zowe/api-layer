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
import org.springframework.test.context.TestPropertySource;

import java.util.Base64;

import static io.restassured.RestAssured.given;

/**
 * The registry basic authentication fallback belongs to the DISABLED certificate mode only. With certificate
 * verification enabled the credentials may be configured for other purposes, yet the registry path accepts a
 * client certificate and never a basic authentication header.
 */
@AcceptanceTest
@TestPropertySource(properties = {
    "apiml.security.ssl.verifySslCertificatesOfServices=true",
    "apiml.discovery.userid=user",
    "apiml.discovery.password=apiml-secret"
})
class EurekaAuthStrictModeTest extends AcceptanceTestWithBasePath {

    @Test
    void givenCertificateVerificationEnabled_whenBasicAuthIsSentToTheRegistry_thenItIsRejected() {
        String credentials = "user:apiml-secret";

        given()
            .when()
            .header("Authorization", "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes()))
            .get("https://localhost:" + DISCOVERY_PORT + "/eureka/apps")
            .then()
            .statusCode(403);
    }

}
