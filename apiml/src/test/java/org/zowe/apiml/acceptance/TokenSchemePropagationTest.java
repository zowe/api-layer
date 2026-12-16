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

import com.sun.net.httpserver.HttpExchange;
import org.apache.commons.lang3.StringUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.zowe.apiml.auth.AuthenticationScheme;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.gateway.MockService;

import java.net.HttpCookie;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static io.restassured.RestAssured.given;
import static org.apache.http.HttpStatus.SC_OK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Credential propagation of the authentication schemes when the request cannot be authenticated.
 * <p>
 * In the modulith the schemes are evaluated in-process ({@code ZaasSchemeTransformApi}), so instead of mocking
 * a separate ZAAS instance the test drives the real transformation with credentials that are missing or invalid
 * and observes what reaches the southbound service.
 * <p>
 * Replaces the microservice-era {@code TokenSchemeTest} cases "no credentials", "invalid credentials" and
 * "invalid ZAAS response" (all of them ended up as "credentials are not propagated"). The ZAAS high availability
 * and ZAAS HTTP request/response cases of that test are obsolete - ZAAS runs inside the gateway.
 */
@AcceptanceTest
class TokenSchemePropagationTest extends AcceptanceTestWithMockServices {

    private static final List<String> SCHEMES = List.of("zoweJwt", "safIdt", "httpBasicPassTicket");
    private static final String APPLID = "IZUDFLT";
    private static final String INVALID_TOKEN = "invalid-token";
    private static final String INVALID_BEARER = "Bearer " + INVALID_TOKEN;
    private static final String[] CERTIFICATE_HEADERS = {
        "X-Certificate-Public", "X-Certificate-DistinguishedName", "X-Certificate-CommonName", "Client-Cert"
    };

    private final Map<String, MockService> services = new ConcurrentHashMap<>();

    private static String serviceId(String scheme) {
        return scheme.toLowerCase() + "-service";
    }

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
        assertFalse(matching.size() > 1, "the cookie " + cookieName + " must not be sent more than once");
        return matching.isEmpty() ? null : matching.get(0).getValue();
    }

    /**
     * Neither a transformed credential nor a forwarded client certificate may be present and the service has to be
     * informed that authentication failed.
     */
    private static void assertNoTransformedCredential(HttpExchange exchange) {
        assertNull(exchange.getRequestHeaders().getFirst("X-SAF-Token"), "the SAF ID token must not be propagated");
        assertNull(cookieValue(exchange, "jwtToken"), "the z/OSMF JWT cookie must not be propagated");
        assertNull(cookieValue(exchange, "LtpaToken2"), "the LTPA cookie must not be propagated");
        assertNull(cookieValue(exchange, "personalAccessToken"), "the PAT cookie must not be propagated");
        for (String header : CERTIFICATE_HEADERS) {
            assertNull(exchange.getRequestHeaders().getFirst(header), header + " must never be forwarded on authentication failure");
        }
        assertNotNull(exchange.getRequestHeaders().getFirst(ApimlConstants.AUTH_FAIL_HEADER),
            ApimlConstants.AUTH_FAIL_HEADER + " must tell the service that authentication failed");
    }

    @BeforeAll
    void createMockServices() {
        for (String scheme : SCHEMES) {
            String serviceId = serviceId(scheme);
            services.put(serviceId, mockService(serviceId).scope(MockService.Scope.CLASS)
                .authenticationScheme(AuthenticationScheme.fromString(scheme))
                .applid(APPLID)
                .addEndpoint("/" + serviceId + "/nocreds")
                    .assertion(exchange -> assertFalse(exchange.getRequestHeaders().containsKey(HttpHeaders.AUTHORIZATION),
                        "no Authorization header may be propagated when there are no credentials"))
                    .assertion(exchange -> assertNull(cookieValue(exchange, "apimlAuthenticationToken"),
                        "no token cookie may be propagated when there are no credentials"))
                    .assertion(TokenSchemePropagationTest::assertNoTransformedCredential)
                .and()
                .addEndpoint("/" + serviceId + "/invalid-creds")
                    .assertion(exchange -> assertEquals(INVALID_BEARER, exchange.getRequestHeaders().getFirst(HttpHeaders.AUTHORIZATION),
                        "the client credential must be forwarded unchanged, no scheme credential may replace it"))
                    .assertion(exchange -> assertEquals(INVALID_TOKEN, cookieValue(exchange, "apimlAuthenticationToken"),
                        "the client token cookie must be forwarded unchanged, no token may be minted"))
                    .assertion(exchange -> assertEquals("myvalue", exchange.getRequestHeaders().getFirst("myheader"),
                        "non-credential headers must be forwarded"))
                    .assertion(exchange -> assertEquals("mycookievalue", cookieValue(exchange, "mycookie"),
                        "non-credential cookies must be forwarded"))
                    .assertion(TokenSchemePropagationTest::assertNoTransformedCredential)
                .and()
                .start());
        }
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"zoweJwt", "safIdt", "httpBasicPassTicket"})
    void givenNoCredentials_whenCallingServiceWithScheme_thenNoCredentialIsPropagated(String scheme) {
        String serviceId = serviceId(scheme);

        given()
        .when()
            .get(basePath + "/" + serviceId + "/api/v1/nocreds")
        .then()
            .statusCode(SC_OK);

        assertEquals(1, services.get(serviceId).getCounter());
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"zoweJwt", "safIdt", "httpBasicPassTicket"})
    void givenInvalidCredentials_whenCallingServiceWithScheme_thenNoCredentialIsPropagated(String scheme) {
        String serviceId = serviceId(scheme);

        given()
            .header(HttpHeaders.AUTHORIZATION, INVALID_BEARER)
            .header("myheader", "myvalue")
            .cookie("apimlAuthenticationToken", INVALID_TOKEN)
            .cookie("mycookie", "mycookievalue")
        .when()
            .get(basePath + "/" + serviceId + "/api/v1/invalid-creds")
        .then()
            .statusCode(SC_OK);

        assertEquals(1, services.get(serviceId).getCounter());
    }

}
