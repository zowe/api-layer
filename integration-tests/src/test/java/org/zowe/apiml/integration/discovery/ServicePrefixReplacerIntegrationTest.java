/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.integration.discovery;

import io.restassured.RestAssured;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.util.TestWithStartedInstances;
import org.zowe.apiml.util.categories.DiscoverableClientDependentTest;
import org.zowe.apiml.util.categories.ServiceIdPrefixReplacerTest;
import org.zowe.apiml.util.config.ConfigReader;
import org.zowe.apiml.util.http.HttpRequestUtils;
import org.zowe.apiml.util.requests.DiscoveryRequests;

import java.net.URI;

import static io.restassured.RestAssured.given;
import static java.util.concurrent.TimeUnit.MINUTES;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.apache.http.HttpStatus.SC_NOT_FOUND;
import static org.apache.http.HttpStatus.SC_OK;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

/**
 * Tests the service ID prefix replacer mechanism.
 * <p>
 * The modulith is started with {@code apiml.discovery.serviceIdPrefixReplacer: "discoverable*,sample"}
 * (see the CITestsServicePrefixReplacerModulith job in .github/workflows/integration-tests.yml), so the
 * discoverable client registers under the replaced service ID {@code sampleclient} and its routes are
 * exposed only under that ID.
 */
@DiscoverableClientDependentTest
@ServiceIdPrefixReplacerTest
class ServicePrefixReplacerIntegrationTest implements TestWithStartedInstances {
    public final static String GREETING = "/sampleclient/api/v1/greeting";

    private static final String ORIGINAL_SERVICE = "DISCOVERABLECLIENT";
    private static final String REPLACED_SERVICE = "SAMPLECLIENT";
    private static final String ORIGINAL_SERVICE_GREETING = "/discoverableclient/api/v1/greeting";

    private static final URI MEDIATION_CLIENT_URI = HttpRequestUtils.getUriFromGateway(GREETING);
    private static final URI ORIGINAL_SERVICE_GREETING_URI = HttpRequestUtils.getUriFromGateway(ORIGINAL_SERVICE_GREETING);

    private final DiscoveryRequests discoveryRequests = new DiscoveryRequests(
        ConfigReader.environmentConfiguration().getDiscoveryServiceConfiguration().getHost().split(",")[0]
    );

    @BeforeAll
    static void beforeClass() {
        RestAssured.useRelaxedHTTPSValidation();
    }

    @Nested
    class WhenIntegratingWithDiscoveryService {
        @Nested
        class GivenValidService {
            @Test
            void verifyRoutingThroughGateway() {
                await()
                    .atMost(5, MINUTES)
                    .pollDelay(0, SECONDS)
                    .pollInterval(1, SECONDS)
                    .until(ServicePrefixReplacerIntegrationTest.this::routingThroughGateway);
            }

            @Test
            void verifyRegisteredUnderReplacedServiceId() {
                await()
                    .atMost(5, MINUTES)
                    .pollDelay(0, SECONDS)
                    .pollInterval(1, SECONDS)
                    .until(() -> discoveryRequests.isApplicationRegistered(REPLACED_SERVICE));

                assertThat(
                    "The discoverable client must not stay registered under the original service ID",
                    discoveryRequests.isApplicationRegistered(ORIGINAL_SERVICE),
                    is(false)
                );
            }

            @Test
            void verifyOriginalServiceIdIsNotRouted() {
                await()
                    .atMost(5, MINUTES)
                    .pollDelay(0, SECONDS)
                    .pollInterval(1, SECONDS)
                    .until(() -> discoveryRequests.isApplicationRegistered(REPLACED_SERVICE));

                given()
                    .when()
                    .get(ServicePrefixReplacerIntegrationTest.ORIGINAL_SERVICE_GREETING_URI)
                    .then()
                    .statusCode(is(SC_NOT_FOUND));
            }
        }
    }

    private boolean routingThroughGateway() {
        try {
            given()
                .when()
                .get(ServicePrefixReplacerIntegrationTest.MEDIATION_CLIENT_URI)
                .then()
                .statusCode(is(SC_OK))
                .body("content", is("Hello, world!"));
            return true;
        } catch (AssertionError e) {
            return false;
        }
    }
}
