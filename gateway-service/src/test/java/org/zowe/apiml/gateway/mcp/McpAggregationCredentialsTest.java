/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.mcp;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.SslInfo;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.gateway.x509.ForwardClientCertFilterFactory;
import org.zowe.apiml.security.SecurityUtils;

import java.security.cert.X509Certificate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class McpAggregationCredentialsTest {

    @Test
    void givenAuthorizationHeader_whenForward_thenOnlyTheCredentialIsCopied() {
        var request = MockServerHttpRequest.post("/gateway/api/v1/mcp")
            .header(HttpHeaders.AUTHORIZATION, "Bearer token-1")
            .header(HttpHeaders.ACCEPT, "application/json")
            .header(McpMessage.SESSION_ID_HEADER, "aggregated-session")
            .header(HttpHeaders.COOKIE, "other=value")
            .build();

        HttpHeaders forwarded = McpAggregationCredentials.forwardable(request);

        assertEquals("Bearer token-1", forwarded.getFirst(HttpHeaders.AUTHORIZATION));
        assertEquals(1, forwarded.size());
        assertNull(forwarded.getFirst(HttpHeaders.ACCEPT));
        assertNull(forwarded.getFirst(McpMessage.SESSION_ID_HEADER));
        assertNull(forwarded.getFirst(HttpHeaders.COOKIE));
    }

    @Test
    void givenTokenHeaders_whenForward_thenBothAreCopied() {
        var request = MockServerHttpRequest.post("/gateway/api/v1/mcp")
            .header(ApimlConstants.PAT_HEADER_NAME, "pat-1")
            .header(ApimlConstants.SAF_TOKEN_HEADER, "saf-1")
            .build();

        HttpHeaders forwarded = McpAggregationCredentials.forwardable(request);

        assertEquals("pat-1", forwarded.getFirst(ApimlConstants.PAT_HEADER_NAME));
        assertEquals("saf-1", forwarded.getFirst(ApimlConstants.SAF_TOKEN_HEADER));
    }

    @Test
    void givenCookies_whenForward_thenOnlyCredentialCookiesAreCopied() {
        var request = MockServerHttpRequest.post("/gateway/api/v1/mcp")
            .cookie(new org.springframework.http.HttpCookie(SecurityUtils.COOKIE_AUTH_NAME, "jwt-1"))
            .cookie(new org.springframework.http.HttpCookie("personalAccessToken", "pat-2"))
            .cookie(new org.springframework.http.HttpCookie("tracking", "track-1"))
            .cookie(new org.springframework.http.HttpCookie("LtpaToken2", "ltpa-3"))
            .build();

        HttpHeaders forwarded = McpAggregationCredentials.forwardable(request);

        String cookie = forwarded.getFirst(HttpHeaders.COOKIE);
        assertNotNull(cookie);
        assertTrue(cookie.contains(SecurityUtils.COOKIE_AUTH_NAME + "=jwt-1"));
        assertTrue(cookie.contains("personalAccessToken=pat-2"));
        assertTrue(cookie.contains("LtpaToken2=ltpa-3"));
        assertTrue(!cookie.contains("tracking"));
    }

    @Test
    void givenClientCertificateInTls_whenForward_thenItIsEncodedInTheClientCertHeader() throws Exception {
        X509Certificate certificate = mock(X509Certificate.class);
        when(certificate.getEncoded()).thenReturn(new byte[]{1, 2, 3, 4});
        SslInfo sslInfo = new SslInfo() {
            @Override
            public String getSessionId() {
                return "tls-session";
            }

            @Override
            public X509Certificate[] getPeerCertificates() {
                return new X509Certificate[]{certificate};
            }
        };
        var request = MockServerHttpRequest.post("/gateway/api/v1/mcp").sslInfo(sslInfo).build();

        HttpHeaders forwarded = McpAggregationCredentials.forwardable(request);

        assertEquals("AQIDBA==", forwarded.getFirst(ForwardClientCertFilterFactory.CLIENT_CERT_HEADER));
    }

    @Test
    void givenForwardedClientCertHeader_whenForward_thenItIsCopied() {
        var request = MockServerHttpRequest.post("/gateway/api/v1/mcp")
            .header(ForwardClientCertFilterFactory.CLIENT_CERT_HEADER, "Zm9yd2FyZGVk")
            .build();

        HttpHeaders forwarded = McpAggregationCredentials.forwardable(request);

        assertEquals("Zm9yd2FyZGVk", forwarded.getFirst(ForwardClientCertFilterFactory.CLIENT_CERT_HEADER));
    }

    @Test
    void givenRequestWithoutCredentials_whenForward_thenNothingIsForwarded() {
        var request = MockServerHttpRequest.post("/gateway/api/v1/mcp")
            .header("X-Forwarded-For", "1.2.3.4")
            .header(HttpHeaders.USER_AGENT, "client")
            .build();

        HttpHeaders forwarded = McpAggregationCredentials.forwardable(request);

        assertTrue(forwarded.isEmpty());
    }

}
