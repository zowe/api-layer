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

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import org.zowe.apiml.gateway.MockService;

import static io.restassured.RestAssured.given;
import static org.apache.http.HttpStatus.SC_SERVICE_UNAVAILABLE;
import static org.apache.http.HttpStatus.SC_UNAUTHORIZED;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Modulith counterpart of {@code org.zowe.apiml.gateway.acceptance.RetryPerServiceTest}.
 * <p>
 * Verifies the Gateway's Retry filter on a routed request:
 * <ul>
 *     <li>a GET answered with 503 is retried (the default retry predicate covers GET and SERVICE_UNAVAILABLE only),</li>
 *     <li>a POST is not retried even on 503, and a 401 is never retried,</li>
 *     <li>{@code apiml.gateway.servicesToDisableRetry} turns retries off for the listed service IDs, compared
 *     case-insensitively on both the property value and the registered service ID.</li>
 * </ul>
 * The two ZAAS cases of the standalone Gateway test are not ported: they swapped the ZAAS discovery instances for
 * unreachable ones, and in the modulith ZAAS is not a registered service that could fail over.
 */
@AcceptanceTest
@TestPropertySource(properties = {
    "apiml.gateway.servicesToDisableRetry=no-retry-service,no-RETRY-Service-2"
})
class RetryPerServiceTest extends AcceptanceTestWithMockServices {

    private static final String HEADER_X_FORWARD_TO = "X-Forward-To";

    private static final int RETRIES = 5;

    private MockService mockService;
    private MockService mockNoRetryService;
    private MockService mockNoRetryService2;

    @BeforeAll
    void startMockServices() {
        mockService = mockService("serviceid1").scope(MockService.Scope.CLASS)
            .addEndpoint("/503").responseCode(SC_SERVICE_UNAVAILABLE)
        .and()
            .addEndpoint("/401").responseCode(SC_UNAUTHORIZED)
        .and().start();

        mockNoRetryService = mockService("no-retry-service").scope(MockService.Scope.CLASS)
            .addEndpoint("/503").responseCode(SC_SERVICE_UNAVAILABLE)
        .and().start();

        mockNoRetryService2 = mockService("No-Retry-Service-2").scope(MockService.Scope.CLASS)
            .addEndpoint("/503").responseCode(SC_SERVICE_UNAVAILABLE)
        .and().start();
    }

    @Test
    void whenGetReturnsUnavailable_thenRetry() {
        given()
            .header(HEADER_X_FORWARD_TO, "serviceid1")
        .when()
            .get(basePath + "/503")
        .then()
            .statusCode(is(SC_SERVICE_UNAVAILABLE));

        // One original call plus RETRIES retries of the same GET request
        assertEquals(RETRIES + 1, mockService.getCounter());
    }

    @Test
    void whenPostReturnsUnavailable_thenDontRetry() {
        given()
            .header(HEADER_X_FORWARD_TO, "serviceid1")
        .when()
            .post(basePath + "/503")
        .then()
            .statusCode(is(SC_SERVICE_UNAVAILABLE));

        assertEquals(1, mockService.getCounter());
    }

    @Test
    void whenRequestReturnsUnauthorized_thenDontRetry() {
        for (int i = 1; i <= 3; i++) {
            given()
                .header(HEADER_X_FORWARD_TO, "serviceid1")
            .when()
                .get(basePath + "/401")
            .then()
                .statusCode(is(SC_UNAUTHORIZED));

            // Every request reaches the service exactly once, no matter how many previous ones were sent
            assertEquals(i, mockService.getCounter());
        }
    }

    @Test
    void whenRetryForServiceIsDisabled_andGetReturnsUnavailable_thenDontRetry() {
        given()
            .header(HEADER_X_FORWARD_TO, "no-retry-service")
        .when()
            .get(basePath + "/503")
        .then()
            .statusCode(is(SC_SERVICE_UNAVAILABLE));

        assertEquals(1, mockNoRetryService.getCounter());
    }

    @Test
    void whenRetryForServiceIsDisabled_andGetReturnsUnavailable_onMixedCaseServiceId_thenDontRetry() {
        given()
            .header(HEADER_X_FORWARD_TO, "no-retry-service-2")
        .when()
            .get(basePath + "/503")
        .then()
            .statusCode(is(SC_SERVICE_UNAVAILABLE));

        assertEquals(1, mockNoRetryService2.getCounter());
    }

}
