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
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.zowe.apiml.apicatalog.swagger.ApiDocService;
import org.zowe.apiml.gateway.MockService;
import org.zowe.apiml.util.config.SslContext;
import org.zowe.apiml.util.config.SslContextConfigurer;

import java.util.Map;

import reactor.core.publisher.Mono;

import static io.restassured.RestAssured.given;
import static org.apache.http.HttpHeaders.WWW_AUTHENTICATE;
import static org.apache.http.HttpStatus.SC_OK;
import static org.apache.http.HttpStatus.SC_UNAUTHORIZED;
import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Verifies that the catalog api doc and static-api endpoints stop accepting client certificate
 * authentication when certificate verification is disabled, while basic authentication keeps working.
 * Replaces the GivenDisabledSSLVerification case of the deleted catalog SecurityConfigTest.
 */
@AcceptanceTest
@TestPropertySource(properties = "apiml.security.ssl.verifySslCertificatesOfServices=false")
class ApiCatalogCertificateVerificationDisabledTest extends AcceptanceTestWithMockServices {

    private static final String CLIENT_CERT_KEYSTORE = "../keystore/client/client-certs.p12";
    private static final String HSTS = "max-age=31536000; includeSubDomains";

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
        "/apicatalog/api/v1/containers"
    })
    void givenDisabledCertificateVerification_whenClientCertificate_thenUnauthorized(String path) {
        given()
            .config(SslContext.clientCertApiml)
        .when()
            .get(basePath + path)
        .then()
            .statusCode(SC_UNAUTHORIZED)
            .header(WWW_AUTHENTICATE, is("Basic"))
            .header("Strict-Transport-Security", is(HSTS));
    }

    @Test
    void givenDisabledCertificateVerification_whenStaticApiRefreshWithClientCertificate_thenUnauthorized() {
        given()
            .config(SslContext.clientCertApiml)
        .when()
            .post(basePath + "/apicatalog/api/v1/static-api/refresh")
        .then()
            .statusCode(SC_UNAUTHORIZED)
            .header(WWW_AUTHENTICATE, is("Basic"))
            .header("Strict-Transport-Security", is(HSTS));
    }

    @Test
    void givenDisabledCertificateVerification_whenBasicAuthValid_thenAllowed() {
        given()
            .auth().preemptive().basic("USER", "validPassword")
        .when()
            .get(basePath + "/apicatalog/api/v1/apidoc/service1")
        .then()
            .statusCode(SC_OK)
            .body("title", is("Service 1"));
    }

}
