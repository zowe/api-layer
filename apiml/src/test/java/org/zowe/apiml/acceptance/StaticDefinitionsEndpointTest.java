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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.context.TestPropertySource;

import static io.restassured.RestAssured.given;
import static org.apache.http.HttpStatus.SC_FORBIDDEN;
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
 * Verifies static definitions and client certificate requirements on both connectors.
 */
@AcceptanceTest
@TestPropertySource(properties = {
    "apiml.discovery.staticApiDefinitionsDirectories=src/test/resources/static-definitions"
})
class StaticDefinitionsEndpointTest extends AcceptanceTestWithBasePath {

    private static final String STATIC_API_PATH = "/discovery/api/v1/staticApi";

    private enum Connector { DISCOVERY, GATEWAY }

    private String staticApiUrl(Connector connector) {
        return (connector == Connector.DISCOVERY ? "https://localhost:" + DISCOVERY_PORT : basePath) + STATIC_API_PATH;
    }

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

    @ParameterizedTest
    @EnumSource(Connector.class)
    void whenListStaticDefinitionsWithClientCertificate_thenReturnRegisteredInstances(Connector connector) {
        given()
            .config(clientCertificate())
        .when()
            .get(staticApiUrl(connector))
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

    @ParameterizedTest
    @EnumSource(Connector.class)
    void whenReloadStaticDefinitionsWithClientCertificate_thenReturnRegistrationResult(Connector connector) {
        given()
            .config(clientCertificate())
        .when()
            .post(staticApiUrl(connector))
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

    @ParameterizedTest
    @EnumSource(Connector.class)
    void whenListStaticDefinitionsWithoutClientCertificate_thenForbidden(Connector connector) {
        given()
        .when()
            .get(staticApiUrl(connector))
        .then()
            .statusCode(SC_FORBIDDEN)
            .header("WWW-Authenticate", nullValue())
            .body(emptyString());
    }

    @ParameterizedTest
    @EnumSource(Connector.class)
    void whenReloadStaticDefinitionsWithoutClientCertificate_thenForbidden(Connector connector) {
        given()
        .when()
            .post(staticApiUrl(connector))
        .then()
            .statusCode(SC_FORBIDDEN)
            .header("WWW-Authenticate", nullValue())
            .body(emptyString());
    }
}
