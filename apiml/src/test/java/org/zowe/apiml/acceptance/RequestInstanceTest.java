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
import static org.apache.http.HttpStatus.SC_NOT_FOUND;
import static org.apache.http.HttpStatus.SC_OK;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Routing of a request to a specific service instance chosen by the {@code X-Forward-To} request
 * header (the header carries the serviceId, optionally followed by further hops).
 */
@AcceptanceTest
@TestPropertySource(properties = {
    "apiml.service.corsEnabled=false"
})
class RequestInstanceTest extends AcceptanceTestWithMockServices {

    private static final String SERVICE_ID = "serviceid1";
    private static final String HEADER_X_FORWARD_TO = "X-Forward-To";

    private MockService service;

    @BeforeAll
    void setUp() {
        service = mockService(SERVICE_ID).scope(MockService.Scope.CLASS)
            .addEndpoint("/test")
                .assertion(he -> assertNull(he.getRequestHeaders().getFirst(HEADER_X_FORWARD_TO)))
            .and().start();
    }

    @Test
    void routeToCorrectService() {
        given()
            .header(HEADER_X_FORWARD_TO, SERVICE_ID)
        .when()
            .get(basePath + "/test")
        .then()
            .statusCode(is(SC_OK))
            .header("Strict-Transport-Security", notNullValue());

        assertEquals(1, service.getCounter());
    }

    @Test
    void routeToServiceWithCorsDisabled() {
        given()
            .header("Origin", "https://localhost:" + port)
            .header(HEADER_X_FORWARD_TO, SERVICE_ID)
        .when()
            .get(basePath + "/test")
        .then()
            .statusCode(is(SC_OK));

        assertEquals(1, service.getCounter());
    }

    @Test
    void cantRouteToServer() {
        given()
            .header(HEADER_X_FORWARD_TO, "non-existing")
        .when()
            .get(basePath + "/test")
        .then()
            .statusCode(is(SC_NOT_FOUND));

        assertEquals(0, service.getCounter());
    }

}
