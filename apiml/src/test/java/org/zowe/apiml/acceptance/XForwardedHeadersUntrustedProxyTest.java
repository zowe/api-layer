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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * X-Forwarded-* headers coming from an untrusted proxy with no trusted proxy configured
 * ({@code apiml.security.forwardHeader.trustedProxies} is empty): the client-supplied values must be
 * stripped and only regenerated from the trusted connection information (or a trusted source such as
 * the gateway's own certificate or another registered gateway).
 */
@AcceptanceTest
@ActiveProfiles({"ApimlModulithAcceptanceTest", "test", AbstractXForwardedHeadersTest.PROXY_TEST_PROFILE})
@TestPropertySource(properties = {
    "apiml.security.forwardHeader.trustedProxies=",
    "test.proxyAddress=" + AbstractXForwardedHeadersTest.PROXY_ADDRESS
})
@Import(MutateRemoteAddressFilter.class)
class XForwardedHeadersUntrustedProxyTest extends AbstractXForwardedHeadersTest {

    @BeforeAll
    void initMockService() {
        mockService("untrusted-proxies")
            .scope(MockService.Scope.CLASS)
            .addEndpoint("/untrusted-proxies/xForwardedHeadersCreated")
                .assertion(he -> assertEquals(CLIENT_ADDRESS, he.getRequestHeaders().getFirst(X_FORWARDED_FOR)))
                .assertion(he -> assertTrue(he.getRequestHeaders().getFirst(X_FORWARDED_HOST).startsWith("localhost:")))
                .responseCode(SC_OK)
            .and()
            .addEndpoint("/untrusted-proxies/xForwardedHeadersForwarded")
                .assertion(he -> assertEquals("/test", he.getRequestHeaders().getFirst(X_FORWARDED_PREFIX)))
                .assertion(he -> assertEquals("1.1.1.1," + PROXY_ADDRESS, he.getRequestHeaders().getFirst(X_FORWARDED_FOR)))
                .responseCode(SC_OK)
            .and()
            .addEndpoint("/untrusted-proxies/xForwardedHeadersForwardedFromAdditionalGateway")
                .assertion(he -> assertEquals("/test", he.getRequestHeaders().getFirst(X_FORWARDED_PREFIX)))
                .assertion(he -> assertEquals("1.1.1.1," + ADDITIONAL_GATEWAY_ADDRESS, he.getRequestHeaders().getFirst(X_FORWARDED_FOR)))
                .responseCode(SC_OK)
            .and()
            .addEndpoint("/untrusted-proxies/noXForwardedHeadersForwarded")
                // All request headers are stripped, and the untrusted proxy is not present in X-forwarded-for
                .assertion(he -> assertNull(he.getRequestHeaders().getFirst(X_FORWARDED_PREFIX)))
                .assertion(he -> assertNull(he.getRequestHeaders().getFirst(X_FORWARDED_FOR)))
                .assertion(he -> assertTrue(he.getRequestHeaders().getFirst(X_FORWARDED_HOST).startsWith("localhost:")))
                .assertion(he -> assertNull(he.getRequestHeaders().getFirst(FORWARDED)))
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
            .get(basePath + "/untrusted-proxies/api/v1/xForwardedHeadersCreated")
        .then()
            .statusCode(is(SC_OK));
    }

    @Test
    void whenXForwardHeadersInRequest_thenNoXForwardHeadersForwarded() {
        given()
            .log().all()
            .header("x-Forwarded-for", "1.1.1.1")
            .header("X-forwarded-prefix", "/test")
            .header("forwarded", "for=1.1.1.1;prefix=/test")
        .when()
            .get(basePath + "/untrusted-proxies/api/v1/noXForwardedHeadersForwarded")
        .then()
            .statusCode(is(SC_OK));
    }

    @Test
    void whenXForwardHeadersInRequestFromGW_thenXForwardHeadersForwarded() {
        given()
            .config(gatewayCert)
            .log().all()
            .header("x-forwarded-For", "1.1.1.1")
            .header("X-forwarded-Prefix", "/test")
        .when()
            .get(basePath + "/untrusted-proxies/api/v1/xForwardedHeadersForwarded")
        .then()
            .statusCode(is(SC_OK));
    }

    @Test
    void whenXForwardHeadersInRequestFromAdditionalGateway_thenXForwardHeadersForwarded() {
        mutateRemoteAddressFilter.setProxyAddress(ADDITIONAL_GATEWAY_ADDRESS);
        additionalGatewayRegistry.getAdditionalGatewayIpAddressesReference()
            .set(Collections.singleton(ADDITIONAL_GATEWAY_ADDRESS));

        given()
            .log().all()
            .header("x-forwarded-For", "1.1.1.1")
            .header("X-forwarded-Prefix", "/test")
        .when()
            .get(basePath + "/untrusted-proxies/api/v1/xForwardedHeadersForwardedFromAdditionalGateway")
        .then()
            .statusCode(is(SC_OK));
    }

    @Test
    void whenXForwardHeadersInRequestWithClientCert_thenNoXForwardHeadersForwarded() {
        given()
            .config(clientCert)
            .log().all()
            .header("x-Forwarded-for", "1.1.1.1")
            .header("X-forwarded-prefix", "/test")
            .header("forwarded", "for=1.1.1.1;prefix=/test")
        .when()
            .get(basePath + "/untrusted-proxies/api/v1/noXForwardedHeadersForwarded")
        .then()
            .statusCode(is(SC_OK));
    }

}
