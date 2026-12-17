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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslContextBuilder;
import io.netty.handler.ssl.util.InsecureTrustManagerFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.zowe.apiml.util.SecurityUtils;
import org.zowe.apiml.util.categories.RateLimitTest;
import org.zowe.apiml.util.config.ConfigReader;
import org.zowe.apiml.util.http.HttpRequestUtils;
import reactor.netty.http.client.HttpClient;

import javax.net.ssl.SSLException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    private static WebTestClient client;

    final int bucketCapacity = ConfigReader.environmentConfiguration().getGatewayServiceConfiguration().getBucketCapacity();

    @BeforeAll
    static void setUpTester() {
        String baseUrl = HttpRequestUtils.getUriFromGateway("/discoverableclient/api/v1/greeting").toString();
        SslContext sslContext;
        try {
            sslContext = SslContextBuilder
                .forClient()
                .trustManager(InsecureTrustManagerFactory.INSTANCE)
                .build();
        } catch (SSLException e) {
            throw new RuntimeException(e);
        }
        SslContext finalSslContext = sslContext;
        // A new connection for every request, so a dropped pooled connection cannot fail the next
        // request with "Connection prematurely closed BEFORE response" (seen in CI). The test cannot
        // be retried because a retry runs against the already consumed buckets.
        HttpClient httpClient = HttpClient.newConnection().secure(t -> t.sslContext(finalSslContext));

        client =
            WebTestClient.bindToServer().clientConnector(new ReactorClientHttpConnector(httpClient))
                .responseTimeout(Duration.ofSeconds(30L))
                .baseUrl(baseUrl)
                .build();
    }

    @Test
    void testRateLimitingByClientIpWithoutValidatedIdentity() {
        for (int request = 0; request < bucketCapacity; request++) {
            client.get()
                .cookie("apimlAuthenticationToken", "cookie-" + request)
                .exchange()
                .expectStatus().isOk();
        }

        client.get()
            .cookie("apimlAuthenticationToken", "validTokenValue")
            .exchange()
            .expectStatus().isEqualTo(HttpStatus.TOO_MANY_REQUESTS)
            .expectBody()
            .jsonPath("$.messages[0].messageNumber").isEqualTo("ZWESG429I")
            .jsonPath("$.messages[0].messageType").isEqualTo("INFO")
            .jsonPath("$.messages[0].messageReason").isEqualTo("The caller reached the number of requests the service allows within the refill interval.")
            .consumeWith(response -> assertRejectionIdentifiesCaller(response.getResponseBody(), "validTokenValue"));

        // changing the cookie does not give the same unauthenticated client a fresh allowance
        client.get()
            .cookie("apimlAuthenticationToken", "theSecondUser")
            .exchange()
            .expectStatus().isEqualTo(HttpStatus.TOO_MANY_REQUESTS)
            .expectBody()
            .jsonPath("$.messages[0].messageNumber").isEqualTo("ZWESG429I");

        // a forged X-Forwarded-For of an untrusted peer does not give a fresh per-IP allowance either
        client.get()
            .cookie("apimlAuthenticationToken", "cookie-forged")
            .header("X-Forwarded-For", "203.0.113.77")
            .exchange()
            .expectStatus().isEqualTo(HttpStatus.TOO_MANY_REQUESTS);

        // a request with valid credentials is not counted in the exhausted per-IP bucket
        client.get()
            .cookie("apimlAuthenticationToken", SecurityUtils.gatewayToken("USER2", SecurityUtils.PASSWORD))
            .exchange()
            .expectStatus().isOk();
    }

    @Test
    void testRateLimitingWithEmptyKey() {
        WebTestClient customClient = client.mutate()
            .baseUrl(HttpRequestUtils.getUriFromGateway("/apicatalog/api/v1/containers").toString())
            .build();

        customClient.get()
            .exchange()
            .expectStatus().isUnauthorized();
    }

    /**
     * The rejection states the service, a fingerprint of the caller instead of the caller key and
     * both the burst and the refill of the effective limit.
     */
    private static void assertRejectionIdentifiesCaller(byte[] responseBody, String caller) {
        assertNotNull(responseBody);
        JsonNode message = messageOf(responseBody);
        String messageContent = message.path("messageContent").asText();

        assertEquals("ZWESG429I", message.path("messageNumber").asText(), messageContent);
        assertEquals("INFO", message.path("messageType").asText(), messageContent);
        assertTrue(messageContent.startsWith("Request rate limit exceeded for service '"), messageContent);
        assertTrue(messageContent.matches("(?s).*caller '[0-9a-f]{8}'.*"), messageContent);
        assertTrue(messageContent.contains("request(s)"), messageContent);
        assertFalse(messageContent.contains(caller), messageContent);
    }

    private static JsonNode messageOf(byte[] responseBody) {
        try {
            return new ObjectMapper().readTree(responseBody).path("messages").path(0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

}
