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
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpRequestCredentialsTest {

    @Test
    void givenAuthorizationHeader_whenCheckingCredentials_thenFound() {
        ServerHttpRequest request = MockServerHttpRequest.get("/service/api/v1/test")
            .header(HttpHeaders.AUTHORIZATION, "Bearer token")
            .build();

        assertTrue(McpRequestCredentials.hasCredentials(request));
    }

    @Test
    void givenPatHeader_whenCheckingCredentials_thenFound() {
        ServerHttpRequest request = MockServerHttpRequest.get("/service/api/v1/test")
            .header("PRIVATE-TOKEN", "pat")
            .build();

        assertTrue(McpRequestCredentials.hasCredentials(request));
    }

    @Test
    void givenSafTokenHeader_whenCheckingCredentials_thenFound() {
        ServerHttpRequest request = MockServerHttpRequest.get("/service/api/v1/test")
            .header("X-SAF-Token", "saf")
            .build();

        assertTrue(McpRequestCredentials.hasCredentials(request));
    }

    @Test
    void givenForwardedClientCertHeader_whenCheckingCredentials_thenFound() {
        ServerHttpRequest request = MockServerHttpRequest.get("/service/api/v1/test")
            .header("Client-Cert", "encoded")
            .build();

        assertTrue(McpRequestCredentials.hasCredentials(request));
    }

    @Test
    void givenAuthenticationCookie_whenCheckingCredentials_thenFound() {
        ServerHttpRequest request = MockServerHttpRequest.get("/service/api/v1/test")
            .cookie(new org.springframework.http.HttpCookie("apimlAuthenticationToken", "jwt"))
            .build();

        assertTrue(McpRequestCredentials.hasCredentials(request));
    }

    @Test
    void givenJwtCookie_whenCheckingCredentials_thenFound() {
        ServerHttpRequest request = MockServerHttpRequest.get("/service/api/v1/test")
            .cookie(new org.springframework.http.HttpCookie("jwtToken", "jwt"))
            .build();

        assertTrue(McpRequestCredentials.hasCredentials(request));
    }

    @Test
    void givenNoCredential_whenCheckingCredentials_thenNotFound() {
        ServerHttpRequest request = MockServerHttpRequest.get("/service/api/v1/test").build();

        assertFalse(McpRequestCredentials.hasCredentials(request));
    }

    @Test
    void givenOnlyUnrelatedCookie_whenCheckingCredentials_thenNotFound() {
        ServerHttpRequest request = MockServerHttpRequest.get("/service/api/v1/test")
            .cookie(new org.springframework.http.HttpCookie("other", "value"))
            .build();

        assertFalse(McpRequestCredentials.hasCredentials(request));
    }

}
