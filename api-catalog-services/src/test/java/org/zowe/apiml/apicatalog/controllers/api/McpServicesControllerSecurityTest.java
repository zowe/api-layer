/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.controllers.api;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.zowe.apiml.apicatalog.mcp.McpToolsService;
import org.zowe.apiml.security.client.service.GatewaySecurityService;


import static org.apache.hc.core5.http.HttpHeaders.AUTHORIZATION;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@AutoConfigureWebTestClient
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(RandomPortWebTestClientSslConfiguration.class)
class McpServicesControllerSecurityTest {

    private static final String TOOLS_URL = "/apicatalog/mcp/services/mcpservice/tools";
    private static final String INVALID_TOKEN = "invalid.jwt.token";

    @MockitoBean
    private GatewaySecurityService gatewaySecurity;

    @MockitoBean
    private McpToolsService mcpToolsService;

    @Autowired
    private WebTestClient webTestClient;

    @BeforeEach
    void setUp() {
        when(gatewaySecurity.query(INVALID_TOKEN)).thenThrow(new BadCredentialsException("unauthorized"));
    }

    @Test
    void givenNoCredentials_whenGetMcpTools_thenUnauthorized() {
        webTestClient.get().uri(TOOLS_URL)
            .exchange()
            .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED.value());
        verify(mcpToolsService, never()).getServiceTools(any(), any());
    }

    @Test
    void givenInvalidBearerToken_whenGetMcpTools_thenUnauthorized() {
        webTestClient.get().uri(TOOLS_URL)
            .header(AUTHORIZATION, "Bearer " + INVALID_TOKEN)
            .exchange()
            .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED.value());
        verify(mcpToolsService, never()).getServiceTools(any(), any());
    }

}
