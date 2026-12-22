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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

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
        limiter.timeMeter = timeMeter;
        return limiter;
    }

    private boolean isAllowed(String serviceId, String callerId) {
        return rateLimiter.isAllowed(serviceId, callerId).block().isAllowed();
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

        @Test
        void givenGatewayDefaults_whenRead_thenTheInactivityIntervalIsOneHourOfASingleGatewaySetting() {
            InMemoryRateLimiter limiter = new InMemoryRateLimiter();

            assertEquals(IdleBucketEviction.DEFAULT_INACTIVITY_INTERVAL_MINUTES, IdleBucketEviction.inactivityIntervalOf(limiter));
            assertEquals("${apiml.gateway.rateLimiterInactivityInterval:60}", IdleBucketEviction.inactivityIntervalProperty());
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
    class BucketEviction {

        @Test
        void givenManyDistinctCallersThatStayedIdleBeyondTheInterval_whenCleanupRuns_thenTheirBucketsAreReclaimedWithoutAnotherRequest() {
            rateLimiter.configure(SERVICE, 5, 5, 1);
            for (int caller = 0; caller < 100; caller++) {
                assertTrue(isAllowed(SERVICE, "caller-" + caller));
            }

            timeMeter.advance(Duration.ofMinutes(61));

            assertEquals(100, IdleBucketEviction.evictIdleBuckets(rateLimiter),
                "Every bucket idle for at least the inactivity interval is reclaimed without any request for the key");
            assertEquals(0, IdleBucketEviction.evictIdleBuckets(rateLimiter), "A second pass finds nothing left to reclaim");
            assertAllowance(SERVICE, "caller-0", 5);
        }

        @Test
        void givenPartiallyUsedBuckets_whenTheIntervalElapsesBeforeTheirRefill_thenTheyAreRetained() {
            rateLimiter.configure(SERVICE, 5, 5, 120);
            for (int caller = 0; caller < 3; caller++) {
                assertTrue(isAllowed(SERVICE, "caller-" + caller));
                assertTrue(isAllowed(SERVICE, "caller-" + caller));
            }

            timeMeter.advance(Duration.ofMinutes(61));

            assertEquals(0, IdleBucketEviction.evictIdleBuckets(rateLimiter),
                "A bucket that has not replenished to the capacity of the service must not be removed");
            for (int caller = 0; caller < 3; caller++) {
                assertAllowance(SERVICE, "caller-" + caller, 3);
            }
        }

        @Test
        void givenThrottledCaller_whenTheInactivityIntervalElapsesBeforeTheRefill_thenTheCallerStaysThrottled() {
            rateLimiter.configure(SERVICE, 5, 5, 120);
            assertAllowance(SERVICE, CALLER, 5);

            timeMeter.advance(Duration.ofMinutes(61));

            assertFalse(isAllowed(SERVICE, CALLER), "Cleaning up a depleted bucket must never hand the caller a fresh allowance");

            timeMeter.advance(Duration.ofMinutes(59));

            assertAllowance(SERVICE, CALLER, 5);
        }

        @Test
        void givenExhaustedBucket_whenTheInactivityIntervalElapses_thenCleanupLeavesItInPlace() {
            rateLimiter.configure(SERVICE, 5, 5, 120);
            assertAllowance(SERVICE, CALLER, 5);

            timeMeter.advance(Duration.ofMinutes(61));

            assertEquals(0, IdleBucketEviction.evictIdleBuckets(rateLimiter), "A depleted bucket is never eligible for removal");
            assertFalse(isAllowed(SERVICE, CALLER), "The throttle survives the cleanup pass");
        }

        @Test
        void givenPartiallyReplenishedBucket_whenTheIntervalElapses_thenItIsRetainedUntilItsAllowanceIsFull() {
            rateLimiter.configure(SERVICE, 5, 2, 120);
            assertAllowance(SERVICE, CALLER, 5);
            timeMeter.advance(Duration.ofMinutes(130));

            assertEquals(0, IdleBucketEviction.evictIdleBuckets(rateLimiter),
                "The bucket holds 2 of 5 requests, reclaiming it would grant the caller 3 extra requests");
            assertAllowance(SERVICE, CALLER, 2);
        }

        @Test
        void givenContinuedActivity_whenTheCreationTimeIsOlderThanTheInterval_thenTheBucketIsRetained() {
            rateLimiter.configure(SERVICE, 5, 5, 1);
            assertTrue(isAllowed(SERVICE, CALLER));
            timeMeter.advance(Duration.ofMinutes(30));
            assertTrue(isAllowed(SERVICE, CALLER));

            timeMeter.advance(Duration.ofMinutes(40));

            assertEquals(0, IdleBucketEviction.evictIdleBuckets(rateLimiter),
                "The bucket was used 40 minutes ago; the inactivity clock runs from the last use, not from the creation");

            timeMeter.advance(Duration.ofMinutes(30));

            assertEquals(1, IdleBucketEviction.evictIdleBuckets(rateLimiter),
                "Once the bucket stays unused for the whole interval it is reclaimed");
        }

        @Test
        void givenReclaimedBucket_whenTheCallerReturns_thenTheBucketIsRecreatedFromTheCurrentServiceConfiguration() {
            rateLimiter.configure(SERVICE, 5, 5, 1);
            assertTrue(isAllowed(SERVICE, CALLER));
            timeMeter.advance(Duration.ofMinutes(61));
            assertEquals(1, IdleBucketEviction.evictIdleBuckets(rateLimiter));

            rateLimiter.configure(SERVICE, 3, 3, 1);

            assertAllowance(SERVICE, CALLER, 3);
        }

        @Test
        void givenActiveAndIdleCustomers_whenCleanupRuns_thenOnlyTheIdleBucketsOfTheServiceAreReclaimed() {
            rateLimiter.configure("serviceA", 5, 5, 1);
            rateLimiter.configure("serviceB", 5, 5, 1);
            assertTrue(isAllowed("serviceA", "active"));
            assertTrue(isAllowed("serviceA", "idle"));
            assertTrue(isAllowed("serviceB", "active"));

            timeMeter.advance(Duration.ofMinutes(30));
            assertTrue(isAllowed("serviceA", "active"));
            timeMeter.advance(Duration.ofMinutes(40));

            assertEquals(2, IdleBucketEviction.evictIdleBuckets(rateLimiter),
                "Only the idle bucket of the other caller and the idle bucket of the other service are reclaimed; the bucket used 40 minutes ago is retained");

            assertAllowance("serviceA", "active", 5);
            assertAllowance("serviceA", "idle", 5);
            assertAllowance("serviceB", "active", 5);
        }

        @Test
        void givenAnIdleBucket_whenItIsReclaimed_thenTheDiagnosticsNameItsFingerprintAndNeverTheCallerKey() {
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
                rateLimiter.configure(SERVICE, 5, 5, 1);
                assertTrue(isAllowed(SERVICE, caller));
                timeMeter.advance(Duration.ofMinutes(61));
                assertEquals(1, IdleBucketEviction.evictIdleBuckets(rateLimiter));
            } finally {
                logger.detachAppender(appender);
                logger.setLevel(previousLevel);
            }

            List<String> messages = appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
            String fingerprint = InMemoryRateLimiter.callerFingerprint(caller);
            assertTrue(messages.stream().anyMatch(message -> message.contains(SERVICE) && message.contains(fingerprint)),
                "The reclamation must name the service and the caller fingerprint: " + messages);
            assertTrue(messages.stream().noneMatch(message -> message.contains(caller)),
                "The caller key must never be logged: " + messages);
        }

        @Test
        void givenRequestsAndCleanupRacingForAnIdleBucket_thenNoMoreRequestsThanTheCapacityAreAdmitted() throws InterruptedException {
            rateLimiter.configure(SERVICE, 5, 5, 120);
            ExecutorService workers = Executors.newFixedThreadPool(13);
            try {
                for (int round = 0; round < 50; round++) {
                    String caller = "racing-caller-" + round;
                    assertTrue(isAllowed(SERVICE, caller));
                    timeMeter.advance(Duration.ofMinutes(120));

                    CountDownLatch start = new CountDownLatch(1);
                    AtomicInteger admitted = new AtomicInteger();
                    List<Future<?>> futures = new ArrayList<>();
                    for (int request = 0; request < 12; request++) {
                        futures.add(workers.submit(() -> {
                            start.await();
                            if (isAllowed(SERVICE, caller)) {
                                admitted.incrementAndGet();
                            }
                            return null;
                        }));
                    }
                    futures.add(workers.submit(() -> {
                        start.await();
                        for (int pass = 0; pass < 20; pass++) {
                            IdleBucketEviction.evictIdleBuckets(rateLimiter);
                        }
                        return null;
                    }));

                    start.countDown();
                    for (Future<?> future : futures) {
                        awaitWithoutWrappingTheFailure(future);
                    }

                    assertEquals(5, admitted.get(),
                        "Round " + round + " admitted a request above the capacity of the service while the bucket was reclaimed");
                }
            } finally {
                workers.shutdownNow();
            }
        }

        private void awaitWithoutWrappingTheFailure(Future<?> future) throws InterruptedException {
            try {
                future.get();
            } catch (ExecutionException e) {
                if (e.getCause() instanceof AssertionError assertionError) {
                    throw assertionError;
                }
                if (e.getCause() instanceof RuntimeException runtimeException) {
                    throw runtimeException;
                }
                throw new AssertionError(e.getCause());
            }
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
