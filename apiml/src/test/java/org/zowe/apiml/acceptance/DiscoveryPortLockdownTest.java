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
import io.restassured.RestAssured;
import io.restassured.response.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpCookie;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.WebFilterChainProxy;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.handler.LocalTokenProvider;
import org.zowe.apiml.security.common.token.QueryResponse;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * The internal discovery connector exists for the registry, the HA peers and the health checks. It used
 * to serve the whole Gateway and ZAAS API behind one chain that accepted any authenticated user, so a
 * user token could reach endpoints that on the Gateway connector require a trusted client certificate.
 * <p>
 * The tests come in two layers. {@link AtTheSecurityChainLevel} runs the real chains in their declared
 * order against a mock exchange, which is where the policy lives. {@link OnTheDiscoveryPort} and
 * {@link OnTheGatewayPort} send real requests, so they also cover the pre-filter guard that keeps the
 * policy when a chain is reordered later.
 */
@AcceptanceTest
@TestPropertySource(properties = {
    // The aggregate health component reports the authentication provider; without a provider it answers 503
    "apiml.security.auth.provider=dummy"
})
class DiscoveryPortLockdownTest extends AcceptanceTestWithBasePath {

    private static final String DISCOVERY_BASE_PATH = "https://localhost:" + DISCOVERY_PORT;

    private static final String AUTH_COOKIE = "apimlAuthenticationToken";

    private static final String USER = "USER";

    /**
     * The body Spring Security's CSRF filter produced for a POST on the discovery port before this
     * change. A rejection that carries it would prove only that CSRF is still enabled.
     */
    private static final String CSRF_DENIAL_BODY = "Access Denied";

    @MockitoBean
    private LocalTokenProvider tokenProvider;

    @Autowired
    private List<SecurityWebFilterChain> securityChains;

    private WebFilterChainProxy securityFilterChain;

    private String userToken;

    @BeforeEach
    void setUp() {
        RestAssured.useRelaxedHTTPSValidation();
        when(tokenProvider.validateToken(any())).thenAnswer(invocation -> {
            String jwt = invocation.getArgument(0);
            String userId = JWTParser.parse(jwt).getJWTClaimsSet().getSubject();
            return Mono.just(new QueryResponse(
                null, userId, new Date(), Date.from(Instant.now().plus(Duration.ofHours(1))),
                QueryResponse.Source.ZOWE.value, Collections.emptyList(), QueryResponse.Source.ZOWE
            ));
        });
        securityFilterChain = new WebFilterChainProxy(securityChains);
        userToken = userToken();
    }

    private static String userToken() {
        var now = Instant.now();
        var claims = new JWTClaimsSet.Builder()
            .subject(USER)
            .issuer(QueryResponse.Source.ZOWE.value)
            .issueTime(Date.from(now))
            .expirationTime(Date.from(now.plus(Duration.ofHours(1))))
            .build();
        return new PlainJWT(claims).serialize();
    }

    private static ServerWebExchange exchange(HttpMethod method, String path, int localPort, String token) {
        var request = MockServerHttpRequest.method(method, path)
            .localAddress(new InetSocketAddress("localhost", localPort));
        if (token != null) {
            request = request.cookie(new HttpCookie(AUTH_COOKIE, token));
        }
        return MockServerWebExchange.from(request.build());
    }

    /**
     * A refusal of the discovery port guard carries the ZWEAT403E message naming the path the connector
     * does not serve. Spring Security writes only "Access Denied" for a 403 of a chain, so a body without
     * the message means the guard did not answer the request.
     */
    private static void assertDeniedByTheDiscoveryPortGuard(String responseBody) {
        assertTrue(responseBody.contains("ZWEAT403E"),
            "The discovery port guard did not answer the request with ZWEAT403E: " + responseBody);
        assertFalse(responseBody.contains(CSRF_DENIAL_BODY),
            "The request was rejected by the CSRF filter, not by the discovery port guard: " + responseBody);
    }

    @Nested
    class AtTheSecurityChainLevel {

        @ParameterizedTest(name = "{0} {1} is denied on the discovery port")
        @CsvSource(delimiter = '|', value = {
            "GET|/gateway/api/v1/auth/distribute/x",
            "DELETE|/gateway/api/v1/auth/invalidate",
            "GET|/gateway/api/v1/auth/ticket",
            "POST|/gateway/api/v1/auth/ticket",
            "POST|/gateway/api/v1/auth/login",
            "GET|/gateway/api/v1/registry",
            "GET|/gateway/services",
            "GET|/apicatalog/api/v1/containers",
            "GET|/application/loggers",
            "GET|/zaas/api/v1/auth/keys/public/all"
        })
        void thePolicyDeniesPathsTheDiscoveryConnectorDoesNotServe(HttpMethod method, String path) {
            var exchange = exchange(method, path, DISCOVERY_PORT, userToken);
            var reachedTheHandler = new AtomicBoolean(false);

            securityFilterChain.filter(exchange, ignored -> {
                reachedTheHandler.set(true);
                return Mono.empty();
            }).block();

            // Every 403 from a chain carries Spring's "Access Denied" body, whether the CSRF filter or the
            // authorization policy produced it. These requests are denied for the reason the control below
            // proves: the policy chain has no CSRF filter in the path.
            assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode(),
                path + " on the discovery port must be denied");
            assertFalse(reachedTheHandler.get(), path + " on the discovery port reached the handler");
        }

        /**
         * The policy chain has CSRF disabled: a POST to an allow-listed path with credentials reaches the
         * handler instead of being refused for a missing CSRF token. The POST and DELETE denials above are
         * therefore the allow-list of the connector, not a filter in front of it.
         */
        @Test
        void thePolicyChainDeniesWithoutRelyingOnCsrf() {
            var exchange = exchange(HttpMethod.POST, "/application/health", DISCOVERY_PORT, userToken);
            var reachedTheHandler = new AtomicBoolean(false);

            securityFilterChain.filter(exchange, ignored -> {
                reachedTheHandler.set(true);
                return Mono.empty();
            }).block();

            assertTrue(reachedTheHandler.get(),
                "A POST to an allow-listed discovery path must not be refused by a CSRF filter");
        }

        @ParameterizedTest(name = "{0} still reaches the handler on the discovery port")
        @ValueSource(strings = {
            "/discovery/api/v1/staticApi",
            "/application/health",
            "/application/info",
            "/application/version",
            "/application/eurekaversion",
            "/eureka/css/dashboard.css"
        })
        void theAllowListedDiscoveryPathsReachTheHandler(String path) {
            var exchange = exchange(HttpMethod.GET, path, DISCOVERY_PORT, userToken);
            var reachedTheHandler = new AtomicBoolean(false);

            securityFilterChain.filter(exchange, ignored -> {
                reachedTheHandler.set(true);
                return Mono.empty();
            }).block();

            assertTrue(reachedTheHandler.get(), path + " must still reach the handler on the discovery port");
        }

        /**
         * The integration startup check reads {@code /application/eurekaversion} on every discovery instance,
         * so the connector serves that endpoint to an authenticated reader. Actuator read operations are GET,
         * and HEAD of one is a read as well; anything else is not admitted.
         */
        @Test
        void theEurekaVersionIsReadableWithAHeadOnTheDiscoveryPort() {
            var exchange = exchange(HttpMethod.HEAD, "/application/eurekaversion", DISCOVERY_PORT, userToken);
            var reachedTheHandler = new AtomicBoolean(false);

            securityFilterChain.filter(exchange, ignored -> {
                reachedTheHandler.set(true);
                return Mono.empty();
            }).block();

            assertTrue(reachedTheHandler.get(),
                "HEAD /application/eurekaversion must reach the handler on the discovery port");
        }

        @Test
        void aWriteToTheEurekaVersionIsDeniedByThePolicyOnTheDiscoveryPort() {
            var exchange = exchange(HttpMethod.POST, "/application/eurekaversion", DISCOVERY_PORT, userToken);
            var reachedTheHandler = new AtomicBoolean(false);

            securityFilterChain.filter(exchange, ignored -> {
                reachedTheHandler.set(true);
                return Mono.empty();
            }).block();

            assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode(),
                "A write to /application/eurekaversion on the discovery port must be denied");
            assertFalse(reachedTheHandler.get(), "POST /application/eurekaversion reached the handler");
        }

        @Test
        void theInternalConnectorDoesNotServeTheHealthChainOfTheGatewayConnector() {
            var exchange = exchange(HttpMethod.GET, "/gateway/version", DISCOVERY_PORT, userToken);
            var reachedTheHandler = new AtomicBoolean(false);

            securityFilterChain.filter(exchange, ignored -> {
                reachedTheHandler.set(true);
                return Mono.empty();
            }).block();

            assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
            assertFalse(reachedTheHandler.get());
        }

        @Test
        void theGatewayConnectorIsNotAffectedByTheDiscoveryPortPolicy() {
            var exchange = exchange(HttpMethod.GET, "/gateway/api/v1/auth/distribute/x", port, userToken);
            var reachedTheHandler = new AtomicBoolean(false);

            securityFilterChain.filter(exchange, ignored -> {
                reachedTheHandler.set(true);
                return Mono.empty();
            }).block();

            assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode(),
                "distribution of a token invalidation requires a trusted client certificate on the gateway port too");
            assertFalse(reachedTheHandler.get());
        }

    }

    @Nested
    class OnTheDiscoveryPort {

        @Test
        void aUserTokenCannotTriggerInvalidationDistribution() {
            Response response = given()
                .redirects().follow(false)
                .cookie(AUTH_COOKIE, userToken)
            .when()
                .get(DISCOVERY_BASE_PATH + "/gateway/api/v1/auth/distribute/x");

            assertEquals(403, response.statusCode());
            assertDeniedByTheDiscoveryPortGuard(response.asString());
        }

        @Test
        void aUserTokenCannotReadTheTicketEndpoint() {
            Response response = given()
                .redirects().follow(false)
                .cookie(AUTH_COOKIE, userToken)
            .when()
                .get(DISCOVERY_BASE_PATH + "/gateway/api/v1/auth/ticket");

            assertEquals(403, response.statusCode());
            assertDeniedByTheDiscoveryPortGuard(response.asString());
        }

        @Test
        void aPostToAGatewayAuthPathIsDeniedByThePolicyAndNotByCsrf() {
            Response response = given()
                .redirects().follow(false)
                .cookie(AUTH_COOKIE, userToken)
            .when()
                .post(DISCOVERY_BASE_PATH + "/gateway/api/v1/auth/ticket");

            assertEquals(403, response.statusCode());
            assertDeniedByTheDiscoveryPortGuard(response.asString());
        }

        @ParameterizedTest
        @ValueSource(strings = {"/application/health", "/application/info", "/application/version"})
        void allowListedEndpointsStillAnswerWithAUserToken(String path) {
            given()
                .cookie(AUTH_COOKIE, userToken)
            .when()
                .get(DISCOVERY_BASE_PATH + path)
            .then()
                .statusCode(200);
        }

        @ParameterizedTest
        @ValueSource(strings = {"/application/health", "/application/info", "/application/version"})
        void allowListedEndpointsRejectAnonymousCallers(String path) {
            given()
            .when()
                .get(DISCOVERY_BASE_PATH + path)
            .then()
                .statusCode(401);
        }

    }

    @Nested
    class OnTheGatewayPort {

        @Test
        void distributingInvalidationStillRequiresATrustedCertificate() {
            given()
                .cookie(AUTH_COOKIE, userToken)
            .when()
                .get(basePath + "/gateway/api/v1/auth/distribute/x")
            .then()
                .statusCode(403);
        }

        @Test
        void theTicketEndpointStillRequiresATrustedCertificate() {
            given()
                .cookie(AUTH_COOKIE, userToken)
            .when()
                .post(basePath + "/gateway/api/v1/auth/ticket")
            .then()
                .statusCode(403);
        }

        @ParameterizedTest
        @ValueSource(strings = {"/application/health", "/application/info", "/application/version"})
        void theHealthEndpointsAreUnchanged(String path) {
            given()
                .cookie(AUTH_COOKIE, userToken)
            .when()
                .get(basePath + path)
            .then()
                .statusCode(200);
        }

    }

}
