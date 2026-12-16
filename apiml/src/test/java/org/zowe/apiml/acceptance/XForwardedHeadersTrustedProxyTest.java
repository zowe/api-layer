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
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.zowe.apiml.gateway.MockService;

import java.util.Collections;

import static io.restassured.RestAssured.given;
import static org.apache.http.HttpStatus.SC_OK;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * X-Forwarded-* headers coming from a configured trusted proxy
 * ({@code apiml.security.forwardHeader.trustedProxies} matches {@link #PROXY_ADDRESS}): in that case
 * the client-supplied values are forwarded to the service. The same must hold for the gateway's own
 * certificate and for other gateways registered through additional registration, whatever their address.
 */
@AcceptanceTest
@ActiveProfiles({"ApimlModulithAcceptanceTest", "test", AbstractXForwardedHeadersTest.PROXY_TEST_PROFILE})
@TestPropertySource(properties = {
    "apiml.security.forwardHeader.trustedProxies=6\\.6\\.6\\.6",
    "test.proxyAddress=" + AbstractXForwardedHeadersTest.PROXY_ADDRESS
})
@Import(MutateRemoteAddressFilter.class)
class XForwardedHeadersTrustedProxyTest extends AbstractXForwardedHeadersTest {

    @BeforeAll
    void initMockService() {
        mockService("trusted-proxies")
            .scope(MockService.Scope.CLASS)
            .addEndpoint("/trusted-proxies/xForwardedHeadersCreated")
                .assertion(he -> assertEquals(CLIENT_ADDRESS, he.getRequestHeaders().getFirst(X_FORWARDED_FOR)))
                .assertion(he -> assertTrue(he.getRequestHeaders().getFirst(X_FORWARDED_HOST).startsWith("localhost:")))
                .responseCode(SC_OK)
            .and()
            .addEndpoint("/trusted-proxies/xForwardedHeadersForwarded")
                .assertion(he -> assertEquals("/test", he.getRequestHeaders().getFirst(X_FORWARDED_PREFIX)))
                .assertion(he -> assertEquals("1.1.1.1," + PROXY_ADDRESS, he.getRequestHeaders().getFirst(X_FORWARDED_FOR)))
                .responseCode(SC_OK)
            .and()
            .addEndpoint("/trusted-proxies/xForwardedHeadersForwardedFromAdditionalGateway")
                .assertion(he -> assertEquals("/test", he.getRequestHeaders().getFirst(X_FORWARDED_PREFIX)))
                .assertion(he -> assertEquals("1.1.1.1," + ADDITIONAL_GATEWAY_ADDRESS, he.getRequestHeaders().getFirst(X_FORWARDED_FOR)))
                .responseCode(SC_OK)
            .and()
            .addEndpoint("/trusted-proxies/xForwardedHeadersForwardedFromGW")
                .assertion(he -> assertEquals("/test", he.getRequestHeaders().getFirst(X_FORWARDED_PREFIX)))
                .assertion(he -> assertEquals("1.1.1.1," + CLIENT_ADDRESS, he.getRequestHeaders().getFirst(X_FORWARDED_FOR)))
                .responseCode(SC_OK)
            .and()
            .start();
    }

    @Test
    void whenNoXForwardHeadersInRequest_thenXForwardHeadersCreated() {
        mutateRemoteAddressFilter.setProxyAddress(CLIENT_ADDRESS);
        given()
            .log().all()
        .when()
            .get(basePath + "/trusted-proxies/api/v1/xForwardedHeadersCreated")
        .then()
            .statusCode(is(SC_OK));
    }

    @Test
    void whenXForwardHeadersInRequestFromTrustedProxy_thenXForwardedHeadersForwarded() {
        given()
            .log().all()
            .header("X-forwarded-For", "1.1.1.1")
            .header("X-forwarded-prefix", "/test")
        .when()
            .get(basePath + "/trusted-proxies/api/v1/xForwardedHeadersForwarded")
        .then()
            .statusCode(is(SC_OK));
    }

    @Test
    void whenXForwardHeadersInRequestFromAdditionalGateway_thenXForwardedHeadersForwarded() {
        mutateRemoteAddressFilter.setProxyAddress(ADDITIONAL_GATEWAY_ADDRESS);
        additionalGatewayRegistry.getAdditionalGatewayIpAddressesReference()
            .set(Collections.singleton(ADDITIONAL_GATEWAY_ADDRESS));

        given()
            .log().all()
            .header("X-forwarded-For", "1.1.1.1")
            .header("X-forwarded-prefix", "/test")
        .when()
            .get(basePath + "/trusted-proxies/api/v1/xForwardedHeadersForwardedFromAdditionalGateway")
        .then()
            .statusCode(is(SC_OK));
    }

    @Test
    void whenXForwardHeadersInRequestFromGWFromUntrustedAddress_thenXForwardedHeadersForwarded() {
        // The address does not match the trusted proxy pattern; the trusted gateway certificate alone must be enough.
        mutateRemoteAddressFilter.setProxyAddress(CLIENT_ADDRESS);

        given()
            .config(gatewayCert)
            .log().all()
            .header("x-forwarded-For", "1.1.1.1")
            .header("X-forwarded-Prefix", "/test")
        .when()
            .get(basePath + "/trusted-proxies/api/v1/xForwardedHeadersForwardedFromGW")
        .then()
            .statusCode(is(SC_OK));
    }

    @Test
    void whenXForwardHeadersInRequestWithClientCertFromTrustedProxy_thenXForwardedHeadersForwarded() {
        given()
            .config(clientCert)
            .log().all()
            .header("x-Forwarded-for", "1.1.1.1")
            .header("X-forwarded-prefix", "/test")
        .when()
            .get(basePath + "/trusted-proxies/api/v1/xForwardedHeadersForwarded")
        .then()
            .statusCode(is(SC_OK));
    }

}
