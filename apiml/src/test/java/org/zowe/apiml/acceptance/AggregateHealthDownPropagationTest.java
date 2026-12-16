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

import static io.restassured.RestAssured.given;
import static org.apache.http.HttpStatus.SC_SERVICE_UNAVAILABLE;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Modulith counterpart of the DOWN cases of the removed {@code GatewayHealthIndicatorTest} and
 * {@code ProtectedHealthEndpointTest}.
 * <p>
 * With the default z/OSMF authentication provider and no z/OSMF registered in the modulith registry, the
 * authentication dependent health contributors ({@code zaas} and {@code gateway}) report DOWN while discovery,
 * API Catalog, caching storage and the Eureka registry stay UP. The DOWN status has to propagate into the
 * aggregate status and the {@code 503} answer of {@code /application/health}.
 */
@AcceptanceTest
@TestPropertySource(properties = {
    "apiml.health.protected=false"
})
class AggregateHealthDownPropagationTest extends AcceptanceTestWithBasePath {

    private static final String HEALTH_PATH = "/application/health";

    private static final String DISCOVERY_BASE_PATH = "https://localhost:" + DISCOVERY_PORT;

    @Test
    void whenAuthenticationProviderIsDown_thenDownPropagatesToTheAggregate() {
        Response response = given()
        .when()
            .get(basePath + HEALTH_PATH);

        assertEquals(SC_SERVICE_UNAVAILABLE, response.statusCode());
        assertEquals("DOWN", response.jsonPath().getString("status"));

        assertEquals("DOWN", response.jsonPath().getString("components.gateway.status"));
        assertEquals("UP", response.jsonPath().getString("components.gateway.details.discovery"));
        assertEquals("DOWN", response.jsonPath().getString("components.gateway.details.zaas"));
        assertEquals("UP", response.jsonPath().getString("components.gateway.details.apicatalog"));

        assertEquals("DOWN", response.jsonPath().getString("components.zaas.status"));
        assertEquals("DOWN", response.jsonPath().getString("components.zaas.details.auth"));

        assertEquals("UP", response.jsonPath().getString("components.infinispan.status"));
        assertEquals("UP", response.jsonPath().getString("components.discoveryComposite.status"));
        assertEquals("UP", response.jsonPath().getString("components.discoveryComposite.components.eureka.status"));

        given()
        .when()
            .get(DISCOVERY_BASE_PATH + HEALTH_PATH)
        .then()
            .statusCode(SC_SERVICE_UNAVAILABLE)
            .body("status", equalTo("DOWN"));
    }

}
