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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.sun.net.httpserver.HttpExchange;
import io.restassured.response.Response;
import org.apache.commons.lang3.StringUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.zowe.apiml.auth.AuthenticationScheme;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.gateway.MockService;
import org.zowe.apiml.passticket.PassTicketService;
import org.zowe.apiml.zaas.security.service.saf.SafIdtProvider;

import java.net.HttpCookie;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

import static io.restassured.RestAssured.given;
import static org.apache.http.HttpStatus.SC_NO_CONTENT;
import static org.apache.http.HttpStatus.SC_OK;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.zowe.apiml.constants.ApimlConstants.SAF_TOKEN_HEADER;

/**
 * Propagation of the SAF Identity Token scheme through the gateway.
 * <p>
 * The SAF ID token itself is produced by the SAF provider ({@code SafIdtProvider}); it is mocked so that the test
 * observes what the gateway does with it: the token is added to the request for the service, the credentials of
 * the client (including credential headers and cookies, which a client could try to spoof) are removed, and no token
 * is created at all when the request has no valid authentication.
 */
@AcceptanceTest
class SafIdtSchemeTest extends AcceptanceTestWithMockServices {

    private static final String SERVICE_ID = "safidt-service";
    private static final String APPLID = "IZUDFLT";
    private static final String USER_ID = "USER";
    private static final String SAF_IDT = "eyJhbGciOiJSUzI1NiJ9.c2FmSWR0.dummy";
    private static final String AUTH_FAIL_MISSING = "ZWEAG160E No authentication provided in the request";
    private static final String COOKIE = "apimlAuthenticationToken";
    private static final String[] CERTIFICATE_HEADERS = {
        "X-Certificate-Public", "X-Certificate-DistinguishedName", "X-Certificate-CommonName", "Client-Cert"
    };

    @MockitoBean
    SafIdtProvider safIdtProvider;

    private String loginToken;
    private String passTicketUsedForSafIdt;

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

    private static void assertNoClientCredential(HttpExchange exchange) {
        assertNull(exchange.getRequestHeaders().getFirst(HttpHeaders.AUTHORIZATION), "the client Authorization header must not be forwarded");
        for (String header : CERTIFICATE_HEADERS) {
            assertNull(exchange.getRequestHeaders().getFirst(header), header + " must not be forwarded");
        }
        assertNull(cookieValue(exchange, "apimlAuthenticationToken"));
        assertNull(cookieValue(exchange, "apimlAuthenticationToken.2"));
        assertNull(cookieValue(exchange, "personalAccessToken"));
        assertNull(cookieValue(exchange, "jwtToken"));
        assertNull(cookieValue(exchange, "LtpaToken2"));
    }

    @BeforeAll
    void createMockService() {
        mockService(SERVICE_ID).scope(MockService.Scope.CLASS)
            .authenticationScheme(AuthenticationScheme.SAF_IDT).applid(APPLID)
            .addEndpoint("/" + SERVICE_ID + "/valid")
                .assertion(exchange -> assertEquals(SAF_IDT, exchange.getRequestHeaders().getFirst(SAF_TOKEN_HEADER),
                    "the generated SAF ID token must be sent to the service"))
                .assertion(SafIdtSchemeTest::assertNoClientCredential)
            .and()
            .addEndpoint("/" + SERVICE_ID + "/sanitize")
                .assertion(exchange -> assertEquals(SAF_IDT, exchange.getRequestHeaders().getFirst(SAF_TOKEN_HEADER),
                    "the client supplied X-SAF-Token must be replaced by the generated SAF ID token"))
                .assertion(SafIdtSchemeTest::assertNoClientCredential)
                .assertion(exchange -> assertEquals("myvalue", exchange.getRequestHeaders().getFirst("myheader"),
                    "non-credential headers must be forwarded"))
                .assertion(exchange -> assertEquals("mycookievalue", cookieValue(exchange, "mycookie"),
                    "non-credential cookies must be forwarded"))
            .and()
            .addEndpoint("/" + SERVICE_ID + "/noauth")
                .assertion(exchange -> assertNull(exchange.getRequestHeaders().getFirst(SAF_TOKEN_HEADER),
                    "no SAF ID token may be propagated without authentication"))
                .assertion(exchange -> assertEquals(AUTH_FAIL_MISSING, exchange.getRequestHeaders().getFirst(ApimlConstants.AUTH_FAIL_HEADER)))
            .and()
            .start();
    }

    @BeforeEach
    void setUp() throws JsonProcessingException {
        mockZosmfSuccess();
        when(safIdtProvider.generate(anyString(), any(char[].class), anyString())).thenAnswer(invocation -> {
            passTicketUsedForSafIdt = new String((char[]) invocation.getArgument(1));
            return SAF_IDT;
        });

        Response login = given().auth().preemptive().basic(USER_ID, "validPassword")
            .post(basePath + "/gateway/api/v1/auth/login");
        login.then().statusCode(SC_NO_CONTENT);
        loginToken = login.getCookie(COOKIE);
    }

    @Test
    void givenValidCredentials_whenCallingSafIdtService_thenGeneratedSafIdTokenIsPropagated() {
        given()
            .cookie(COOKIE, loginToken)
        .when()
            .get(basePath + "/" + SERVICE_ID + "/api/v1/valid")
        .then()
            .statusCode(SC_OK);

        verify(safIdtProvider).generate(eq(USER_ID), any(char[].class), eq(APPLID));
        // the PassTicket comes from the z/OS platform mock on the test class path
        assertDoesNotThrow(() -> new PassTicketService().evaluate(USER_ID, APPLID, passTicketUsedForSafIdt),
            "the SAF ID token must be requested with a PassTicket generated for the service APPLID");
    }

    @Test
    void givenSpoofedCredentialHeadersAndCookies_whenCallingSafIdtService_thenOnlyNonCredentialDataIsForwarded() {
        given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + loginToken)
            .header("myheader", "myvalue")
            .header(SAF_TOKEN_HEADER, "spoofed")
            .header("X-Certificate-Public", "spoofed")
            .header("X-Certificate-DistinguishedName", "spoofed")
            .header("X-Certificate-CommonName", "spoofed")
            .header("Client-Cert", "spoofed")
            .cookie("apimlAuthenticationToken.2", "jwt2")
            .cookie("personalAccessToken", "pat")
            .cookie("jwtToken", "jwtToken")
            .cookie("LtpaToken2", "LtpaToken2")
            .cookie("mycookie", "mycookievalue")
        .when()
            .get(basePath + "/" + SERVICE_ID + "/api/v1/sanitize")
        .then()
            .statusCode(SC_OK);
    }

    @Test
    void givenNoCredentials_whenCallingSafIdtService_thenNoSafIdTokenIsPropagated() {
        given()
        .when()
            .get(basePath + "/" + SERVICE_ID + "/api/v1/noauth")
        .then()
            .statusCode(SC_OK);

        verify(safIdtProvider, never()).generate(anyString(), any(char[].class), anyString());
    }

}
