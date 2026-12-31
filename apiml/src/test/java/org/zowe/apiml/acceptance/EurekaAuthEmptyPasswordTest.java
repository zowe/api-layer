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
 * An empty {@code apiml.discovery.password} means the credential is not configured, so the DISABLED-mode basic
 * authentication fallback rejects every request instead of accepting an empty password.
 */
@AcceptanceTest
@TestPropertySource(properties = {
    "apiml.security.ssl.verifySslCertificatesOfServices=false",
    "apiml.discovery.userid=user",
    "apiml.discovery.password="
})
class EurekaAuthEmptyPasswordTest extends AcceptanceTestWithBasePath {

    @Test
    void givenAConfiguredUseridAndAnEmptyPassword_whenBasicAuthIsSent_thenItIsRejected() {
        String credentials = "user:";

        given()
            .when()
            .header("Authorization", "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes()))
            .get("https://localhost:" + DISCOVERY_PORT + "/eureka/apps")
            .then()
            .statusCode(401);
    }

}
