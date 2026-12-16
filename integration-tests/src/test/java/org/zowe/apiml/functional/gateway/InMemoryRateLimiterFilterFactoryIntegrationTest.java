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
 * and in the aggregate unauthenticated bucket, and the cookie it carries does not select a bucket
 * of its own. With valid credentials, the modulith deployment validates the request in-process
 * through the ZAAS authentication sources and accounts it to the user ID; that behaviour is
 * covered by {@code CallerIdentityResolverApiTest} and exercised against a running modulith. The
 * authenticated acceptance matrix of the rate limiter itself (cookie, Basic, PAT, client
 * certificate, shared allowance across methods, token renewal, service isolation) runs in
 * {@code RateLimiterCallerIdentityAcceptanceTest} of the gateway-service module, where the
 * validated authentication can be placed on the reactive security context the way the Spring
 * Security filters of the Gateway do.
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
        HttpClient httpClient = HttpClient.create().secure(t -> t.sslContext(finalSslContext));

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
