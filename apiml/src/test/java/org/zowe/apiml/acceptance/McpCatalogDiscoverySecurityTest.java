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

import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.JWTParser;
import com.nimbusds.jwt.PlainJWT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.zowe.apiml.apicatalog.mcp.McpToolsService;
import org.zowe.apiml.apicatalog.model.McpServiceToolsResponse;
import org.zowe.apiml.handler.LocalTokenProvider;
import org.zowe.apiml.security.common.token.QueryResponse;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.Date;
import java.util.List;

import static io.restassured.RestAssured.given;
import static org.apache.hc.core5.http.HttpStatus.SC_OK;
import static org.apache.hc.core5.http.HttpStatus.SC_UNAUTHORIZED;
import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Verifies that the MCP tools endpoint of the API Catalog in the modulith is protected like the
 * other Catalog APIs: anonymous requests are rejected before the discovery runs, authenticated
 * requests reach the tools service.
 */
@AcceptanceTest
class McpCatalogDiscoverySecurityTest extends AcceptanceTestWithBasePath {

    private static final String TOOLS_URL = "/apicatalog/api/v1/mcp/services/mcpservice/tools";
    private static final String USER_ID = "USER";

    @MockitoBean
    private LocalTokenProvider tokenProvider;

    @MockitoBean
    private McpToolsService mcpToolsService;

    @BeforeEach
    void setUp() {
        when(tokenProvider.validateToken(any())).thenAnswer(invocation -> {
            String jwt = invocation.getArgument(0);
            String userId = JWTParser.parse(jwt).getJWTClaimsSet().getSubject();
            return Mono.just(new QueryResponse(
                null, userId, new Date(), Date.from(Instant.now().plus(Duration.ofHours(1))),
                QueryResponse.Source.ZOWE.value, Collections.emptyList(), QueryResponse.Source.ZOWE
            ));
        });
        when(mcpToolsService.getServiceTools(eq("mcpservice"), any())).thenReturn(Mono.just(
            ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body((Object) new McpServiceToolsResponse(
                "mcpservice", McpServiceToolsResponse.SOURCE_GATEWAY_REGISTRY, null, null, null, List.of()))));
    }

    private String login() {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
            .subject(USER_ID)
            .issuer(QueryResponse.Source.ZOWE.value)
            .issueTime(Date.from(now))
            .expirationTime(Date.from(now.plus(Duration.ofHours(1))))
            .build();
        return new PlainJWT(claims).serialize();
    }

    @Test
    void givenNoCredentials_whenGetCatalogMcpTools_thenRejectedBeforeToolsService() {
        given()
        .when()
            .get(basePath + TOOLS_URL)
        .then()
            .statusCode(SC_UNAUTHORIZED)
            .header(HttpHeaders.WWW_AUTHENTICATE, "Basic");

        verify(mcpToolsService, never()).getServiceTools(any(), any());
    }

    @Test
    void givenValidJwt_whenGetCatalogMcpTools_thenReachesToolsService() {
        given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + login())
        .when()
            .get(basePath + TOOLS_URL)
        .then()
            .statusCode(SC_OK)
            .body("source", is(McpServiceToolsResponse.SOURCE_GATEWAY_REGISTRY));

        verify(mcpToolsService).getServiceTools(eq("mcpservice"), any());
    }

}
