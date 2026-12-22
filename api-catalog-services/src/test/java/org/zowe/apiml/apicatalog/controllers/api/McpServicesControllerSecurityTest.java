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
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.zowe.apiml.apicatalog.mcp.McpToolsService;
import org.zowe.apiml.apicatalog.model.McpServiceToolsResponse;
import org.zowe.apiml.security.client.service.GatewaySecurity;
import org.zowe.apiml.security.common.token.QueryResponse;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Collections;
import java.util.Date;
import java.util.List;

import static org.apache.hc.core5.http.HttpHeaders.AUTHORIZATION;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.zowe.apiml.security.SecurityUtils.COOKIE_AUTH_NAME;

@AutoConfigureWebTestClient
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(RandomPortWebTestClientSslConfiguration.class)
class McpServicesControllerSecurityTest {

    private static final String TOOLS_URL = "/apicatalog/mcp/services/mcpservice/tools";
    private static final String VALID_TOKEN = plainJwt("user");
    private static final String INVALID_TOKEN = "invalid.jwt.token";

    @MockitoBean
    private GatewaySecurity gatewaySecurity;

    @MockitoBean
    private McpToolsService mcpToolsService;

    @Autowired
    private WebTestClient webTestClient;

    private static String plainJwt(String userId) {
        long expiration = Instant.now().plusSeconds(3600).getEpochSecond();
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String header = encoder.encodeToString("{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8));
        String payload = encoder.encodeToString(
            ("{\"sub\":\"" + userId + "\",\"iss\":\"APIML\",\"exp\":" + expiration + "}")
                .getBytes(StandardCharsets.UTF_8));
        return header + "." + payload + ".";
    }

    @BeforeEach
    void setUp() {
        Date now = new Date();
        when(gatewaySecurity.query(VALID_TOKEN)).thenReturn(new QueryResponse(
            "domain", "user", now, new Date(now.getTime() + 3600_000L), "issuer", Collections.singletonList("scope"), null));
        when(gatewaySecurity.query(INVALID_TOKEN)).thenThrow(new BadCredentialsException("unauthorized"));
        when(mcpToolsService.getServiceTools(eq("mcpservice"), any())).thenReturn(Mono.just(
            ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .body((Object) new McpServiceToolsResponse("mcpservice",
                    McpServiceToolsResponse.SOURCE_GATEWAY_REGISTRY, null, null, null, List.of()))));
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

    @Test
    void givenValidBearerToken_whenGetMcpTools_thenOk() {
        webTestClient.get().uri(TOOLS_URL)
            .header(AUTHORIZATION, "Bearer " + VALID_TOKEN)
            .exchange()
            .expectStatus().isOk()
            .expectBody().jsonPath("source").isEqualTo("gateway-registry");
        verify(mcpToolsService).getServiceTools(eq("mcpservice"), any());
    }

    @Test
    void givenValidAuthenticationCookie_whenGetMcpTools_thenOk() {
        webTestClient.get().uri(TOOLS_URL)
            .cookie(COOKIE_AUTH_NAME, VALID_TOKEN)
            .exchange()
            .expectStatus().isOk()
            .expectBody().jsonPath("source").isEqualTo("gateway-registry");
        verify(mcpToolsService).getServiceTools(eq("mcpservice"), any());
    }

}
