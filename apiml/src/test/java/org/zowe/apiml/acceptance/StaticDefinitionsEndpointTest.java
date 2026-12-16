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

import io.restassured.RestAssured;
import io.restassured.config.RestAssuredConfig;
import io.restassured.config.SSLConfig;
import org.apache.http.conn.ssl.SSLSocketFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import static io.restassured.RestAssured.given;
import static org.apache.http.HttpStatus.SC_FORBIDDEN;
import static org.apache.http.HttpStatus.SC_NOT_FOUND;
import static org.apache.http.HttpStatus.SC_OK;
import static org.hamcrest.Matchers.anEmptyMap;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.emptyString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;

/**
 * HTTP-level counterpart of {@code StaticApiRestControllerTest} of the removed standalone discovery service.
 * <p>
 * The modulith loads the static API definitions from the discovery configuration directory and exposes them via
 * {@code /discovery/api/v1/staticApi} on the internal discovery connector only. The endpoint is protected the same
 * way as the other internal discovery endpoints: it requires a trusted client certificate and is not hidden behind
 * the external gateway connector. The test loads a real definition file ({@code static-definitions/g5-static-service.yml})
 * and checks the list and the reload response, so it fails if the YAML processing, the wiring of the controller or
 * the connector restriction regresses.
 */
@AcceptanceTest
@TestPropertySource(properties = {
    "apiml.discovery.staticApiDefinitionsDirectories=src/test/resources/static-definitions"
})
class StaticDefinitionsEndpointTest extends AcceptanceTestWithBasePath {

    private static final String STATIC_API_PATH = "/discovery/api/v1/staticApi";

    private static final String DISCOVERY_BASE_PATH = "https://localhost:" + DISCOVERY_PORT;

    private static final String APP_NAME = "G5STATICCLIENT";

    private static final String INSTANCE_ID = "STATIC-localhost:g5staticclient:19999";

    @BeforeEach
    void setUp() {
        RestAssured.useRelaxedHTTPSValidation();
    }

    private RestAssuredConfig clientCertificate() {
        return RestAssuredConfig.newConfig().sslConfig(new SSLConfig().sslSocketFactory(
            new SSLSocketFactory(httpConfig.secureSslContext(), SSLSocketFactory.ALLOW_ALL_HOSTNAME_VERIFIER)
        ));
    }

    @Test
    void whenListStaticDefinitionsWithClientCertificate_thenReturnRegisteredInstances() {
        given()
            .config(clientCertificate())
        .when()
            .get(DISCOVERY_BASE_PATH + STATIC_API_PATH)
        .then()
            .statusCode(SC_OK)
            .contentType(containsString("application/json"))
            .body("$", hasSize(1))
            .body("[0].app", equalTo(APP_NAME))
            .body("[0].status", equalTo("UP"))
            .body("[0].instanceId", equalTo(INSTANCE_ID))
            .body("[0].vipAddress", equalTo("g5staticclient"))
            .body("[0].homePageUrl", equalTo("https://localhost:19999/g5staticclient/"))
            .body("[0].statusPageUrl", equalTo("https://localhost:19999/g5staticclient/application/info"))
            .body("[0].metadata['apiml.routes.api-v1.gatewayUrl']", equalTo("api/v1"))
            .body("[0].metadata['apiml.routes.api-v1.serviceUrl']", equalTo("/g5staticclient/api/v1"))
            .body("[0].metadata['apiml.catalog.tile.id']", equalTo("g5tile"));
    }

    @Test
    void whenReloadStaticDefinitionsWithClientCertificate_thenReturnRegistrationResult() {
        given()
            .config(clientCertificate())
        .when()
            .post(DISCOVERY_BASE_PATH + STATIC_API_PATH)
        .then()
            .statusCode(SC_OK)
            .contentType(containsString("application/json"))
            .body("errors", empty())
            .body("additionalServiceMetadata", anEmptyMap())
            .body("instances", hasSize(1))
            .body("instances[0].app", equalTo(APP_NAME))
            .body("instances[0].status", equalTo("UP"))
            .body("registeredServices", hasItem(INSTANCE_ID));
    }

    @Test
    void whenListStaticDefinitionsWithoutClientCertificate_thenForbidden() {
        given()
        .when()
            .get(DISCOVERY_BASE_PATH + STATIC_API_PATH)
        .then()
            .statusCode(SC_FORBIDDEN)
            .header("WWW-Authenticate", nullValue())
            .body(emptyString());
    }

    @Test
    void whenReloadStaticDefinitionsWithoutClientCertificate_thenForbidden() {
        given()
        .when()
            .post(DISCOVERY_BASE_PATH + STATIC_API_PATH)
        .then()
            .statusCode(SC_FORBIDDEN)
            .header("WWW-Authenticate", nullValue())
            .body(emptyString());
    }

    @Test
    void whenListStaticDefinitionsOnGatewayConnector_thenNotFound() {
        given()
        .when()
            .get(basePath + STATIC_API_PATH)
        .then()
            .statusCode(SC_NOT_FOUND)
            .contentType(containsString("application/json"))
            .body("messages[0].messageKey", equalTo("org.zowe.apiml.common.notFound"));
    }

    @Test
    void whenReloadStaticDefinitionsOnGatewayConnector_thenNotFound() {
        given()
            .config(clientCertificate())
        .when()
            .post(basePath + STATIC_API_PATH)
        .then()
            .statusCode(SC_NOT_FOUND)
            .contentType(containsString("application/json"))
            .body("messages[0].messageKey", equalTo("org.zowe.apiml.common.notFound"));
    }

}
