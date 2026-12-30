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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.WebFilterChainProxy;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;

import static io.restassured.RestAssured.given;
import static org.apache.http.HttpStatus.SC_FORBIDDEN;
import static org.apache.http.HttpStatus.SC_NOT_FOUND;
import static org.apache.http.HttpStatus.SC_OK;
import static org.apache.http.HttpStatus.SC_UNAUTHORIZED;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.emptyString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code EurekaAuthTest} and {@code EurekaEndpointsTests} cover the basic-auth mode on the discovery connector, the
 * client-certificate access to {@code /eureka/apps} and the rejection of peer replication. This test closes the
 * remaining cases on the internal discovery connector of API ML:
 * <ul>
 *     <li>the home page requires credentials and asks for basic authentication,</li>
 *     <li>{@code /eureka/apps} rejects requests without a trusted client certificate when SSL verification is enabled,</li>
 *     <li>an authorised Eureka response lists the locally registered services and carries the security headers,</li>
 *     <li>a heartbeat for an unknown instance is answered with an empty {@code 404} as Eureka clients expect.</li>
 * </ul>
 * The standalone assertions about the discovery home page not sending HSTS and about the XML Eureka content type no
 * longer match API ML: the discovery connector now answers JSON and the default security chain adds HSTS.
 */
@AcceptanceTest
class DiscoveryPortSecurityTest extends AcceptanceTestWithBasePath {

    private static final String DISCOVERY_BASE_PATH = "https://localhost:" + DISCOVERY_PORT;

    @Autowired
    @Qualifier("discoveryServiceClientCertificateFilterChain")
    private SecurityWebFilterChain registrySecurity;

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
    void gatewayHidesRegistryEvenWithATrustedCertificate() {
        given()
            .config(clientCertificate())
        .when()
            .get(basePath + "/eureka/apps")
        .then()
            .statusCode(SC_NOT_FOUND);
    }

    @Test
    void securityDeniesAuthenticatedRegistryRequestsOutsideDiscoveryWithoutTheServletFilter() {
        var request = MockServerHttpRequest.get("/eureka/apps")
            .localAddress(new InetSocketAddress("localhost", port)).build();
        var exchange = MockServerWebExchange.from(request);
        var authentication = new TestingAuthenticationToken("service", null, "ROLE_USER");

        new WebFilterChainProxy(registrySecurity)
            .filter(exchange, ignored -> Mono.error(new AssertionError("Registry handler reached")))
            .contextWrite(ReactiveSecurityContextHolder.withAuthentication(authentication))
            .block();

        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
    }

    @Test
    void whenGetDiscoveryHomePageWithoutCredentials_thenUnauthorized() {
        given()
            .redirects().follow(false)
        .when()
            .get(DISCOVERY_BASE_PATH + "/")
        .then()
            .statusCode(SC_UNAUTHORIZED)
            .header("WWW-Authenticate", containsString("Basic realm="))
            .body(emptyString());
    }

    @Test
    void whenGetEurekaAppsWithoutClientCertificate_thenForbidden() {
        given()
        .when()
            .get(DISCOVERY_BASE_PATH + "/eureka/apps")
        .then()
            .statusCode(SC_FORBIDDEN)
            .header("WWW-Authenticate", nullValue())
            .body(emptyString());
    }

    @Test
    void whenGetEurekaAppsWithClientCertificate_thenReturnRegisteredServicesWithSecurityHeaders() {
        given()
            .config(clientCertificate())
            .accept("application/json")
        .when()
            .get(DISCOVERY_BASE_PATH + "/eureka/apps")
        .then()
            .statusCode(SC_OK)
            .contentType(containsString("application/json"))
            .header("X-Content-Type-Options", equalTo("nosniff"))
            .header("X-Frame-Options", equalTo("DENY"))
            .header("Cache-Control", equalTo("no-cache, no-store, max-age=0, must-revalidate"))
            .header("Pragma", equalTo("no-cache"))
            .header("Strict-Transport-Security", equalTo("max-age=31536000; includeSubDomains"))
            .body("applications.application.name",
                hasItems("GATEWAY", "DISCOVERY", "APICATALOG", "CACHINGSERVICE"));
    }

    @Test
    void whenRenewUnknownInstanceWithClientCertificate_thenNotFoundWithEmptyBody() {
        given()
            .config(clientCertificate())
            .contentType("application/json")
        .when()
            .put(DISCOVERY_BASE_PATH + "/eureka/apps/unknown-service-id/unknown-instance-id")
        .then()
            .statusCode(SC_NOT_FOUND)
            .body(equalTo(""));
    }

}
