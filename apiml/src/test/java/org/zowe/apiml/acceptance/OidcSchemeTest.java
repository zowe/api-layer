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

import com.nimbusds.jwt.JWTParser;
import com.sun.net.httpserver.HttpExchange;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.CloseableHttpResponse;
import org.apache.hc.core5.http.ClassicHttpRequest;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpStatus;
import org.apache.hc.core5.http.io.HttpClientResponseHandler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.zowe.apiml.auth.AuthenticationScheme;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.gateway.MockService;
import org.zowe.apiml.util.HttpClientMockHelper;
import org.zowe.apiml.zaas.security.mapping.AuthenticationMapper;

import java.net.HttpCookie;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

import static io.restassured.RestAssured.given;
import static org.apache.http.HttpStatus.SC_OK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * OIDC access token authentication of a service using the {@code zoweJwt} scheme in API ML.
 * <p>
 * The OIDC token is validated against the configured user info endpoint (the {@code apiml.security.oidc.userInfo.uri}
 * endpoint validation) and the OIDC identity is mapped to a mainframe user id. A mapped user gets a Zowe JWT for the
 * mainframe identity, while an unmapped, invalid or unparseable token must not produce any credential for the service.
 * <p>
 * Replaces the microservice-era {@code OIDCTokenProviderEndpointTest} which called the ZAAS
 * {@code /zaas/scheme/zoweJwt} endpoint. The required audience ({@code apiml.security.oidc.aud}) is
 * enforced for every case: the accepted token carries it, the wrong-audience token does not.
 */
@AcceptanceTest
@TestPropertySource(properties = {
    "apiml.security.oidc.enabled=true",
    "apiml.security.oidc.userInfo.uri=https://oidc.provider.com/user/info",
    "apiml.security.oidc.aud=" + OidcSchemeTest.REQUIRED_AUDIENCE
})
class OidcSchemeTest extends AcceptanceTestWithMockServices {

    private static final String SERVICE_ID = "oidc-service";
    private static final String MF_USER = "MFUSER";
    private static final String COOKIE = "apimlAuthenticationToken";
    private static final String BEARER = "Bearer ";

    private static final String VALID_TOKEN = "ewogICJ0eXAiOiAiSldUIiwKICAibm9uY2UiOiAiYVZhbHVlVG9CZVZlcmlmaWVkIiwKICAiYWxnIjogIlJTMjU2IiwKICAia2lkIjogIlNlQ1JldEtleSIKfQ.ewogICJhdWQiOiAiMDAwMDAwMDMtMDAwMC0wMDAwLWMwMDAtMDAwMDAwMDAwMDAwIiwKICAiaXNzIjogImh0dHBzOi8vb2lkYy5wcm92aWRlci5vcmcvYXBwIiwKICAiaWF0IjogMTcyMjUxNDEyOSwKICAibmJmIjogMTcyMjUxNDEyOSwKICAiZXhwIjogODcyMjUxODEyNSwKICAic3ViIjogIm9pZGMudXNlcm5hbWUiCn0.c29tZVNpZ25lZEhhc2hDb2Rl";
    private static final String INVALID_TOKEN = "ewogICJ0eXAiOiAiSldUIiwKICAibm9uY2UiOiAiYVZhbHVlVG9CZVZlcmlmaWVkIiwKICAiYWxnIjogIlJTMjU2IiwKICAia2lkIjogIlNlQ1JldEtleSIKfQ.ewogICJhdWQiOiAiMDAwMDAwMDMtMDAwMC0wMDAwLWMwMDAtMDAwMDAwMDAwMDAwIiwKICAiaXNzIjogImh0dHBzOi8vb2lkYy5wcm92aWRlci5vcmcvYXBwIiwKICAiaWF0IjogMTcyMjUxNDEyOSwKICAibmJmIjogMTcyMjUxNDEyOSwKICAiZXhwIjogODcyMjUxODEyNSwKICAic3ViIjogIm9pZGMudXNlcm5hbWUiLAogICJ0eXBlIjogImludmFsaWQiCn0.c29tZVNpZ25lZEhhc2hDb2Rl";
    static final String REQUIRED_AUDIENCE = "00000003-0000-0000-c000-000000000000";
    private static final String WRONG_AUDIENCE_TOKEN = "eyJ0eXAiOiJKV1QiLCJub25jZSI6ImFWYWx1ZVRvQmVWZXJpZmllZCIsImFsZyI6IlJTMjU2Iiwia2lkIjoiU2VDUmV0S2V5In0.eyJhdWQiOiJBUElNTC1vdGhlci1hdWRpZW5jZSIsImlzcyI6Imh0dHBzOi8vb2lkYy5wcm92aWRlci5vcmcvYXBwIiwiaWF0IjoxNzIyNTE0MTI5LCJuYmYiOjE3MjI1MTQxMjksImV4cCI6ODcyMjUxODEyNSwic3ViIjoib2lkYy51c2VybmFtZSJ9.c29tZVNpZ25lZEhhc2hDb2Rl";

    @MockitoBean(name = "oidcMapper")
    AuthenticationMapper oidcMapper;

    @MockitoSpyBean(name = "secureHttpClientWithKeystore")
    CloseableHttpClient secureHttpClientWithKeystore;

    private MockService service;

    private static String cookieValue(HttpExchange exchange, String cookieName) {
        List<String> cookieHeaders = exchange.getRequestHeaders().get("Cookie");
        if (cookieHeaders == null || cookieHeaders.isEmpty()) {
            return null;
        }

        List<String> allCookies = new ArrayList<>();
        for (String cookies : cookieHeaders) {
            allCookies.addAll(Arrays.asList(cookies.split(";")));
        }
        List<HttpCookie> matching = allCookies.stream()
            .map(HttpCookie::parse)
            .flatMap(Collection::stream)
            .filter(c -> StringUtils.equalsIgnoreCase(cookieName, c.getName()))
            .toList();
        assertTrue(matching.size() <= 1, "the cookie " + cookieName + " must not be sent more than once");
        return matching.isEmpty() ? null : matching.get(0).getValue();
    }

    private static void assertNoZoweToken(HttpExchange exchange) {
        assertNull(cookieValue(exchange, COOKIE), "no Zowe token may be issued");
        assertNotNull(exchange.getRequestHeaders().getFirst(ApimlConstants.AUTH_FAIL_HEADER),
            ApimlConstants.AUTH_FAIL_HEADER + " must tell the service that authentication failed");
    }

    @BeforeAll
    void createMockService() {
        service = mockService(SERVICE_ID).scope(MockService.Scope.CLASS)
            .authenticationScheme(AuthenticationScheme.ZOWE_JWT)
            .addEndpoint("/" + SERVICE_ID + "/mapped")
                .assertion(exchange -> {
                    String cookie = cookieValue(exchange, COOKIE);
                    assertNotNull(cookie, "the mapped user must receive a Zowe token");
                    assertEquals(BEARER + cookie, exchange.getRequestHeaders().getFirst(HttpHeaders.AUTHORIZATION),
                        "the Zowe token must be sent as a bearer token");
                    String subject;
                    try {
                        subject = JWTParser.parse(cookie).getJWTClaimsSet().getSubject();
                    } catch (Exception e) {
                        throw new AssertionError("The Zowe token is not a JWT", e);
                    }
                    assertEquals(MF_USER, subject, "the Zowe token must be issued for the mapped mainframe user");
                    assertNull(cookieValue(exchange, COOKIE + ".2"), "the client token must not be forwarded");
                    assertEquals("mycookievalue", cookieValue(exchange, "mycookie"), "non-credential cookies must be forwarded");
                })
            .and()
            .addEndpoint("/" + SERVICE_ID + "/unmapped")
                .assertion(OidcSchemeTest::assertNoZoweToken)
            .and()
            .addEndpoint("/" + SERVICE_ID + "/rejected")
                .assertion(OidcSchemeTest::assertNoZoweToken)
            .and()
            .start();
    }

    private CloseableHttpResponse createResponse(int responseCode, String body, Header... headers) {
        CloseableHttpResponse response = mock(CloseableHttpResponse.class);
        HttpClientMockHelper.mockResponse(response, responseCode, body, headers);
        return response;
    }

    @BeforeEach
    void mockUserInfoEndpoint() throws Exception {
        Mockito.doAnswer(invocation -> {
            HttpGet request = invocation.getArgument(0);
            String authHeader = request.getFirstHeader(HttpHeaders.AUTHORIZATION).getValue();
            if (Strings.CS.equals(BEARER + VALID_TOKEN, authHeader)
                || Strings.CS.equals(BEARER + WRONG_AUDIENCE_TOKEN, authHeader)) {
                return HttpClientMockHelper.invokeResponseHandler(invocation, createResponse(HttpStatus.SC_OK, "{\"detail\":\"information\"}"));
            }
            return HttpClientMockHelper.invokeResponseHandler(invocation, createResponse(HttpStatus.SC_UNAUTHORIZED, "{\"error\":\"message\"}"));
        }).when(secureHttpClientWithKeystore).execute(
            ArgumentMatchers.any(ClassicHttpRequest.class), ArgumentMatchers.any(HttpClientResponseHandler.class));
    }

    @Test
    void givenValidTokenWithMapping_whenCallingZoweJwtService_thenZoweTokenForMappedUserIsPropagated() {
        when(oidcMapper.mapToMainframeUserId(any())).thenReturn(MF_USER);

        given()
            .header(HttpHeaders.AUTHORIZATION, BEARER + VALID_TOKEN)
            .cookie(COOKIE + ".2", "stale")
            .cookie("mycookie", "mycookievalue")
        .when()
            .get(basePath + "/" + SERVICE_ID + "/api/v1/mapped")
        .then()
            .statusCode(SC_OK);

        assertNotEquals(0, servicesCalled("/" + SERVICE_ID + "/mapped"));
    }

    @Test
    void givenValidTokenWithoutMapping_whenCallingZoweJwtService_thenNoZoweTokenIsIssued() {
        when(oidcMapper.mapToMainframeUserId(any())).thenReturn(null);

        given()
            .header(HttpHeaders.AUTHORIZATION, BEARER + VALID_TOKEN)
            .cookie(COOKIE + ".2", "stale")
        .when()
            .get(basePath + "/" + SERVICE_ID + "/api/v1/unmapped")
        .then()
            .statusCode(SC_OK);

        assertNotEquals(0, servicesCalled("/" + SERVICE_ID + "/unmapped"));
    }

    @Test
    void givenInvalidToken_whenCallingZoweJwtService_thenNoZoweTokenIsIssued() {
        when(oidcMapper.mapToMainframeUserId(any())).thenReturn(MF_USER);

        given()
            .header(HttpHeaders.AUTHORIZATION, BEARER + INVALID_TOKEN)
            .cookie(COOKIE + ".2", "stale")
        .when()
            .get(basePath + "/" + SERVICE_ID + "/api/v1/rejected")
        .then()
            .statusCode(SC_OK);

        assertNotEquals(0, servicesCalled("/" + SERVICE_ID + "/rejected"));
    }

    @Test
    void givenUnparseableToken_whenCallingZoweJwtService_thenNoZoweTokenIsIssued() {
        when(oidcMapper.mapToMainframeUserId(any())).thenReturn(MF_USER);

        given()
            .header(HttpHeaders.AUTHORIZATION, BEARER + "X" + INVALID_TOKEN)
            .cookie(COOKIE + ".2", "stale")
        .when()
            .get(basePath + "/" + SERVICE_ID + "/api/v1/rejected")
        .then()
            .statusCode(SC_OK);

        assertNotEquals(0, servicesCalled("/" + SERVICE_ID + "/rejected"));
    }

    @Test
    void givenTokenWithoutRequiredAudience_whenCallingZoweJwtService_thenNoZoweTokenIsIssued() {
        when(oidcMapper.mapToMainframeUserId(any())).thenReturn(MF_USER);

        given()
            .header(HttpHeaders.AUTHORIZATION, BEARER + WRONG_AUDIENCE_TOKEN)
            .cookie(COOKIE + ".2", "stale")
        .when()
            .get(basePath + "/" + SERVICE_ID + "/api/v1/rejected")
        .then()
            .statusCode(SC_OK);

        assertNotEquals(0, servicesCalled("/" + SERVICE_ID + "/rejected"));
    }

    private int servicesCalled(String path) {
        return service.getEndpoints().get(path).getCounter();
    }

}
