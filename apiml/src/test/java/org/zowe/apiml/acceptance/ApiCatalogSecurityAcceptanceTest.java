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

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.zowe.apiml.apicatalog.swagger.ApiDocService;
import org.zowe.apiml.gateway.MockService;
import org.zowe.apiml.util.config.SslContext;
import org.zowe.apiml.util.config.SslContextConfigurer;

import java.util.Map;

import reactor.core.publisher.Mono;

import static io.restassured.RestAssured.given;
import static org.apache.http.HttpHeaders.WWW_AUTHENTICATE;
import static org.apache.http.HttpStatus.SC_NO_CONTENT;
import static org.apache.http.HttpStatus.SC_OK;
import static org.apache.http.HttpStatus.SC_UNAUTHORIZED;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Covers authentication and authorization of the API Catalog REST API in API ML: the protected
 * endpoint groups, the client certificate requirement of the api doc endpoints and the public endpoints.
 * Replaces the deleted catalog ApiCatalogProtectedEndpointTest (health indicator no longer exists; the
 * aggregate health endpoint is covered by ActuatorConfigTest) and the certificate half of SecurityConfigTest.
 */
@AcceptanceTest
class ApiCatalogSecurityAcceptanceTest extends AcceptanceTestWithMockServices {

    private static final String CLIENT_CERT_KEYSTORE = "../keystore/client/client-certs.p12";
    private static final String HSTS = "max-age=31536000; includeSubDomains";
    private static final String USER = "USER";
    private static final String PASSWORD = "validPassword";

    @Value("${server.ssl.keyPassword}")
    char[] keystorePassword;

    @Value("${server.ssl.keyStore}")
    String keystore;

    @MockitoBean
    private ApiDocService apiDocService;

    @BeforeAll
    void init() throws Exception {
        if (SslContext.isInitialized()) {
            SslContext.reset();
        }
        SslContext.prepareSslAuthentication(new SslContextConfigurer(keystorePassword, CLIENT_CERT_KEYSTORE, keystore));

        mockService("service1")
            .scope(MockService.Scope.CLASS)
            .additionalMetadata(Map.of(
                "apiml.catalog.tile.id", "zowe",
                "apiml.catalog.tile.title", "Zowe Applications",
                "apiml.catalog.tile.description", "Applications which are part of Zowe",
                "apiml.catalog.tile.version", "1.0.0",
                "apiml.service.title", "Service 1",
                "apiml.service.description", "Mock service used by the API catalog security acceptance test",
                "apiml.apiInfo.0.apiId", "service1",
                "apiml.apiInfo.0.version", "1.0.0",
                "apiml.apiInfo.0.gatewayUrl", "api/v1"
            ))
            .addEndpoint("/service1/api/v1/hello")
                .responseCode(SC_OK)
                .bodyJson("{\"message\":\"hello\"}")
            .and()
            .start();
    }

    @AfterAll
    void resetSsl() {
        SslContext.reset();
    }

    @BeforeEach
    void setUp() throws Exception {
        mockZosmfSuccess();
        when(apiDocService.retrieveDefaultApiDoc(any())).thenReturn(Mono.just("{\"title\":\"Service 1\"}"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/apicatalog/api/v1/apidoc/service1",
        "/apicatalog/api/v1/containers",
        "/apicatalog/api/v1/containers/zowe",
        "/apicatalog/api/v1/services/service1",
        "/apicatalog/api/v1/static-api/generate"
    })
    void whenNoCredentials_thenUnauthorized(String path) {
        given()
        .when()
            .get(basePath + path)
        .then()
            .statusCode(SC_UNAUTHORIZED)
            .body("messages[0].messageKey", is("org.zowe.apiml.security.login.invalidCredentials"))
            .header(WWW_AUTHENTICATE, is("Basic"))
            .header("Strict-Transport-Security", is(HSTS));
    }

    @Test
    void whenStaticApiRefreshWithoutCredentials_thenUnauthorized() {
        given()
        .when()
            .post(basePath + "/apicatalog/api/v1/static-api/refresh")
        .then()
            .statusCode(SC_UNAUTHORIZED)
            .header(WWW_AUTHENTICATE, is("Basic"));
    }

    @Test
    void whenBasicAuthValid_thenProvidesApidocAndContainers() {
        given()
            .auth().preemptive().basic(USER, PASSWORD)
        .when()
            .get(basePath + "/apicatalog/api/v1/apidoc/service1")
        .then()
            .statusCode(SC_OK)
            .header("Strict-Transport-Security", is(HSTS))
            .body("title", is("Service 1"));

        given()
            .auth().preemptive().basic(USER, PASSWORD)
        .when()
            .get(basePath + "/apicatalog/api/v1/containers")
        .then()
            .statusCode(SC_OK)
            .body("find { it.id == 'zowe' }.title", is("Zowe Applications"))
            .body("find { it.id == 'zowe' }.services.find { it.serviceId == 'service1' }.title", is("Service 1"));
    }

    @Test
    void whenClientCertificateProvided_thenProvidesApidoc() {
        given()
            .config(SslContext.clientCertApiml)
        .when()
            .get(basePath + "/apicatalog/api/v1/apidoc/service1")
        .then()
            .statusCode(SC_OK)
            .body("title", is("Service 1"));
    }

    @Test
    void whenClientCertificateProvidedOnContainerEndpoint_thenUnauthorized() {
        given()
            .config(SslContext.clientCertApiml)
        .when()
            .get(basePath + "/apicatalog/api/v1/containers")
        .then()
            .statusCode(SC_UNAUTHORIZED)
            .header(WWW_AUTHENTICATE, is("Basic"));
    }

    @Test
    void whenOidcProviderRequestedWithoutCredentials_thenAccessible() {
        given()
        .when()
            .get(basePath + "/apicatalog/api/v1/oidc/provider")
        .then()
            .statusCode(SC_NO_CONTENT)
            .header(WWW_AUTHENTICATE, nullValue());
    }

    @Test
    void whenOverviewRequestedWithoutCredentials_thenAccessible() {
        given()
        .when()
            .get(basePath + "/apicatalog/api/v1/overview")
        .then()
            .statusCode(SC_OK)
            .contentType(containsString("application/json"))
            .header(WWW_AUTHENTICATE, nullValue())
            .header("Strict-Transport-Security", is(HSTS))
            .header("Content-Security-Policy", containsString("default-src 'self'"))
            .header("X-Frame-Options", is("SAMEORIGIN"))
            .header("Cache-Control", containsString("no-store"))
            .body("$", hasKey("authenticationReady"))
            .body("$", hasKey("instanceCount"))
            .body("$", hasKey("apiMl"))
            .body("$", hasKey("zowe"));
    }

}
