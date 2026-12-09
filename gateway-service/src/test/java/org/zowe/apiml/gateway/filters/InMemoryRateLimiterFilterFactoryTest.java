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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.ratelimit.RateLimiter;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.message.api.ApiMessageView;
import org.zowe.apiml.message.core.Message;
import org.zowe.apiml.message.core.MessageService;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class InMemoryRateLimiterFilterFactoryTest {

    private static final String SERVICE_ID = "serviceA";
    private static final String CALLER = "callerCookieValue";

    private InMemoryRateLimiter rateLimiter;
    private KeyResolver keyResolver;
    private MessageService messageService;
    private Message message;
    private ObjectMapper objectMapper;
    private InMemoryRateLimiterFilterFactory filterFactory;
    private GatewayFilterChain chain;

    @BeforeEach
    void setUp() {
        rateLimiter = mock(InMemoryRateLimiter.class);
        keyResolver = mock(KeyResolver.class);
        messageService = mock(MessageService.class);
        message = mock(Message.class);
        objectMapper = mock(ObjectMapper.class);
        filterFactory = new InMemoryRateLimiterFilterFactory(rateLimiter, keyResolver, objectMapper, messageService);
        chain = mock(GatewayFilterChain.class);
        when(chain.filter(any(ServerWebExchange.class))).thenReturn(Mono.empty());
        when(rateLimiter.serviceConfiguration(anyString())).thenReturn(new RateLimitConfiguration(10, 5, 2));
    }

    private InMemoryRateLimiterFilterFactory.Config config(String serviceId, int capacity, int tokens, int refillDuration) {
        InMemoryRateLimiterFilterFactory.Config config = new InMemoryRateLimiterFilterFactory.Config();
        config.setServiceId(serviceId);
        config.setCapacity(capacity);
        config.setTokens(tokens);
        config.setRefillDuration(refillDuration);
        return config;
    }

    private ServerWebExchange exchange(String path) {
        return MockServerWebExchange.from(MockServerHttpRequest.get(path).build());
    }

    @Nested
    class Construction {

        @Test
        void givenServiceConfiguration_whenFilterIsApplied_thenServiceIsConfiguredWithItsOwnSettings() {
            filterFactory.apply(config(SERVICE_ID, 10, 5, 2));

            verify(rateLimiter, times(1)).configure(SERVICE_ID, 10, 5, 2);
        }

        @Test
        void givenServiceConfiguration_whenSeveralRequestsArrive_thenServiceIsConfiguredOnce() {
            var exchange = exchange("/serviceA/api");
            when(keyResolver.resolve(any())).thenReturn(Mono.just(CALLER));
            when(rateLimiter.isAllowed(anyString(), anyString())).thenReturn(Mono.just(new RateLimiter.Response(true, Map.of())));
            var filter = filterFactory.apply(config(SERVICE_ID, 10, 5, 2));

            for (int request = 0; request < 3; request++) {
                filter.filter(exchange, chain).block();
            }

            verify(rateLimiter, times(1)).configure(SERVICE_ID, 10, 5, 2);
        }

        @Test
        void givenRouteWithoutServiceId_whenFilterIsApplied_thenNothingIsConfiguredUpFront() {
            filterFactory.apply(config(null, 0, 0, 0));

            verify(rateLimiter, never()).configure(anyString(), any(), any(), any());
        }

    }

    @Nested
    class AllowedRequest {

        @Test
        void givenAvailableTokens_whenRequestArrives_thenRequestIsForwarded() {
            var exchange = exchange("/serviceA/api");
            when(keyResolver.resolve(exchange)).thenReturn(Mono.just(CALLER));
            when(rateLimiter.isAllowed(anyString(), anyString())).thenReturn(Mono.just(new RateLimiter.Response(true, Map.of())));

            StepVerifier.create(filterFactory.apply(config(SERVICE_ID, 10, 5, 2)).filter(exchange, chain))
                .expectComplete()
                .verify();

            verify(chain, times(1)).filter(exchange);
            verify(rateLimiter, times(1)).isAllowed(SERVICE_ID, CALLER);
        }

        @Test
        void givenRouteWithoutServiceId_whenRequestArrives_thenGatewayUrlIdentifiesTheService() {
            var exchange = exchange("/discoverableclient/api");
            when(keyResolver.resolve(exchange)).thenReturn(Mono.just(CALLER));
            when(rateLimiter.isAllowed(anyString(), anyString())).thenReturn(Mono.just(new RateLimiter.Response(true, Map.of())));

            StepVerifier.create(filterFactory.apply(config(null, 0, 0, 0)).filter(exchange, chain))
                .expectComplete()
                .verify();

            verify(rateLimiter, times(1)).configure("discoverableclient", 0, 0, 0);
            verify(rateLimiter, times(1)).isAllowed("discoverableclient", CALLER);
        }

        @Test
        void givenRequestWithoutCallerKey_whenRequestArrives_thenRequestIsForwardedWithoutLimiting() {
            var exchange = exchange("/serviceA/api");
            when(keyResolver.resolve(exchange)).thenReturn(Mono.just(""));

            StepVerifier.create(filterFactory.apply(config(SERVICE_ID, 10, 5, 2)).filter(exchange, chain))
                .expectComplete()
                .verify();

            verify(chain, times(1)).filter(exchange);
            verify(rateLimiter, never()).isAllowed(anyString(), anyString());
        }

        @Test
        void givenRequestWithoutServiceInPath_whenRequestArrives_thenRequestIsForwarded() {
            var exchange = exchange("/");
            when(keyResolver.resolve(exchange)).thenReturn(Mono.just(CALLER));

            StepVerifier.create(filterFactory.apply(config(SERVICE_ID, 10, 5, 2)).filter(exchange, chain))
                .expectComplete()
                .verify();

            verify(chain, times(1)).filter(exchange);
            verify(rateLimiter, never()).isAllowed(anyString(), anyString());
        }

    }

    @Nested
    class RejectedRequest {

        @Test
        void givenExhaustedAllowance_whenRequestArrives_thenRequestIsRejectedWithMessageIdentifyingServiceAndCaller() throws JsonProcessingException {
            var exchange = exchange("/serviceA/api");
            when(messageService.createMessage(anyString(), any(), any(), any(), any())).thenReturn(message);
            when(message.mapToView()).thenReturn(new ApiMessageView());
            when(objectMapper.writeValueAsBytes(any())).thenReturn("Serialized Message".getBytes());
            when(keyResolver.resolve(exchange)).thenReturn(Mono.just(CALLER));
            when(rateLimiter.isAllowed(anyString(), anyString())).thenReturn(Mono.just(new RateLimiter.Response(false, Map.of())));

            StepVerifier.create(filterFactory.apply(config(SERVICE_ID, 10, 5, 2)).filter(exchange, chain))
                .expectComplete()
                .verify();

            ServerHttpResponse response = exchange.getResponse();
            assertEquals(HttpStatus.TOO_MANY_REQUESTS, response.getStatusCode());

            verify(messageService).createMessage(
                eq("org.zowe.apiml.gateway.connectionsLimitApproached"),
                eq(SERVICE_ID),
                eq(InMemoryRateLimiter.callerFingerprint(CALLER)),
                eq("10"),
                eq("2")
            );
        }

        @Test
        void givenUnserializableMessage_whenRequestIsRejected_thenErrorIsPropagated() throws JsonProcessingException {
            var exchange = exchange("/serviceA/api");
            when(messageService.createMessage(anyString(), any(), any(), any(), any())).thenReturn(message);
            when(message.mapToView()).thenReturn(new ApiMessageView());
            when(objectMapper.writeValueAsBytes(any())).thenThrow(new JsonProcessingException("Mocked exception") {});
            when(keyResolver.resolve(exchange)).thenReturn(Mono.just(CALLER));
            when(rateLimiter.isAllowed(anyString(), anyString())).thenReturn(Mono.just(new RateLimiter.Response(false, Map.of())));

            StepVerifier.create(filterFactory.apply(config(SERVICE_ID, 10, 5, 2)).filter(exchange, chain))
                .expectError(JsonProcessingException.class)
                .verify();
        }

    }

}
