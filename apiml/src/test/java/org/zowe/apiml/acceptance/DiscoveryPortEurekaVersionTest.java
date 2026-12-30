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

import com.fasterxml.jackson.core.JsonProcessingException;
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.TestPropertySource;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.notNullValue;

/**
 * The integration startup check reads {@code /application/eurekaversion} on every Discovery Service instance of
 * the internal discovery connector to decide whether the nodes have converged. It sends the credentials the
 * integration-test configurations describe: the client certificate the integration tests present (alias
 * {@code apimtst} of {@code client-certs.p12}, the one {@code SslContext.sslClientCertValid} selects) together
 * with the mainframe credentials of the environment configuration as basic authentication, because
 * {@code DiscoveryServiceConfiguration.isBasicAuthenticationSupported()} is true.
 * <p>
 * The connector serves that endpoint on GET and HEAD to those credentials only. The actuator endpoints around
 * it stay refused, and the Gateway connector keeps its own behaviour for it.
 */
@AcceptanceTest
@TestPropertySource(properties = {
    // The integration-test deployments expose every actuator endpoint (MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE=*).
    "management.endpoints.web.exposure.include=health,info,eurekaversion"
})
class DiscoveryPortEurekaVersionTest extends AcceptanceTestWithMockServices {

    private static final String DISCOVERY_BASE_PATH = "https://localhost:" + DISCOVERY_PORT;

    private static final String EUREKAVERSION_PATH = "/application/eurekaversion";

    private static final String USER = "USER";

    private static final String PASSWORD = "validPassword";

    private static final String CLIENT_CERTIFICATE_ALIAS = "apimtst";

    private static final String FORBIDDEN_MESSAGE = "ZWEAT403E";

    @BeforeEach
    void setUp() throws JsonProcessingException {
        mockZosmfSuccess();
    }

    /**
     * The credentials the integration startup check presents: the client certificate of the client keystore and
     * the mainframe credentials of the environment configuration as basic authentication.
     */
    private RequestSpecification asStartupCheck() {
        return given()
            .accept("application/json")
            .config(ClientCertificateConfig.forAlias(CLIENT_CERTIFICATE_ALIAS))
            .auth().preemptive().basic(USER, PASSWORD);
    }

    @Test
    void theStartupCheckReadsTheEurekaVersionOnTheDiscoveryPort() {
        asStartupCheck()
        .when()
            .get(DISCOVERY_BASE_PATH + EUREKAVERSION_PATH)
        .then()
            .statusCode(200)
            .body("version", notNullValue());
    }

    @Test
    void theEurekaVersionRejectsAnonymousCallersOnTheDiscoveryPort() {
        given()
            .accept("application/json")
            .config(ClientCertificateConfig.forAlias(CLIENT_CERTIFICATE_ALIAS))
        .when()
            .get(DISCOVERY_BASE_PATH + EUREKAVERSION_PATH)
        .then()
            .statusCode(401);
    }

    @Test
    void theEurekaVersionRejectsAWriteOnTheDiscoveryPort() {
        asStartupCheck()
        .when()
            .post(DISCOVERY_BASE_PATH + EUREKAVERSION_PATH)
        .then()
            .statusCode(403)
            .body(containsString(FORBIDDEN_MESSAGE));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/application/env", "/application/beans"})
    void otherActuatorEndpointsStayRefusedOnTheDiscoveryPort(String path) {
        asStartupCheck()
        .when()
            .get(DISCOVERY_BASE_PATH + path)
        .then()
            .statusCode(403)
            .body(containsString(FORBIDDEN_MESSAGE));
    }

    @Test
    void theEurekaVersionStillRequiresAuthenticationOnTheGatewayPort() {
        given()
            .accept("application/json")
        .when()
            .get(basePath + EUREKAVERSION_PATH)
        .then()
            .statusCode(401);
    }

    @Test
    void theEurekaVersionStillAnswersWithTheSameCredentialsOnTheGatewayPort() {
        asStartupCheck()
        .when()
            .get(basePath + EUREKAVERSION_PATH)
        .then()
            .statusCode(200)
            .body("version", notNullValue());
    }

}
