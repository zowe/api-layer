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
import io.github.bucket4j.TimeMeter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class InMemoryRateLimiterTest {

    private static final int DEFAULT_CAPACITY = 5;
    private static final int DEFAULT_TOKENS = 5;
    private static final int DEFAULT_REFILL_DURATION = 1;
    private static final String CALLER = "caller";
    private static final String SERVICE = "service";

    private final ManualTimeMeter timeMeter = new ManualTimeMeter();
    private InMemoryRateLimiter rateLimiter;

    @BeforeEach
    void setUp() {
        rateLimiter = newRateLimiter();
    }

    private InMemoryRateLimiter newRateLimiter() {
        InMemoryRateLimiter limiter = new InMemoryRateLimiter();
        limiter.capacity = DEFAULT_CAPACITY;
        limiter.tokens = DEFAULT_TOKENS;
        limiter.refillDuration = DEFAULT_REFILL_DURATION;
        limiter.anonymousCapacity = 10;
        limiter.anonymousTokens = 10;
        limiter.anonymousRefillDuration = DEFAULT_REFILL_DURATION;
        limiter.timeMeter = timeMeter;
        return limiter;
    }

    private boolean isAllowed(String serviceId, String callerId) {
        return rateLimiter.isAllowed(serviceId, callerId).block().isAllowed();
    }

    private boolean isAllowedAnonymous(String serviceId, String callerId) {
        return rateLimiter.isAllowedAnonymous(serviceId, callerId).block().isAllowed();
    }

    private void assertAllowance(String serviceId, String callerId, int expectedAllowed) {
        for (int request = 1; request <= expectedAllowed; request++) {
            assertTrue(isAllowed(serviceId, callerId), "Request " + request + " of service '" + serviceId + "' should be allowed");
        }
        assertFalse(isAllowed(serviceId, callerId), "Service '" + serviceId + "' should reject a request above the allowance of " + expectedAllowed);
    }

    @Nested
    class GatewayDefaults {

        @Test
        void givenNoServiceConfiguration_whenReadConfiguration_thenGatewayDefaultsAreUsed() {
            assertEquals(new RateLimitConfiguration(DEFAULT_CAPACITY, DEFAULT_TOKENS, DEFAULT_REFILL_DURATION), rateLimiter.defaultConfiguration());
            assertEquals(new RateLimitConfiguration(DEFAULT_CAPACITY, DEFAULT_TOKENS, DEFAULT_REFILL_DURATION), rateLimiter.serviceConfiguration("unknown"));
        }

        @Test
        void givenRateLimiterContract_whenReadConfig_thenGatewayDefaultsAreReported() {
            Map<String, InMemoryRateLimiter.Config> config = rateLimiter.getConfig();

            assertEquals(1, config.size());
            assertEquals(DEFAULT_CAPACITY, config.get("default").getCapacity());
            assertEquals(DEFAULT_TOKENS, config.get("default").getTokens());
            assertEquals(DEFAULT_REFILL_DURATION, config.get("default").getRefillDuration());
            assertEquals(InMemoryRateLimiter.Config.class, rateLimiter.getConfigClass());
        }

        @Test
        void givenServiceWithOverrides_whenConfigured_thenGatewayDefaultsAreNotModified() {
            rateLimiter.configure(SERVICE, 50, 50, 2);

            assertEquals(new RateLimitConfiguration(50, 50, 2), rateLimiter.serviceConfiguration(SERVICE));
            assertEquals(new RateLimitConfiguration(DEFAULT_CAPACITY, DEFAULT_TOKENS, DEFAULT_REFILL_DURATION), rateLimiter.defaultConfiguration());
            assertEquals(DEFAULT_CAPACITY, rateLimiter.newConfig().getCapacity());
            assertEquals(DEFAULT_TOKENS, rateLimiter.newConfig().getTokens());
            assertEquals(DEFAULT_REFILL_DURATION, rateLimiter.newConfig().getRefillDuration());
        }

    }

    @Nested
    class ServiceConfiguration {

        @Test
        void givenServiceWithAllOverrides_whenConfigured_thenOverridesAreUsed() {
            rateLimiter.configure(SERVICE, 50, 50, 2);

            assertEquals(new RateLimitConfiguration(50, 50, 2), rateLimiter.serviceConfiguration(SERVICE));
            assertAllowance(SERVICE, CALLER, 50);
        }

        @Test
        void givenServiceWithOnlyCapacity_whenConfigured_thenRemainingSettingsFallBackToDefaults() {
            rateLimiter.configure(SERVICE, 10, null, null);

            assertEquals(new RateLimitConfiguration(10, DEFAULT_TOKENS, DEFAULT_REFILL_DURATION), rateLimiter.serviceConfiguration(SERVICE));
            assertAllowance(SERVICE, CALLER, 10);
        }

        @Test
        void givenServiceWithNonPositiveSettings_whenConfigured_thenDefaultsAreUsed() {
            rateLimiter.configure(SERVICE, 0, -1, 0);

            assertEquals(new RateLimitConfiguration(DEFAULT_CAPACITY, DEFAULT_TOKENS, DEFAULT_REFILL_DURATION), rateLimiter.serviceConfiguration(SERVICE));
            assertAllowance(SERVICE, CALLER, DEFAULT_CAPACITY);
        }

        @Test
        void givenServicesConfiguredInEitherOrder_whenEffectiveConfigurationIsRead_thenItIsTheSame() {
            rateLimiter.configure("serviceA", 50, 50, 2);
            rateLimiter.configure("serviceB", 10, null, null);

            InMemoryRateLimiter reversed = newRateLimiter();
            reversed.configure("serviceB", 10, null, null);
            reversed.configure("serviceA", 50, 50, 2);

            assertEquals(rateLimiter.serviceConfiguration("serviceA"), reversed.serviceConfiguration("serviceA"));
            assertEquals(rateLimiter.serviceConfiguration("serviceB"), reversed.serviceConfiguration("serviceB"));
            assertEquals(new RateLimitConfiguration(50, 50, 2), reversed.serviceConfiguration("serviceA"));
            assertEquals(new RateLimitConfiguration(10, DEFAULT_TOKENS, DEFAULT_REFILL_DURATION), reversed.serviceConfiguration("serviceB"));
        }

    }

    @Nested
    class ServiceIsolation {

        @Test
        void givenTwoServices_whenTheSameCallerExhaustsOneOfThem_thenTheOtherIsStillAllowed() {
            rateLimiter.configure("serviceA", 2, null, null);
            rateLimiter.configure("serviceB", 3, null, null);

            assertAllowance("serviceA", CALLER, 2);
            assertAllowance("serviceB", CALLER, 3);
        }

        @Test
        void givenService_whenDifferentCallersUseIt_thenEachCallerHasItsOwnAllowance() {
            assertAllowance(SERVICE, "caller1", DEFAULT_CAPACITY);

            assertTrue(isAllowed(SERVICE, "caller2"));
            assertTrue(isAllowed(SERVICE, "caller2"));
        }

        @Test
        void givenService_whenTheAllowanceIsConsumedThroughSeveralRequests_thenItIsShared() {
            for (int request = 1; request <= DEFAULT_CAPACITY; request++) {
                assertTrue(isAllowed(SERVICE, CALLER));
            }

            assertFalse(isAllowed(SERVICE, CALLER));
        }

    }

    @Nested
    class UnauthenticatedPolicy {

        @Test
        void concurrentClientsCanUseExactlyTheSharedAllowance() throws Exception {
            int clients = 12;
            rateLimiter.anonymousCapacity = 4;
            rateLimiter.anonymousTokens = 4;
            var start = new CyclicBarrier(clients);
            var pool = Executors.newFixedThreadPool(clients);
            try {
                List<Future<Boolean>> results = new ArrayList<>();
                for (int i = 1; i <= clients; i++) {
                    String client = "ip:192.0.2." + i;
                    results.add(pool.submit(() -> {
                        start.await(10, TimeUnit.SECONDS);
                        return isAllowedAnonymous(SERVICE, client);
                    }));
                }
                int admitted = 0;
                for (var result : results) {
                    if (result.get(10, TimeUnit.SECONDS)) {
                        admitted++;
                    }
                }
                assertEquals(4, admitted);
                assertFalse(isAllowedAnonymous(SERVICE, "ip:192.0.2.99"));
            } finally {
                pool.shutdownNow();
            }
        }

        private static final String CLIENT_A = "ip:198.51.100.1";
        private static final String CLIENT_B = "ip:198.51.100.2";

        @Test
        void givenUnauthenticatedRequest_whenAllowanceIsAvailable_thenItIsAllowedAndCountedInTheClientBucket() {
            var response = rateLimiter.isAllowedAnonymous(SERVICE, CLIENT_A).block();

            assertNotNull(response);
            assertTrue(response.isAllowed());
            assertEquals(String.valueOf(DEFAULT_CAPACITY - 1), response.getHeaders().get("X-RateLimit-Remaining"));
        }

        @Test
        void givenUnauthenticatedClient_whenItExhaustsItsAllowance_thenTheNextRequestOfThatClientIsRejected() {
            rateLimiter.configure(SERVICE, 2, 2, 1);

            assertTrue(isAllowedAnonymous(SERVICE, CLIENT_A));
            assertTrue(isAllowedAnonymous(SERVICE, CLIENT_A));
            assertFalse(isAllowedAnonymous(SERVICE, CLIENT_A));
        }

        @Test
        void givenSeveralUnauthenticatedClients_whenTheAggregateAllowanceIsExhausted_thenEveryClientOfTheServiceIsRejected() {
            rateLimiter.anonymousCapacity = 3;
            rateLimiter.anonymousTokens = 3;
            rateLimiter.configure(SERVICE, 5, 5, 1);

            assertTrue(isAllowedAnonymous(SERVICE, CLIENT_A));
            assertTrue(isAllowedAnonymous(SERVICE, CLIENT_A));
            assertTrue(isAllowedAnonymous(SERVICE, CLIENT_B));

            assertFalse(isAllowedAnonymous(SERVICE, CLIENT_A), "The client still has its own tokens but the aggregate is exhausted");
            assertFalse(isAllowedAnonymous(SERVICE, CLIENT_B), "The aggregate allowance is shared by every unauthenticated client of the service");
            assertTrue(isAllowedAnonymous("anotherService", "ip:203.0.113.9"), "Another service keeps its own aggregate allowance");
        }

        @Test
        void givenOneService_whenItsAggregateAllowanceIsExhausted_thenAnotherServiceKeepsItsAnonymousAllowance() {
            rateLimiter.anonymousCapacity = 2;
            rateLimiter.anonymousTokens = 2;
            rateLimiter.configure(SERVICE, 5, 5, 1);
            rateLimiter.configure("anotherService", 5, 5, 1);

            assertTrue(isAllowedAnonymous(SERVICE, CLIENT_A));
            assertTrue(isAllowedAnonymous(SERVICE, CLIENT_A));
            assertFalse(isAllowedAnonymous(SERVICE, CLIENT_B), "The aggregate of the service is exhausted");

            assertTrue(isAllowedAnonymous("anotherService", CLIENT_A), "The second service has its own aggregate bucket");
            assertTrue(isAllowedAnonymous("anotherService", CLIENT_A));
            assertFalse(isAllowedAnonymous("anotherService", CLIENT_B), "The second service's aggregate is independent");
            assertFalse(isAllowedAnonymous(SERVICE, CLIENT_B), "The first service stays exhausted");
        }

        @Test
        void givenUnauthenticatedTraffic_whenTheAggregateIsExhausted_thenAnAuthenticatedIdentityKeepsItsAllowance() {
            rateLimiter.anonymousCapacity = 2;
            rateLimiter.anonymousTokens = 2;
            rateLimiter.configure(SERVICE, 2, 2, 1);

            assertTrue(isAllowedAnonymous(SERVICE, CLIENT_A));
            assertTrue(isAllowedAnonymous(SERVICE, CLIENT_A));
            assertFalse(isAllowedAnonymous(SERVICE, CLIENT_A));

            assertAllowance(SERVICE, "user:USER", 2);
        }

        @Test
        void givenAnAuthenticatedIdentity_whenItExhaustsItsAllowance_thenUnauthenticatedClientsAreNotAffected() {
            rateLimiter.configure(SERVICE, 2, 2, 1);
            assertAllowance(SERVICE, "user:USER", 2);

            assertTrue(isAllowedAnonymous(SERVICE, CLIENT_A));
            assertTrue(isAllowedAnonymous(SERVICE, CLIENT_A));
        }

        @Test
        void givenTwoUnauthenticatedClients_whenOneOfThemIsRejectedByItsOwnAllowance_thenTheOtherKeepsItsAllowance() {
            rateLimiter.anonymousCapacity = 2;
            rateLimiter.anonymousTokens = 2;
            rateLimiter.configure(SERVICE, 1, 1, 1);

            assertTrue(isAllowedAnonymous(SERVICE, CLIENT_A));
            assertFalse(isAllowedAnonymous(SERVICE, CLIENT_A));
            assertTrue(isAllowedAnonymous(SERVICE, CLIENT_B), "The rejected client must not consume the budget of another client");
        }

        @Test
        void givenExhaustedAggregate_whenAClientIsRejected_thenItsOwnAllowanceIsNotConsumed() {
            rateLimiter.anonymousCapacity = 1;
            rateLimiter.anonymousTokens = 1;
            rateLimiter.configure(SERVICE, 2, 2, 1);
            assertTrue(isAllowedAnonymous(SERVICE, CLIENT_A));

            for (int request = 1; request <= 3; request++) {
                assertFalse(isAllowedAnonymous(SERVICE, CLIENT_B), "The aggregate allowance is exhausted");
            }

            // the per-IP bucket of the rejected client is untouched
            assertAllowance(SERVICE, CLIENT_B, 2);
        }

        @Test
        void givenNonPositiveAnonymousSettings_whenUnauthenticatedRequestArrives_thenTheDefaultsAreUsed() {
            rateLimiter.anonymousCapacity = 0;
            rateLimiter.anonymousTokens = -1;
            rateLimiter.anonymousRefillDuration = 0;

            assertEquals(new RateLimitConfiguration(100, 100, 1), rateLimiter.anonymousConfiguration());
            assertTrue(isAllowedAnonymous(SERVICE, CLIENT_A));
            assertTrue(isAllowed(SERVICE, "user:USER"));
        }

        @Test
        void givenUnauthenticatedRequests_whenReconfiguredWithTheSameSettings_thenTheirBucketsArePreserved() {
            rateLimiter.anonymousCapacity = 3;
            rateLimiter.anonymousTokens = 3;
            rateLimiter.configure(SERVICE, 2, 2, 1);
            assertTrue(isAllowedAnonymous(SERVICE, CLIENT_A));

            rateLimiter.configure(SERVICE, 2, 2, 1);

            assertTrue(isAllowedAnonymous(SERVICE, CLIENT_A));
            assertFalse(isAllowedAnonymous(SERVICE, CLIENT_A), "The per-IP bucket is preserved");
            assertTrue(isAllowedAnonymous(SERVICE, CLIENT_B));
            assertFalse(isAllowedAnonymous(SERVICE, CLIENT_B), "The aggregate bucket is preserved");
        }

        @Test
        void givenUnauthenticatedTraffic_whenTheRefillIntervalElapses_thenBothBucketsAreRestored() {
            rateLimiter.anonymousCapacity = 2;
            rateLimiter.anonymousTokens = 2;
            rateLimiter.configure(SERVICE, 2, 2, 1);
            assertTrue(isAllowedAnonymous(SERVICE, CLIENT_A));
            assertTrue(isAllowedAnonymous(SERVICE, CLIENT_A));
            assertFalse(isAllowedAnonymous(SERVICE, CLIENT_A));

            timeMeter.advance(Duration.ofMinutes(1));

            assertEquals(new RateLimitConfiguration(2, 2, 1), rateLimiter.anonymousConfiguration());
            assertTrue(isAllowedAnonymous(SERVICE, CLIENT_A));
            assertTrue(isAllowedAnonymous(SERVICE, CLIENT_A));
            assertFalse(isAllowedAnonymous(SERVICE, CLIENT_A));
        }

    }

    @Nested
    class Reconfiguration {

        @Test
        void givenServiceWithUnchangedConfiguration_whenConfiguredAgain_thenBucketsArePreserved() {
            rateLimiter.configure("serviceA", 5, 5, 1);
            for (int request = 1; request <= 3; request++) {
                assertTrue(isAllowed("serviceA", CALLER));
            }

            rateLimiter.configure("serviceA", 5, 5, 1);

            assertTrue(isAllowed("serviceA", CALLER));
            assertTrue(isAllowed("serviceA", CALLER));
            assertFalse(isAllowed("serviceA", CALLER));
        }

        @Test
        void givenServiceWithChangedConfiguration_whenConfiguredAgain_thenOtherServicesKeepTheirBuckets() {
            rateLimiter.configure("serviceA", 5, 5, 1);
            rateLimiter.configure("serviceB", 5, 5, 1);
            assertTrue(isAllowed("serviceA", CALLER));
            assertTrue(isAllowed("serviceA", CALLER));
            assertTrue(isAllowed("serviceB", CALLER));

            rateLimiter.configure("serviceA", 3, 3, 1);

            assertAllowance("serviceA", CALLER, 3);
            assertAllowance("serviceB", CALLER, DEFAULT_CAPACITY - 1);
        }

    }

    @Nested
    class Refilling {

        @Test
        void givenExhaustedService_whenRefillIntervalElapses_thenAllowanceIsRestored() {
            assertAllowance(SERVICE, CALLER, DEFAULT_CAPACITY);

            timeMeter.advance(Duration.ofMinutes(DEFAULT_REFILL_DURATION));

            assertAllowance(SERVICE, CALLER, DEFAULT_CAPACITY);
        }

        @Test
        void givenServiceWithRefillTokens_whenRefillIntervalElapses_thenOnlyRefillTokensAreRestored() {
            rateLimiter.configure(SERVICE, 5, 2, 1);
            assertAllowance(SERVICE, CALLER, 5);

            timeMeter.advance(Duration.ofMinutes(1));

            assertAllowance(SERVICE, CALLER, 2);
        }

        @Test
        void givenServiceWithLongerRefillInterval_whenTheShorterIntervalElapses_thenNothingIsRestored() {
            rateLimiter.configure(SERVICE, 5, 5, 2);
            assertAllowance(SERVICE, CALLER, 5);

            timeMeter.advance(Duration.ofMinutes(1));
            assertFalse(isAllowed(SERVICE, CALLER), "Nothing should be refilled before the configured interval");

            timeMeter.advance(Duration.ofMinutes(1));
            assertAllowance(SERVICE, CALLER, 5);
        }

        @Test
        void givenTwoServicesWithDifferentRefillIntervals_whenTimeElapses_thenEachServiceFollowsItsOwnConfiguration() {
            rateLimiter.configure("serviceA", 5, 5, 1);
            rateLimiter.configure("serviceB", 5, 5, 2);
            assertAllowance("serviceA", CALLER, 5);
            assertAllowance("serviceB", CALLER, 5);

            timeMeter.advance(Duration.ofMinutes(1));

            assertTrue(isAllowed("serviceA", CALLER));
            assertFalse(isAllowed("serviceB", CALLER));
        }

    }

    @Nested
    class Diagnostics {

        @Test
        void givenAllowedRequest_whenResponseIsRead_thenRemainingAllowanceIsReported() {
            var response = rateLimiter.isAllowed(SERVICE, CALLER).block();

            assertNotNull(response);
            assertEquals(String.valueOf(DEFAULT_CAPACITY - 1), response.getHeaders().get("X-RateLimit-Remaining"));
        }

        @Test
        void givenCallerKey_whenFingerprinted_thenOnlyShortStableHashIsExposed() {
            String fingerprint = InMemoryRateLimiter.callerFingerprint(CALLER);

            assertEquals(8, fingerprint.length());
            assertEquals(fingerprint, InMemoryRateLimiter.callerFingerprint(CALLER));
            assertNotEquals(fingerprint, InMemoryRateLimiter.callerFingerprint("another caller"));
            assertFalse(fingerprint.contains(CALLER));
            assertEquals("-", InMemoryRateLimiter.callerFingerprint(""));
            assertEquals("-", InMemoryRateLimiter.callerFingerprint(null));
        }
        @Test
        void givenServiceLifecycle_whenEventsHappen_thenDebugTrailDescribesThemWithoutTheCallerKey() {
            String caller = "secretCallerTokenValue";
            LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
            ch.qos.logback.classic.Logger logger = context.getLogger(InMemoryRateLimiter.class);
            Level previousLevel = logger.getLevel();
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.setContext(context);
            appender.start();
            logger.setLevel(Level.DEBUG);
            logger.addAppender(appender);
            try {
                rateLimiter.configure(SERVICE, 2, 2, 1);
                assertAllowance(SERVICE, caller, 2);
                timeMeter.advance(Duration.ofMinutes(1));
                assertTrue(isAllowed(SERVICE, caller));
            } finally {
                logger.detachAppender(appender);
                logger.setLevel(previousLevel);
            }

            List<String> messages = appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
            assertTrue(messages.stream().anyMatch(message -> message.contains("is constructed with configuration")), messages.toString());
            assertTrue(messages.stream().anyMatch(message -> message.contains("created a bucket for caller '")), messages.toString());
            assertTrue(messages.stream().anyMatch(message -> message.contains("exhausted the bucket of caller '")), messages.toString());
            assertTrue(messages.stream().anyMatch(message -> message.contains("renewed the bucket of caller '")), messages.toString());
            assertTrue(messages.stream().noneMatch(message -> message.contains(caller)), "The caller key must never be logged: " + messages);
        }

    }

    private static final class ManualTimeMeter implements TimeMeter {

        private long nanos;

        @Override
        public long currentTimeNanos() {
            return nanos;
        }

        @Override
        public boolean isWallClockBased() {
            return false;
        }

        private void advance(Duration duration) {
            nanos += duration.toNanos();
        }

    }

}
