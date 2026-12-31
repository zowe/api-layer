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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.hasKey;

/**
 * When the health endpoint is explicitly left unprotected, an anonymous caller gets the public status
 * payload without the component details, even though the jar default keeps details for authorized callers.
 */
@AcceptanceTest
@TestPropertySource(properties = {
    "apiml.security.auth.provider=dummy",
    "apiml.health.protected=false",
    "management.endpoint.health.showDetails=when-authorized"
})
class HealthEndpointUnprotectedTest extends AcceptanceTestWithBasePath {

    @BeforeEach
    void setUp() {
        RestAssured.useRelaxedHTTPSValidation();
    }

    @Test
    void anonymousCallerGetsPublicHealthWithoutDetails() {
        given()
        .when()
            .get(basePath + "/application/health")
        .then()
            .statusCode(200)
            .body("status", equalTo("UP"))
            .body("$", not(hasKey("components")));
    }

}
