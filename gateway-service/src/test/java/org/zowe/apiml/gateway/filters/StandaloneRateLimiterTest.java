/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.filters;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.zowe.apiml.gateway.filters.proxyheaders.AdditionalRegistrationGatewayRegistry;
import org.zowe.apiml.message.yaml.YamlMessageService;

import java.net.InetSocketAddress;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StandaloneRateLimiterTest {

    @Test
    void trustedProxyClientsHaveIndependentIpLimitsAndShareOneAnonymousLimit() {
        new ApplicationContextRunner()
            .withInitializer(context -> context.getBeanFactory().registerSingleton(
                "additionalGateways", new AdditionalRegistrationGatewayRegistry()))
            .withUserConfiguration(NoopCallerIdentityResolver.class, KeyResolver.class, InMemoryRateLimiter.class)
            .withPropertyValues(
                "apiml.security.forwardHeader.trustedProxies=192[.]0[.]2[.](1|2)",
                "apiml.gateway.rateLimiterAnonymousCapacity=2",
                "apiml.gateway.rateLimiterAnonymousTokens=1",
                "apiml.gateway.rateLimiterAnonymousRefillDuration=7")
            .run(context -> {
                var limiter = context.getBean(InMemoryRateLimiter.class);
                assertEquals(new RateLimitConfiguration(2, 1, 7), limiter.anonymousConfiguration());
                var config = new InMemoryRateLimiterFilterFactory.Config();
                config.setServiceId("service");
                config.setCapacity(1);
                config.setTokens(1);
                config.setRefillDuration(1);
                var filter = new InMemoryRateLimiterFilterFactory(limiter, context.getBean(KeyResolver.class),
                    new ObjectMapper(), new YamlMessageService("/gateway-log-messages.yml")).apply(config);

                assertStatus(filter, "198.51.100.1, 192.0.2.2", "first", HttpStatus.OK);
                // Neither a changed cookie nor an injected leftmost hop resets this client's allowance.
                assertStatus(filter, "203.0.113.1, 198.51.100.1, 192.0.2.2", "second", HttpStatus.TOO_MANY_REQUESTS);
                assertStatus(filter, "198.51.100.2, 192.0.2.2", "first", HttpStatus.OK);
                assertStatus(filter, "198.51.100.3, 192.0.2.2", "third", HttpStatus.TOO_MANY_REQUESTS);
            });
    }

    private void assertStatus(GatewayFilter filter, String forwardedFor, String cookie, HttpStatus expected) {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/service/api")
            .remoteAddress(new InetSocketAddress("192.0.2.1", 443))
            .header("X-Forwarded-For", forwardedFor)
            .header("Cookie", "apimlAuthenticationToken=" + cookie));
        filter.filter(exchange, admitted -> {
            admitted.getResponse().setStatusCode(HttpStatus.OK);
            return admitted.getResponse().setComplete();
        }).block(Duration.ofSeconds(5));
        assertEquals(expected, exchange.getResponse().getStatusCode(), forwardedFor);
    }
}
