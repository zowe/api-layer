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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.util.categories.ChaoticHATest;
import org.zowe.apiml.util.requests.Apps;
import org.zowe.apiml.util.requests.Endpoints;
import org.zowe.apiml.util.requests.JsonResponse;
import org.zowe.apiml.util.requests.ha.HADiscoveryRequests;
import org.zowe.apiml.util.requests.ha.HAGatewayRequests;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.apache.http.HttpStatus.SC_OK;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.zowe.apiml.util.SecurityUtils.getConfiguredSslConfig;

/**
 * Verifies the behaviour of the API ML modulith when one of the nodes is stopped.
 * <p>
 * In the modulith, stopping a node stops the gateway, the Discovery service and the other services of
 * that node together. The remaining nodes must keep the registered southbound services and must still
 * be able to route requests to them.
 * <p>
 * This test is destructive (it shuts down the first API ML node), so it runs in its own CI job like the
 * other chaotic HA tests.
 */
@ChaoticHATest
class ModulithHaFailoverTest {

    private final HADiscoveryRequests haDiscoveryRequests = new HADiscoveryRequests();
    private final HAGatewayRequests haGatewayRequests = new HAGatewayRequests();

    @BeforeEach
    void setUp() {
        RestAssured.config = RestAssured.config().sslConfig(getConfiguredSslConfig());
    }

    @Nested
    class GivenMultipleApiMlNodes {

        @Nested
        class WhenOneNodeIsStopped {

            @Test
            void thenClientStaysRegisteredOnTheSurvivingDiscovery() {
                assumeTrue(haGatewayRequests.existing() > 1 && haDiscoveryRequests.existing() > 1, "Test expected more than one API ML node");

                haGatewayRequests.shutdown(0);

                await()
                    .atMost(60, SECONDS)
                    .until(() -> haDiscoveryRequests.isApplicationRegistered(1, Apps.DISCOVERABLE_CLIENT));
            }

            @Test
            void thenSurvivingNodeStillRoutesToTheClient() {
                assumeTrue(haGatewayRequests.existing() > 1 && haDiscoveryRequests.existing() > 1, "Test expected more than one API ML node");

                haGatewayRequests.shutdown(0);

                await()
                    .atMost(60, SECONDS)
                    .until(() -> {
                        JsonResponse response = haGatewayRequests.route(1, Endpoints.DISCOVERABLE_GREET);
                        return response.getStatus() == SC_OK;
                    });

                JsonResponse response = haGatewayRequests.route(1, Endpoints.DISCOVERABLE_GREET);
                assertThat("The surviving node must still route to the discoverable client",
                    response.getStatus(), is(SC_OK));
            }
        }
    }
}
