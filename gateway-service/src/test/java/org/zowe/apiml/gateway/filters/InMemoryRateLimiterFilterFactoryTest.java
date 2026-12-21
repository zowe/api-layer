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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.ratelimit.RateLimiter;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpResponse;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.message.api.ApiMessageView;
import org.zowe.apiml.message.core.Message;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.message.log.ApimlLogger;
import org.zowe.apiml.message.yaml.YamlMessageService;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class InMemoryRateLimiterFilterFactoryTest {

    private static final String SERVICE_ID = "serviceA";
    private static final String CALLER = "callerCookieValue";
    private static final String CALLER_FINGERPRINT = InMemoryRateLimiter.callerFingerprint(CALLER);
    private static final String RATE_LIMIT_MESSAGE_KEY = "org.zowe.apiml.gateway.connectionsLimitApproached";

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

    /**
     * Factory wired the way the gateway wires it - the log and the response body are produced from
     * the real message definitions, so a mismatch between the arguments and the message text fails.
     */
    private InMemoryRateLimiterFilterFactory filterFactoryWithRealMessages(InMemoryRateLimiter limiter) {
        YamlMessageService yamlMessageService = new YamlMessageService("/gateway-log-messages.yml");
        InMemoryRateLimiterFilterFactory factory =
            new InMemoryRateLimiterFilterFactory(limiter, keyResolver, new ObjectMapper(), yamlMessageService);
        ReflectionTestUtils.setField(factory, "apimlLog", ApimlLogger.of(InMemoryRateLimiterFilterFactory.class, yamlMessageService));
        return factory;
    }

    private List<String> logMessagesOfFilterFactory(Runnable action) {
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        ch.qos.logback.classic.Logger logger = context.getLogger(InMemoryRateLimiterFilterFactory.class);
        Level previousLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.setContext(context);
        appender.start();
        logger.setLevel(Level.INFO);
        logger.addAppender(appender);
        try {
            action.run();
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previousLevel);
        }
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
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
            when(keyResolver.resolve(any(), anyString())).thenReturn(Mono.just(CALLER));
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
            when(keyResolver.resolve(exchange, SERVICE_ID)).thenReturn(Mono.just(CALLER));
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
            when(keyResolver.resolve(exchange, "discoverableclient")).thenReturn(Mono.just(CALLER));
            when(rateLimiter.isAllowed(anyString(), anyString())).thenReturn(Mono.just(new RateLimiter.Response(true, Map.of())));

            StepVerifier.create(filterFactory.apply(config(null, 0, 0, 0)).filter(exchange, chain))
                .expectComplete()
                .verify();

            verify(rateLimiter, times(1)).configure("discoverableclient", 0, 0, 0);
            verify(rateLimiter, times(1)).isAllowed("discoverableclient", CALLER);
        }

        @Test
        void givenRequestWithoutCallerKey_whenRequestArrives_thenAnonymousPolicyIsApplied() {
            var exchange = exchange("/serviceA/api");
            when(keyResolver.resolve(exchange, SERVICE_ID)).thenReturn(Mono.just(""));
            when(rateLimiter.isAllowedAnonymous(anyString(), anyString())).thenReturn(Mono.just(new RateLimiter.Response(true, Map.of())));

            StepVerifier.create(filterFactory.apply(config(SERVICE_ID, 10, 5, 2)).filter(exchange, chain))
                .expectComplete()
                .verify();

            verify(chain, times(1)).filter(exchange);
            verify(rateLimiter, times(1)).isAllowedAnonymous(SERVICE_ID, KeyResolver.UNKNOWN_CLIENT_KEY);
            verify(rateLimiter, never()).isAllowed(anyString(), anyString());
        }

        @Test
        void givenRequestWithoutResolvedKeyAtAll_whenRequestArrives_thenAnonymousPolicyIsApplied() {
            var exchange = exchange("/serviceA/api");
            when(keyResolver.resolve(exchange, SERVICE_ID)).thenReturn(Mono.empty());
            when(rateLimiter.isAllowedAnonymous(anyString(), anyString())).thenReturn(Mono.just(new RateLimiter.Response(true, Map.of())));

            StepVerifier.create(filterFactory.apply(config(SERVICE_ID, 10, 5, 2)).filter(exchange, chain))
                .expectComplete()
                .verify();

            verify(chain, times(1)).filter(exchange);
            verify(rateLimiter, times(1)).isAllowedAnonymous(SERVICE_ID, KeyResolver.UNKNOWN_CLIENT_KEY);
        }

        @Test
        void givenUnauthenticatedRequest_whenRequestArrives_thenPerIpAndAggregateBucketsAreConsumed() {
            var exchange = exchange("/serviceA/api");
            when(keyResolver.resolve(exchange, SERVICE_ID)).thenReturn(Mono.just("ip:198.51.100.9"));
            when(rateLimiter.isAllowedAnonymous(anyString(), anyString())).thenReturn(Mono.just(new RateLimiter.Response(true, Map.of())));

            StepVerifier.create(filterFactory.apply(config(SERVICE_ID, 10, 5, 2)).filter(exchange, chain))
                .expectComplete()
                .verify();

            verify(chain, times(1)).filter(exchange);
            verify(rateLimiter, times(1)).isAllowedAnonymous(SERVICE_ID, "ip:198.51.100.9");
            verify(rateLimiter, never()).isAllowed(anyString(), anyString());
        }

        @Test
        void givenAuthenticatedRequest_whenRequestArrives_thenOnlyTheIdentityBucketIsConsumed() {
            var exchange = exchange("/serviceA/api");
            when(keyResolver.resolve(exchange, SERVICE_ID)).thenReturn(Mono.just("user:USER"));
            when(rateLimiter.isAllowed(anyString(), anyString())).thenReturn(Mono.just(new RateLimiter.Response(true, Map.of())));

            StepVerifier.create(filterFactory.apply(config(SERVICE_ID, 10, 5, 2)).filter(exchange, chain))
                .expectComplete()
                .verify();

            verify(rateLimiter, times(1)).isAllowed(SERVICE_ID, "user:USER");
            verify(rateLimiter, never()).isAllowedAnonymous(anyString(), anyString());
        }

        @Test
        void givenRequestWithoutServiceInPath_whenRequestArrives_thenRequestIsForwarded() {
            var exchange = exchange("/");
            when(keyResolver.resolve(exchange, SERVICE_ID)).thenReturn(Mono.just(CALLER));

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
            when(messageService.createMessage(anyString(), any(), any(), any(), any(), any())).thenReturn(message);
            when(message.mapToView()).thenReturn(new ApiMessageView());
            when(objectMapper.writeValueAsBytes(any())).thenReturn("Serialized Message".getBytes());
            when(keyResolver.resolve(exchange, SERVICE_ID)).thenReturn(Mono.just(CALLER));
            when(rateLimiter.isAllowed(anyString(), anyString())).thenReturn(Mono.just(new RateLimiter.Response(false, Map.of())));

            StepVerifier.create(filterFactory.apply(config(SERVICE_ID, 10, 5, 2)).filter(exchange, chain))
                .expectComplete()
                .verify();

            ServerHttpResponse response = exchange.getResponse();
            assertEquals(HttpStatus.TOO_MANY_REQUESTS, response.getStatusCode());

            verify(messageService).createMessage(
                RATE_LIMIT_MESSAGE_KEY,
                SERVICE_ID,
                CALLER_FINGERPRINT,
                "10",
                "5",
                "2"
            );
        }

        @Test
        void givenExhaustedAllowance_whenRequestArrives_thenLogLineAndBodyDescribeTheEffectiveLimit() throws JsonProcessingException {
            var exchange = exchange("/serviceA/api");
            when(keyResolver.resolve(exchange, SERVICE_ID)).thenReturn(Mono.just(CALLER));
            when(rateLimiter.isAllowed(anyString(), anyString())).thenReturn(Mono.just(new RateLimiter.Response(false, Map.of())));
            var filter = filterFactoryWithRealMessages(rateLimiter).apply(config(SERVICE_ID, 10, 5, 2));

            List<String> logMessages = logMessagesOfFilterFactory(() ->
                StepVerifier.create(filter.filter(exchange, chain)).expectComplete().verify()
            );

            assertEquals(1, logMessages.size(), logMessages.toString());
            String logLine = logMessages.get(0);
            assertTrue(logLine.startsWith("ZWESG429I"), logLine);
            assertTrue(logLine.contains("service '" + SERVICE_ID + "'"), logLine);
            assertTrue(logLine.contains("caller '" + CALLER_FINGERPRINT + "'"), logLine);
            assertTrue(logLine.contains("burst of 10 request(s)"), logLine);
            assertTrue(logLine.contains("refills 5 request(s) per 2 minute(s)"), logLine);
            assertFalse(logLine.contains(CALLER), "The caller key must never be logged: " + logLine);

            String body = ((MockServerHttpResponse) exchange.getResponse()).getBodyAsString().block();
            JsonNode rejection = new ObjectMapper().readTree(body).path("messages").path(0);
            String messageContent = rejection.path("messageContent").asText();
            assertEquals("ZWESG429I", rejection.path("messageNumber").asText(), body);
            assertEquals("INFO", rejection.path("messageType").asText(), body);
            assertTrue(messageContent.contains("caller '" + CALLER_FINGERPRINT + "'"), body);
            assertTrue(messageContent.contains("burst of 10 request(s)"), body);
            assertTrue(messageContent.contains("refills 5 request(s) per 2 minute(s)"), body);
            assertFalse(messageContent.contains(CALLER), "The caller key must never reach the client: " + body);
        }

        @Test
        void freshClientRejectedBySharedLimitSeesTheAggregatePolicyInResponseAndLog() throws JsonProcessingException {
            var limiter = new InMemoryRateLimiter();
            limiter.anonymousCapacity = 3;
            limiter.anonymousTokens = 2;
            limiter.anonymousRefillDuration = 7;
            var filter = filterFactoryWithRealMessages(limiter).apply(config(SERVICE_ID, 10, 5, 1));
            for (int i = 1; i <= 3; i++) {
                var admitted = exchange("/serviceA/api");
                when(keyResolver.resolve(admitted, SERVICE_ID)).thenReturn(Mono.just("ip:192.0.2." + i));
                filter.filter(admitted, chain).block();
                verify(chain).filter(admitted);
            }

            var fresh = exchange("/serviceA/api");
            when(keyResolver.resolve(fresh, SERVICE_ID)).thenReturn(Mono.just("ip:192.0.2.4"));
            var logs = logMessagesOfFilterFactory(() -> filter.filter(fresh, chain).block());
            assertEquals(HttpStatus.TOO_MANY_REQUESTS, fresh.getResponse().getStatusCode());
            verify(chain, never()).filter(fresh);
            String body = ((MockServerHttpResponse) fresh.getResponse()).getBodyAsString().block();
            var message = new ObjectMapper().readTree(body).path("messages").path(0);
            assertAll(
                () -> assertAggregatePolicy(message.path("messageContent").asText()),
                () -> assertTrue(describesSharedLimit(message.path("messageReason").asText()), body),
                () -> assertAggregatePolicy(String.join(" ", logs))
            );
        }

        private boolean describesSharedLimit(String text) {
            return text.matches("(?is).*(aggregate|shared|combined|all (anonymous|unauthenticated)).*");
        }

        private void assertAggregatePolicy(String text) {
            assertAll(
                () -> assertTrue(describesSharedLimit(text), text),
                () -> assertTrue(text.contains(SERVICE_ID), text),
                () -> assertTrue(text.contains("burst of 3 request"), text),
                () -> assertTrue(text.contains("refills 2 request(s) per 7 minute"), text)
            );
        }

        @Test
        void givenUnserializableMessage_whenRequestIsRejected_thenErrorIsPropagated() throws JsonProcessingException {
            var exchange = exchange("/serviceA/api");
            when(messageService.createMessage(anyString(), any(), any(), any(), any(), any())).thenReturn(message);
            when(message.mapToView()).thenReturn(new ApiMessageView());
            when(objectMapper.writeValueAsBytes(any())).thenThrow(new JsonProcessingException("Mocked exception") {});
            when(keyResolver.resolve(exchange, SERVICE_ID)).thenReturn(Mono.just(CALLER));
            when(rateLimiter.isAllowed(anyString(), anyString())).thenReturn(Mono.just(new RateLimiter.Response(false, Map.of())));

            StepVerifier.create(filterFactory.apply(config(SERVICE_ID, 10, 5, 2)).filter(exchange, chain))
                .expectError(JsonProcessingException.class)
                .verify();
        }

    }

}
