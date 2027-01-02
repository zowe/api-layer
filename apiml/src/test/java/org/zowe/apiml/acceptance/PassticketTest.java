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
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.auth.AuthenticationScheme;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.gateway.MockService;
import org.zowe.apiml.passticket.PassTicketService;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

import static io.restassured.RestAssured.given;
import static org.apache.http.HttpStatus.SC_INTERNAL_SERVER_ERROR;
import static org.apache.http.HttpStatus.SC_NO_CONTENT;
import static org.apache.http.HttpStatus.SC_OK;
import static org.apache.http.HttpStatus.SC_UNAUTHORIZED;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * HTTP Basic PassTicket authentication scheme through the gateway.
 * <p>
 * PassTickets come from the z/OS platform mock on the test class path, which API ML finds the way it finds the z/OS
 * class on the mainframe. The test asserts the Basic credentials the southbound service receives and the error paths: invalid credentials are ignored
 * (the request is passed through unchanged and the service decides), and a PassTicket that cannot be generated stops
 * the request before it reaches the service.
 */
@AcceptanceTest
class PassticketTest extends AcceptanceTestWithMockServices {

    private static final String USER_ID = "USER";
    private static final String SERVICE_ID = "serviceusingpassticket";
    private static final String SERVICE_ID_INVALID_APPLID = "servicewithinvalidapplid";
    private static final String COOKIE_NAME = "apimlAuthenticationToken";
    private static final String APPLID = "IZUDFLT";
    private static final String INVALID_APPLID = "XBADAPPL";
    private static final String INVALID_TOKEN = "invalid-token";

    private MockService service;
    private MockService serviceWithInvalidApplid;

    @BeforeAll
    void createMockServices() throws JsonProcessingException {
        service = mockService(SERVICE_ID).scope(MockService.Scope.CLASS)
            .authenticationScheme(AuthenticationScheme.HTTP_BASIC_PASSTICKET).applid(APPLID)
            .addEndpoint("/" + SERVICE_ID + "/translate")
                .assertion(exchange -> assertValidPassTicket(exchange.getRequestHeaders().getFirst("Authorization")))
                .assertion(exchange -> assertNull(cookieValue(exchange, COOKIE_NAME),
                    "the Zowe token must not be forwarded to the service"))
                .assertion(exchange -> assertNull(exchange.getRequestHeaders().getFirst("X-SAF-Token")))
                .assertion(exchange -> assertNull(exchange.getRequestHeaders().getFirst(ApimlConstants.AUTH_FAIL_HEADER),
                    "there must be no authentication failure header on success"))
            .and()
            .addEndpoint("/" + SERVICE_ID + "/ignore")
                .responseCode(SC_UNAUTHORIZED).contentType("application/json").bodyJson("{\"status\":\"ok\"}")
                .assertion(exchange -> assertNull(exchange.getRequestHeaders().getFirst("Authorization"),
                    "no PassTicket may be generated for invalid credentials"))
                .assertion(exchange -> assertEquals(INVALID_TOKEN, cookieValue(exchange, COOKIE_NAME),
                    "the invalid credential must be forwarded unchanged"))
                .assertion(exchange -> assertNotNull(exchange.getRequestHeaders().getFirst(ApimlConstants.AUTH_FAIL_HEADER),
                    "the service must be told that authentication failed"))
            .and()
            .start();

        serviceWithInvalidApplid = mockService(SERVICE_ID_INVALID_APPLID).scope(MockService.Scope.CLASS)
            .authenticationScheme(AuthenticationScheme.HTTP_BASIC_PASSTICKET).applid(INVALID_APPLID)
            .addEndpoint("/" + SERVICE_ID_INVALID_APPLID + "/translate")
            .and()
            .start();
    }

    /**
     * The service must receive Basic credentials with a PassTicket the platform accepts for the user and the
     * APPLID of the service.
     */
    private static void assertValidPassTicket(String authorization) {
        assertNotNull(authorization, "the service must receive Basic credentials");
        assertTrue(authorization.startsWith("Basic "), "the service must receive Basic credentials");
        String[] credentials = new String(Base64.getDecoder().decode(authorization.substring("Basic ".length())), StandardCharsets.UTF_8)
            .split(":", 2);
        assertEquals(USER_ID, credentials[0]);
        assertDoesNotThrow(() -> new PassTicketService().evaluate(USER_ID, APPLID, credentials[1]),
            "the PassTicket must be valid for the user and the APPLID of the service");
    }

    private static String cookieValue(HttpExchange exchange, String cookieName) {
        List<String> cookieHeaders = exchange.getRequestHeaders().get("Cookie");
        if (cookieHeaders == null || cookieHeaders.isEmpty()) {
            return null;
        }
        return cookieHeaders.stream()
            .flatMap(header -> Arrays.stream(header.split(";")))
            .map(String::trim)
            .filter(cookie -> cookie.startsWith(cookieName + "="))
            .map(cookie -> cookie.substring(cookieName.length() + 1))
            .findFirst()
            .orElse(null);
    }

    @BeforeEach
    void setUp() throws JsonProcessingException {
        mockZosmfSuccess();
    }

    private String login() {
        Response login = given().auth().preemptive().basic(USER_ID, "validPassword")
            .post(basePath + "/gateway/api/v1/auth/login");
        login.then().statusCode(SC_NO_CONTENT);
        return login.getCookie(COOKIE_NAME);
    }

    @Test
    void whenRequestingPassticketForAllowedAPPLID_thenTranslate() {
        String token = login();

        given()
            .cookie(COOKIE_NAME, token)
        .when()
            .get(basePath + "/" + SERVICE_ID + "/api/v1/translate")
        .then()
            .statusCode(SC_OK);

        assertEquals(1, service.getCounter());
    }

    @Test
    void whenCredentialsAreInvalid_thenIgnoreTransformation() {
        given()
            .cookie(COOKIE_NAME, INVALID_TOKEN)
        .when()
            .get(basePath + "/" + SERVICE_ID + "/api/v1/ignore")
        .then()
            .statusCode(SC_UNAUTHORIZED)
            .body("status", is("ok"));

        assertEquals(1, service.getCounter());
    }

    @Test
    void whenPassticketCannotBeGenerated_thenReturnErrorAndDoNotCallService() {
        String token = login();

        given()
            .cookie(COOKIE_NAME, token)
        .when()
            .get(basePath + "/" + SERVICE_ID_INVALID_APPLID + "/api/v1/translate")
        .then()
            .statusCode(SC_INTERNAL_SERVER_ERROR)
            .body("messages[0].messageKey", is("org.zowe.apiml.gateway.zaas.internalServerError"));

        assertEquals(0, serviceWithInvalidApplid.getCounter(), "the service must not be called when the PassTicket cannot be generated");
    }

}
