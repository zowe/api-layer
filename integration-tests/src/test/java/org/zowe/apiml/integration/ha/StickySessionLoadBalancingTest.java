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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.util.categories.StickySessionLbHaTest;
import org.zowe.apiml.util.requests.Apps;
import org.zowe.apiml.util.requests.ha.HADiscoveryRequests;
import org.zowe.apiml.util.requests.ha.HAGatewayRequests;

import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;

import static io.restassured.RestAssured.given;
import static java.lang.System.getenv;
import static org.hamcrest.CoreMatchers.notNullValue;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.core.Is.is;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.zowe.apiml.util.SecurityUtils.COOKIE_NAME;
import static org.zowe.apiml.util.SecurityUtils.gatewayToken;
import static org.zowe.apiml.util.SecurityUtils.getConfiguredSslConfig;
import static org.zowe.apiml.util.requests.Endpoints.DISCOVERABLE_CLIENT_REQUEST_INFO;

/**
 * Verifies that a service configured with the {@code authentication} load balancing type is reached on the same instance
 * for every request of one authenticated user, no matter which gateway instance serves the request.
 *
 * <p>The instance that served a request is not reported in a response header. The gateway sends the request to the selected
 * instance with the service's own {@code Host} (the gateway's routing removes the client {@code Host} unless the route
 * preserves it), and the request info endpoint of the discoverable client echoes the request headers it received,
 * lower-cased, in its JSON body. {@code headers.host} of that echo therefore identifies the instance that answered.
 */
@StickySessionLbHaTest
public class StickySessionLoadBalancingTest {

    /**
     * Path in the request info JSON body where the discoverable client echoes the {@code Host} header it received.
     */
    private static final String ROUTED_INSTANCE_HOST_PATH = "headers.host";
    private static final int REQUESTS_PER_GATEWAY = 10;

    private static final HAGatewayRequests HA_GW_REQUESTS = new HAGatewayRequests();
    private static final HADiscoveryRequests HA_DS_REQUESTS = new HADiscoveryRequests();

    @BeforeEach
    void setUp() {
        RestAssured.config = RestAssured.config().sslConfig(getConfiguredSslConfig());
    }

    @Nested
    class GivenAuthenticationLbTypeConfig {

        @Test
        void shouldLoadBalanceSameInstance() throws URISyntaxException {
            String lbTypeEnv = getenv("APIML_SERVICE_CUSTOMMETADATA_APIML_LB_TYPE");
            String lbType = lbTypeEnv != null ? lbTypeEnv : "";
            assumeTrue(lbType.equals("authentication"), "Skipping test: environment APIML_SERVICE_CUSTOMMETADATA_APIML_LB_TYPE not set");

            assumeTrue(HA_GW_REQUESTS.existing() > 1, "Expected at least 2 gateways");
            assertThat(HA_DS_REQUESTS.getAmountOfRegisteredInstancesForService(0, Apps.DISCOVERABLE_CLIENT), is(2));

            String jwt = gatewayToken();

            String routedInstanceHost = routedInstanceHost(0, jwt);
            assertThat("The first request has to be served by one of the registered instances", routedInstanceHost, is(notNullValue()));

            assertAllRequestsServedBySameInstance(0, jwt, routedInstanceHost);

            // Try second on the other GW instance
            assertAllRequestsServedBySameInstance(1, jwt, routedInstanceHost);
        }

        /**
         * Sends {@link #REQUESTS_PER_GATEWAY} requests through the given gateway instance and verifies that all of them were
         * served by the expected instance. On failure the message lists the hosts observed on the requests.
         */
        private void assertAllRequestsServedBySameInstance(int gatewayIndex, String jwt, String expectedHost) throws URISyntaxException {
            List<String> observedHosts = new ArrayList<>();
            for (int i = 0; i < REQUESTS_PER_GATEWAY; i++) {
                observedHosts.add(routedInstanceHost(gatewayIndex, jwt));
            }

            boolean allServedBySameInstance = observedHosts.stream().allMatch(expectedHost::equals);
            assertThat(
                String.format(
                    "Sticky session was not kept by gateway %d: expected instance %s on all %d requests, but the requests were served by %s",
                    gatewayIndex, expectedHost, REQUESTS_PER_GATEWAY, observedHosts
                ),
                allServedBySameInstance,
                is(true)
            );
        }

        /**
         * Sends a request through the given gateway and returns the host of the service instance that served it.
         */
        private String routedInstanceHost(int gatewayIndex, String jwt) throws URISyntaxException {
            Response response = given()
                .cookie(COOKIE_NAME, jwt)
                .get(HA_GW_REQUESTS.getGatewayUrl(gatewayIndex, DISCOVERABLE_CLIENT_REQUEST_INFO))
                .then()
                .statusCode(200)
                .extract()
                .response();

            String host = response.path(ROUTED_INSTANCE_HOST_PATH);
            assertThat(
                "The request info echo does not contain the Host header the instance received. Body: " + response.asString(),
                host,
                is(notNullValue())
            );
            return host;
        }
    }

}
