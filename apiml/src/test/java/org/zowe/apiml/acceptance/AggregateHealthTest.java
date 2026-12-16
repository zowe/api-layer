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

import java.util.List;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.apache.http.HttpStatus.SC_OK;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Modulith counterpart of the removed health tests of the standalone services ({@code GatewayHealthIndicatorTest},
 * {@code ProtectedHealthEndpointTest}, {@code ApiCatalogHealthIndicatorTest}, {@code CachingHealthIndicatorTest}).
 * <p>
 * The modulith exposes one aggregate {@code /application/health} on both connectors. This test checks which
 * contributors are wired into it:
 * <ul>
 *     <li>{@code gateway} - discovery, local ZAAS and API Catalog shown as details, with the instance counts,</li>
 *     <li>{@code zaas} - the authentication provider state,</li>
 *     <li>{@code infinispan} - the embedded caching storage,</li>
 *     <li>{@code discoveryComposite} - the Eureka registry with the locally registered modulith services.</li>
 * </ul>
 * The standalone {@code ApiCatalogHealthIndicator} and {@code CachingHealthIndicator} classes no longer exist and the
 * standalone discovery health report ({@code DiscoveryServiceHealthIndicator}) is not published by the modulith:
 * it looked for a ZAAS instance in the registry, which the modulith does not register because ZAAS is local.
 * The DOWN propagation is covered by {@link AggregateHealthDownPropagationTest}.
 */
@AcceptanceTest
@TestPropertySource(properties = {
    "apiml.health.protected=false",
    "apiml.security.auth.provider=dummy"
})
class AggregateHealthTest extends AcceptanceTestWithBasePath {

    private static final String HEALTH_PATH = "/application/health";

    private static final String DISCOVERY_BASE_PATH = "https://localhost:" + DISCOVERY_PORT;

    @Test
    void whenHealthRequested_thenAggregateAndAllComponentsAreUp() {
        Response response = given()
        .when()
            .get(basePath + HEALTH_PATH);

        assertEquals(SC_OK, response.statusCode());
        assertEquals("UP", response.jsonPath().getString("status"));

        Map<String, Object> components = response.jsonPath().getMap("components");
        assertTrue(components.keySet().containsAll(
            List.of("gateway", "zaas", "infinispan", "discoveryComposite")));
        assertFalse(components.containsKey("discoveryService"),
            "The standalone discovery health report must not be published by the modulith");
        components.forEach((name, body) -> assertEquals("UP", ((Map<?, ?>) body).get("status"),
            "Unexpected status of the health component " + name));

        assertEquals("UP", response.jsonPath().getString("components.gateway.details.discovery"));
        assertEquals("UP", response.jsonPath().getString("components.gateway.details.zaas"));
        assertEquals("UP", response.jsonPath().getString("components.gateway.details.apicatalog"));
        assertTrue(response.jsonPath().getInt("components.gateway.details.gatewayCount") >= 1);
        assertTrue(response.jsonPath().getInt("components.gateway.details.zaasCount") >= 1);

        assertEquals("UP", response.jsonPath().getString("components.zaas.details.auth"));

        assertEquals("RUNNING",
            response.jsonPath().getString("components.infinispan.details.infinispan.status"));
        assertEquals("standalone", response.jsonPath().getString("components.infinispan.details.infinispan.mode"));
        assertEquals("RUNNING",
            response.jsonPath().getString("components.infinispan.details.infinispan.caches.zoweCache"));

        assertEquals("UP", response.jsonPath().getString("components.discoveryComposite.components.eureka.status"));
        assertEquals(1, response.jsonPath().getInt(
            "components.discoveryComposite.components.eureka.details.applications.gateway"));
        assertEquals(1, response.jsonPath().getInt(
            "components.discoveryComposite.components.eureka.details.applications.discovery"));
        assertEquals(1, response.jsonPath().getInt(
            "components.discoveryComposite.components.eureka.details.applications.apicatalog"));
        assertEquals(1, response.jsonPath().getInt(
            "components.discoveryComposite.components.eureka.details.applications.cachingservice"));
    }

    @Test
    void whenHealthRequestedOnDiscoveryConnector_thenSameAggregateIsUp() {
        given()
        .when()
            .get(DISCOVERY_BASE_PATH + HEALTH_PATH)
        .then()
            .statusCode(SC_OK)
            .body("status", equalTo("UP"))
            .body("components.gateway.status", equalTo("UP"))
            .body("components.zaas.status", equalTo("UP"))
            .body("components.infinispan.status", equalTo("UP"));
    }

}
