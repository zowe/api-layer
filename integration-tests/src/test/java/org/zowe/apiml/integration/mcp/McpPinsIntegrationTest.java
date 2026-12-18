/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.integration.mcp;

import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import org.apache.http.HttpStatus;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.util.SecurityUtils;
import org.zowe.apiml.util.categories.McpTest;
import org.zowe.apiml.util.config.ItSslConfigFactory;
import org.zowe.apiml.util.config.SslContext;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.emptyOrNullString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;

/**
 * The MCP tool definition pins admin endpoint ({@value McpTestSupport#PINS_PATH}) as the CITests
 * jobs run it: with the default pinning mode {@code off} and the dummy SAF definition
 * ({@code config/saf.yml}) granting the integration test user READ and UPDATE on
 * {@code APIML.MCP.PINS}. Approving a pin while the pinning is off is refused with HTTP 409; the
 * approve and remove of a pin with the pinning enforced is covered by the Gateway acceptance
 * tests.
 */
@McpTest
class McpPinsIntegrationTest {

    private static final String PINS_OFF_MODE = "off";
    private static final String ZERO_HASH = "0".repeat(64);

    private static String jwt;

    @BeforeAll
    static void setUp() throws Exception {
        RestAssured.useRelaxedHTTPSValidation();
        RestAssured.enableLoggingOfRequestAndResponseIfValidationFails();
        SslContext.prepareSslAuthentication(ItSslConfigFactory.integrationTests());
        jwt = SecurityUtils.gatewayToken();
    }

    @Test
    void givenNoCredential_whenGetPins_thenReturn401() {
        given()
        .when()
            .get(McpTestSupport.gatewayBaseUrl() + McpTestSupport.PINS_PATH)
        .then()
            .statusCode(HttpStatus.SC_UNAUTHORIZED);
    }

    @Test
    void givenSafReadAccess_whenGetPins_thenReturnTheOffModeAndNoPins() {
        given()
            .cookie(SecurityUtils.COOKIE_NAME, jwt)
        .when()
            .get(McpTestSupport.gatewayBaseUrl() + McpTestSupport.PINS_PATH)
        .then()
            .statusCode(HttpStatus.SC_OK)
            .body("mode", is(PINS_OFF_MODE))
            .body("instanceId", not(emptyOrNullString()))
            .body("pins", hasSize(0));
    }

    @Test
    void givenPinningIsOff_whenApprovePin_thenReturn409() {
        given()
            .cookie(SecurityUtils.COOKIE_NAME, jwt)
            .contentType(ContentType.JSON)
            .body("{\"definitionSha256\":\"" + ZERO_HASH + "\"}")
        .when()
            .post(McpTestSupport.gatewayBaseUrl() + McpTestSupport.PINS_PATH
                + "/" + McpTestSupport.SERVICE_ID + "/echo/approve")
        .then()
            .statusCode(HttpStatus.SC_CONFLICT);
    }

}
