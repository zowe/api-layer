/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.integration.ha;

import io.restassured.RestAssured;
import io.restassured.response.Response;
import io.restassured.response.ValidatableResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.util.TestWithStartedInstances;
import org.zowe.apiml.util.categories.HATest;
import org.zowe.apiml.util.config.ApiCatalogServiceConfiguration;
import org.zowe.apiml.util.config.ConfigReader;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static io.restassured.RestAssured.given;
import static org.apache.http.HttpStatus.SC_OK;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.zowe.apiml.util.SecurityUtils.COOKIE_NAME;
import static org.zowe.apiml.util.SecurityUtils.gatewayToken;
import static org.zowe.apiml.util.SecurityUtils.getConfiguredSslConfig;

/**
 * Verifies that every API ML modulith node serves the same API Catalog content.
 * <p>
 * Each modulith node runs its own API Catalog instance fed by its own Discovery service, so the
 * dashboard tiles may only be consistent if the Discovery data is replicated between the nodes.
 * This replaces ApiCatalogMultipleInstancesTest, which expected more than one standalone API Catalog
 * per API ML installation and was disabled for the modulith.
 */
@HATest
class ModulithApiCatalogConsistencyTest implements TestWithStartedInstances {

    private static final String CONTAINERS_ENDPOINT = "/apicatalog/api/v1/containers";
    private static final String API_MEDIATION_LAYER_TILE = "apimediationlayer";
    private static final String DISCOVERABLE_CLIENT_TILE = "cademoapps";

    private final ApiCatalogServiceConfiguration catalogConfiguration = ConfigReader.environmentConfiguration().getApiCatalogServiceConfiguration();
    private final List<String> catalogHosts = Arrays.asList(catalogConfiguration.getHost().split(","));

    private String apiToken;

    @BeforeEach
    void setUp() {
        RestAssured.useRelaxedHTTPSValidation();
        RestAssured.config = RestAssured.config().sslConfig(getConfiguredSslConfig());
        apiToken = gatewayToken();
    }

    @Nested
    class GivenMultipleApiCatalogInstances {

        @Test
        void whenRequestingContainers_thenEveryNodeReturnsTheSameTiles() {
            assumeTrue(catalogHosts.size() > 1, "Test expected more than one API Catalog instance");

            List<Set<String>> containerIdsPerNode = new ArrayList<>();
            for (String host : catalogHosts) {
                List<Map<String, Object>> containers = getContainers(host).jsonPath().getList("$");
                containerIdsPerNode.add(containers.stream()
                    .map(container -> String.valueOf(container.get("id")))
                    .collect(Collectors.toSet()));
            }

            Set<String> expected = containerIdsPerNode.get(0);
            assertThat(expected, hasItems(API_MEDIATION_LAYER_TILE, DISCOVERABLE_CLIENT_TILE));
            for (Set<String> containerIds : containerIdsPerNode) {
                assertThat("All API Catalog instances must list the same containers", containerIds, is(expected));
            }
        }

        @Test
        void whenRequestingContainers_thenApiMediationLayerTileIsUpOnEveryNode() {
            assumeTrue(catalogHosts.size() > 1, "Test expected more than one API Catalog instance");

            for (String host : catalogHosts) {
                List<Map<String, Object>> containers = getContainers(host).jsonPath().getList("$");
                String status = containers.stream()
                    .filter(container -> API_MEDIATION_LAYER_TILE.equals(container.get("id")))
                    .map(container -> String.valueOf(container.get("status")))
                    .findFirst()
                    .orElse(null);

                assertThat("API Mediation Layer tile must be UP on " + host, status, is("UP"));
            }
        }

        @Test
        void whenRequestingDiscoverableClientTile_thenEveryNodeServesItsServices() {
            assumeTrue(catalogHosts.size() > 1, "Test expected more than one API Catalog instance");

            for (String host : catalogHosts) {
                getContainers(host, "/" + DISCOVERABLE_CLIENT_TILE)
                    .statusCode(SC_OK)
                    .body("[0].id", is(DISCOVERABLE_CLIENT_TILE))
                    .body("[0].services", not(empty()));
            }
        }
    }

    private Response getContainers(String host) {
        return getContainers(host, "")
            .statusCode(SC_OK)
            .extract().response();
    }

    private ValidatableResponse getContainers(String host, String suffix) {
        String url = String.format("%s://%s:%d%s%s", catalogConfiguration.getScheme(), host, catalogConfiguration.getPort(), CONTAINERS_ENDPOINT, suffix);
        return given()
            .cookie(COOKIE_NAME, apiToken)
        .when()
            .get(url)
        .then();
    }
}
