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
import org.zowe.apiml.util.categories.RateLimitTest;
import org.zowe.apiml.util.config.ConfigReader;
import org.zowe.apiml.util.config.ItSslConfigFactory;
import org.zowe.apiml.util.config.SslContext;
import org.zowe.apiml.util.http.HttpRequestUtils;

import java.net.URI;
import java.time.Duration;
import java.util.UUID;
import java.util.stream.IntStream;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.zowe.apiml.util.SecurityUtils.COOKIE_NAME;

/**
 * Black-box contract for forwarding the rate limiter's remaining allowance to clients.
 * <p>
 * {@code InMemoryRateLimiter} already returns {@code X-RateLimit-Remaining} in the headers of its
 * {@code Response}, but the gateway filter never copies those headers to the HTTP response: an
 * admitted request and a 429 rejection look exactly like a request that the limiter did not
 * evaluate. These tests pin the expected behaviour on a running gateway:
 * <ul>
 *     <li>an admitted request carries the remaining allowance of the bucket that evaluated it,</li>
 *     <li>consecutive admitted requests of one caller report the snapshot after each consumption,</li>
 *     <li>a rejected request keeps the 429 status and the {@code ZWESG429I} body and carries 0,</li>
 *     <li>a request that bypasses the limiter carries no limiter-generated header,</li>
 *     <li>the header is added without dropping a response header set by the downstream service.</li>
 * </ul>
 * The positive assertions are expected to fail until the filter forwards the limiter headers; the
 * bypass assertions are the negative controls proving the header is not added blindly.
 */
@RateLimitTest
public class RateLimitRemainingHeaderIntegrationTest {

    private static final String REMAINING_HEADER = "X-RateLimit-Remaining";
    private static final String CONTENT_DISPOSITION_HEADER = "Content-Disposition";
    private static final int MAX_SEQUENTIAL_SAMPLES = 5;
    private static final String REJECTION_REASON = "The caller reached the number of requests the service allows within the refill interval.";

    private static final URI LIMITED_ENDPOINT = HttpRequestUtils.getUriFromGateway("/discoverableclient/api/v1/greeting");
    private static final URI DOWNLOAD_ENDPOINT = HttpRequestUtils.getUriFromGateway("/discoverableclient/api/v1/get-file");
    private static final URI UNLIMITED_SERVICE_ENDPOINT = HttpRequestUtils.getUriFromGateway("/apicatalog/api/v1/containers");

    private static RestAssuredConfig clientConfig;
    private static int capacity;

    @BeforeAll
    static void setUpTester() throws Exception {
        SslContext.prepareSslAuthentication(ItSslConfigFactory.integrationTests());
        Duration timeout = Duration.ofSeconds(30);
        clientConfig = SslContext.tlsWithoutCert.httpClient(HttpClientConfig.httpClientConfig()
            .connectTimeout(timeout)
            .readTimeout(timeout));
        capacity = ConfigReader.environmentConfiguration().getGatewayServiceConfiguration().getBucketCapacity();
    }

    @Test
    void givenFreshCaller_whenRequestsAreAdmitted_thenRemainingHeaderCountsDown() {
        String caller = newCaller();
        int samples = Math.min(capacity, MAX_SEQUENTIAL_SAMPLES);

        for (int request = 0; request < samples; request++) {
            Response response = withCaller(caller).get(LIMITED_ENDPOINT);

            assertEquals(HttpStatus.OK.value(), response.statusCode(), "Request " + (request + 1) + " of " + samples);
            String remaining = response.getHeader(REMAINING_HEADER);
            assertNotNull(remaining, "Admitted request " + (request + 1) + " carries " + REMAINING_HEADER);
            assertEquals(String.valueOf(capacity - 1 - request), remaining,
                REMAINING_HEADER + " on admitted request " + (request + 1) + " of " + samples);
        }
    }

    @Test
    void givenExhaustedCaller_whenRequestIsRejected_thenHeaderIsZeroAndMessageIsUnchanged() {
        String caller = newCaller();
        IntStream.range(0, capacity).parallel().forEach(i -> {
            Response admitted = withCaller(caller).get(LIMITED_ENDPOINT);
            assertEquals(HttpStatus.OK.value(), admitted.statusCode());
        });

        Response rejected = withCaller(caller).get(LIMITED_ENDPOINT);

        assertEquals(HttpStatus.TOO_MANY_REQUESTS.value(), rejected.statusCode());
        assertEquals("0", rejected.getHeader(REMAINING_HEADER));
        assertEquals("ZWESG429I", rejected.jsonPath().getString("messages[0].messageNumber"));
        assertEquals("INFO", rejected.jsonPath().getString("messages[0].messageType"));
        assertEquals(REJECTION_REASON, rejected.jsonPath().getString("messages[0].messageReason"));
    }

    @Test
    void givenNoCallerKey_whenRequestBypassesLimiter_thenNoRemainingHeader() {
        Response response = given().config(clientConfig).get(LIMITED_ENDPOINT);

        assertEquals(HttpStatus.OK.value(), response.statusCode());
        assertNull(response.getHeader(REMAINING_HEADER));
    }

    @Test
    void givenServiceWithoutLimiterFilter_whenRequestIsRouted_thenNoRemainingHeader() {
        Response response = withCaller(newCaller()).get(UNLIMITED_SERVICE_ENDPOINT);

        assertNotEquals(HttpStatus.TOO_MANY_REQUESTS.value(), response.statusCode());
        assertNull(response.getHeader(REMAINING_HEADER));
    }

    @Test
    void givenDownstreamSetsHeader_whenRequestIsAdmitted_thenBothHeadersArePresent() {
        Response response = withCaller(newCaller()).get(DOWNLOAD_ENDPOINT);

        assertEquals(HttpStatus.OK.value(), response.statusCode());
        assertEquals("attachment;filename=api-catalog.png", response.getHeader(CONTENT_DISPOSITION_HEADER));
        assertEquals(String.valueOf(capacity - 1), response.getHeader(REMAINING_HEADER));
    }

    private static RequestSpecification withCaller(String caller) {
        return given().config(clientConfig).cookie(COOKIE_NAME, caller);
    }

    private static String newCaller() {
        return "remaining-header-" + UUID.randomUUID();
    }

}
