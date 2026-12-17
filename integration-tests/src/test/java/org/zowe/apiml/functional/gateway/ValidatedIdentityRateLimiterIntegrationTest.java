/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.functional.gateway;

import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.util.SecurityUtils;
import org.zowe.apiml.util.categories.RateLimitTest;
import org.zowe.apiml.util.config.ConfigReader;
import org.zowe.apiml.util.config.ItSslConfigFactory;
import org.zowe.apiml.util.config.SslContext;
import org.zowe.apiml.util.http.HttpRequestUtils;

import java.net.URI;
import java.time.Duration;
import java.util.Set;
import java.util.function.Function;

import static io.restassured.RestAssured.given;
import static org.awaitility.Awaitility.await;
import static org.apache.http.HttpStatus.SC_NO_CONTENT;
import static org.apache.http.HttpStatus.SC_OK;
import static org.apache.http.HttpStatus.SC_TOO_MANY_REQUESTS;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.emptyString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.zowe.apiml.util.SecurityUtils.COOKIE_NAME;
import static org.zowe.apiml.util.SecurityUtils.gatewayToken;
import static org.zowe.apiml.util.SecurityUtils.personalAccessToken;
import static org.zowe.apiml.util.requests.Endpoints.ROUTED_LOGIN;

/**
 * Rate limiting of requests with valid credentials against a running modulith deployment: the
 * requests are accounted to the user ID the credentials validate to, whichever credential carries
 * it. The deployment limits the service {@code discoverableclient} with the default allowance
 * ({@code gateway.bucketCapacity} requests per refill interval), see the {@code CITestsRateLimit}
 * job.
 * <p>
 * Covered with real credentials of the mock z/OSMF users:
 * <ul>
 *   <li>a valid JWT cookie admits the capacity and the next request is rejected with
 *       {@code ZWESG429I}; a renewed token (a second login) of the same user does not reset the
 *       allowance,</li>
 *   <li>the JWT cookie, the JWT as a Bearer header, a personal access token (header and cookie)
 *       share one allowance,</li>
 *   <li>a client certificate shares the allowance with the JWT of the user it maps to,</li>
 *   <li>another user has an allowance of its own.</li>
 * </ul>
 * The limiter state lives as long as the Gateway, so every test that counts requests exactly uses
 * a user no other test uses ({@code USER}, {@code USER1}, the certificate user); {@code USER2}
 * only sends a few requests to prove independence and is never exhausted. The unauthenticated
 * per-IP scenario is covered by {@link InMemoryRateLimiterFilterFactoryIntegrationTest}.
 * <p>
 * Not covered here: Basic authentication on a routed service (it is not a credential the rate
 * limiter validates, such a request is counted as unauthenticated), OIDC tokens (they need an
 * external provider) and isolation between services (only one service is limited in this
 * deployment; the isolation of the service allowances is covered by the unit tests of the
 * gateway-service module).
 */
@RateLimitTest
class ValidatedIdentityRateLimiterIntegrationTest {

    private static final String LIMITED_SERVICE = "discoverableclient";
    private static final String LIMITED_ENDPOINT = "/" + LIMITED_SERVICE + "/api/v1/greeting";

    // users of the mock z/OSMF, each one is used by a single test that counts requests exactly
    private static final String COOKIE_USER = "USER1";
    private static final String BYSTANDER_USER = "USER2";

    private static final int CAPACITY = ConfigReader.environmentConfiguration().getGatewayServiceConfiguration().getBucketCapacity();

    private static final URI ENDPOINT = HttpRequestUtils.getUriFromGateway(LIMITED_ENDPOINT);

    @BeforeAll
    static void setUp() throws Exception {
        SslContext.prepareSslAuthentication(ItSslConfigFactory.integrationTests());
    }

    private static Response send(RequestSpecification specification) {
        return specification.when().get(ENDPOINT);
    }

    private static RequestSpecification noCertificate() {
        return given().config(SslContext.tlsWithoutCert);
    }

    private static RequestSpecification cookie(String jwt) {
        return noCertificate().cookie(COOKIE_NAME, jwt);
    }

    private static RequestSpecification bearer(String jwt) {
        return noCertificate().header("Authorization", ApimlConstants.BEARER_AUTHENTICATION_PREFIX + " " + jwt);
    }

    private static RequestSpecification patHeader(String pat) {
        return noCertificate().header(ApimlConstants.PAT_HEADER_NAME, pat);
    }

    private static RequestSpecification patCookie(String pat) {
        return noCertificate().cookie(ApimlConstants.PAT_COOKIE_AUTH_NAME, pat);
    }

    private static void assertAdmitted(RequestSpecification specification, String description) {
        Response response = send(specification);
        assertEquals(SC_OK, response.getStatusCode(), description + ": " + response.asString());
    }

    private static void assertRejected(RequestSpecification specification, String description) {
        Response response = send(specification);
        assertEquals(SC_TOO_MANY_REQUESTS, response.getStatusCode(), description + ": " + response.asString());
        assertEquals("ZWESG429I", response.jsonPath().getString("messages[0].messageNumber"), description);
    }

    /**
     * Sends the capacity of requests, every request is admitted.
     *
     * @param credentials builds the request with the credential to use for the request with the given index
     */
    private static void exhaust(Function<Integer, RequestSpecification> credentials) {
        for (int i = 0; i < CAPACITY; i++) {
            assertAdmitted(credentials.apply(i), "request " + (i + 1) + " of " + CAPACITY);
        }
    }

    @Test
    void givenValidCookie_whenAllowanceIsExhausted_thenRenewedTokenAndOtherCredentialsOfTheUserAreRejectedAndOtherUserIsNot() {
        String token = gatewayToken(COOKIE_USER, SecurityUtils.PASSWORD);

        exhaust(i -> cookie(token));
        assertRejected(cookie(token), "cookie after the allowance is exhausted");

        // a new login of the same user issues a new token (the issue time has a second granularity) but the same identity
        String renewedToken = await("a new token issued by the second login of the same user")
            .pollDelay(Duration.ofMillis(500))
            .pollInterval(Duration.ofMillis(500))
            .atMost(Duration.ofSeconds(10))
            .until(() -> gatewayToken(COOKIE_USER, SecurityUtils.PASSWORD), renewed -> !renewed.equals(token));
        assertNotEquals(token, renewedToken, "The second login has to issue a new token");
        assertRejected(cookie(renewedToken), "renewed token");
        assertRejected(bearer(renewedToken), "renewed token as the Bearer header");

        // another user has an allowance of its own
        String otherUserToken = gatewayToken(BYSTANDER_USER, SecurityUtils.PASSWORD);
        assertAdmitted(cookie(otherUserToken), "another user");
    }

    @Test
    void givenCookieBearerAndPersonalAccessToken_whenSameUser_thenTheyShareOneAllowance() {
        String jwt = gatewayToken();
        String pat = personalAccessToken(Set.of(LIMITED_SERVICE));
        Function<Integer, RequestSpecification> alternating = i -> switch (i % 4) {
            case 0 -> cookie(jwt);
            case 1 -> bearer(jwt);
            case 2 -> patHeader(pat);
            default -> patCookie(pat);
        };

        exhaust(alternating);

        assertRejected(cookie(jwt), "cookie");
        assertRejected(bearer(jwt), "Bearer header");
        assertRejected(patHeader(pat), "personal access token header");
        assertRejected(patCookie(pat), "personal access token cookie");
    }

    @Test
    void givenClientCertificate_whenAllowanceIsExhausted_thenCookieOfTheMappedUserIsRejected() {
        // the same user as the one the trusted client certificate logs in
        String certificateUserToken = given()
            .config(SslContext.clientCertValid)
            .noContentType()
        .when()
            .post(HttpRequestUtils.getUriFromGateway(ROUTED_LOGIN))
        .then()
            .statusCode(SC_NO_CONTENT)
            .cookie(COOKIE_NAME, not(is(emptyString())))
            .extract().cookie(COOKIE_NAME);

        exhaust(i -> given().config(SslContext.clientCertValid));

        assertRejected(given().config(SslContext.clientCertValid), "client certificate");
        assertRejected(cookie(certificateUserToken), "cookie of the user the client certificate maps to");
    }

}
