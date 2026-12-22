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

import io.restassured.config.HttpClientConfig;
import io.restassured.config.RestAssuredConfig;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.zowe.apiml.util.SecurityUtils;
import org.zowe.apiml.util.categories.RateLimitTest;
import org.zowe.apiml.util.config.ConfigReader;
import org.zowe.apiml.util.config.ItSslConfigFactory;
import org.zowe.apiml.util.config.SslContext;
import org.zowe.apiml.util.http.HttpRequestUtils;

import java.net.URI;
import java.time.Duration;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.zowe.apiml.util.SecurityUtils.COOKIE_NAME;

/**
 * End-to-end check of the unauthenticated rate-limit policy against a running deployment.
 * <p>
 * This test sends cookie values that are not valid credentials, so no deployment mode can
 * validate them. The request has no resolved identity: it is counted in the per-client-IP bucket
 * and in the aggregate unauthenticated bucket, and neither the cookie it carries nor a forged
 * {@code X-Forwarded-For} header (the test runner is not a trusted proxy) selects a bucket of its
 * own. A request with valid credentials is not counted in these buckets: once the allowance of the
 * client IP is exhausted, it is still admitted.
 * <p>
 * The accounting of requests with valid credentials (cookie, Bearer token, personal access token,
 * client certificate) to the user ID is covered against a running modulith by
 * {@link ValidatedIdentityRateLimiterIntegrationTest}. The acceptance matrix of the rate limiter
 * with the validated authentication placed on the reactive security context, which the standalone
 * Gateway relies on, runs in {@code RateLimiterCallerIdentityAcceptanceTest} of the gateway-service
 * module. Basic authentication on a routed service is counted as unauthenticated in every
 * deployment mode.
 */
@RateLimitTest
public class InMemoryRateLimiterFilterFactoryIntegrationTest {

    private static final URI ENDPOINT = HttpRequestUtils.getUriFromGateway("/discoverableclient/api/v1/greeting");
    private static final int CAPACITY = ConfigReader.environmentConfiguration().getGatewayServiceConfiguration().getBucketCapacity();
    private static RestAssuredConfig clientConfig;

    @BeforeAll
    static void setUpTester() throws Exception {
        SslContext.prepareSslAuthentication(ItSslConfigFactory.integrationTests());
        Duration timeout = Duration.ofSeconds(30);
        clientConfig = SslContext.tlsWithoutCert.httpClient(HttpClientConfig.httpClientConfig()
            .connectTimeout(timeout)
            .readTimeout(timeout));
    }

    private static RequestSpecification withCookie(String value) {
        return given().config(clientConfig).cookie(COOKIE_NAME, value);
    }

    @Test
    void testRateLimitingByClientIpWithoutValidatedIdentity() {
        for (int request = 1; request <= CAPACITY; request++) {
            Response response = withCookie("cookie-" + request).get(ENDPOINT);
            assertEquals(HttpStatus.OK.value(), response.statusCode(), "Anonymous request " + request + " of " + CAPACITY);
        }

        Response rejected = withCookie("validTokenValue").get(ENDPOINT);
        assertEquals(HttpStatus.TOO_MANY_REQUESTS.value(), rejected.statusCode());
        var message = rejected.jsonPath();
        assertEquals("ZWESG429I", message.getString("messages[0].messageNumber"));
        assertEquals("INFO", message.getString("messages[0].messageType"));
        assertEquals("The caller reached the number of requests the service allows within the refill interval.",
            message.getString("messages[0].messageReason"));
        assertRejectionIdentifiesCaller(message.getString("messages[0].messageContent"), "validTokenValue");

        // Changing the cookie does not give the same unauthenticated client a fresh allowance.
        Response changedCookie = withCookie("theSecondUser").get(ENDPOINT);
        assertEquals(HttpStatus.TOO_MANY_REQUESTS.value(), changedCookie.statusCode());
        assertEquals("ZWESG429I", changedCookie.jsonPath().getString("messages[0].messageNumber"));

        // An untrusted peer cannot select a fresh per-IP allowance with X-Forwarded-For.
        Response forged = withCookie("cookie-forged").header("X-Forwarded-For", "203.0.113.77").get(ENDPOINT);
        assertEquals(HttpStatus.TOO_MANY_REQUESTS.value(), forged.statusCode());

        // Valid credentials remain independent of the exhausted per-IP bucket.
        Response authenticated = withCookie(SecurityUtils.gatewayToken("USER2", SecurityUtils.PASSWORD)).get(ENDPOINT);
        assertEquals(HttpStatus.OK.value(), authenticated.statusCode());
    }

    @Test
    void testRateLimitingWithEmptyKey() {
        given().config(clientConfig)
            .get(HttpRequestUtils.getUriFromGateway("/apicatalog/api/v1/containers"))
            .then().statusCode(HttpStatus.UNAUTHORIZED.value());
    }

    private static void assertRejectionIdentifiesCaller(String messageContent, String caller) {
        assertNotNull(messageContent);
        assertTrue(messageContent.startsWith("Request rate limit exceeded for service '"), messageContent);
        assertTrue(messageContent.matches("(?s).*caller '[0-9a-f]{8}'.*"), messageContent);
        assertTrue(messageContent.contains("request(s)"), messageContent);
        assertFalse(messageContent.contains(caller), messageContent);
    }
}
