/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.mcp;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.bucket4j.TimeMeter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.zowe.apiml.gateway.mcp.McpWorkloadLimiter.Admission;
import org.zowe.apiml.mcp.McpServiceMetadata;
import org.zowe.apiml.message.yaml.YamlMessageService;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The workload limiter of the MCP tool calls: a token bucket per (service, tool, user, agent), a
 * concurrency slot per (service, tool), the per-tool metadata overrides that can only lower the
 * Gateway limits and the eviction of idle keys. Time is driven by a manual meter, so no test
 * waits for a bucket to refill.
 */
class McpWorkloadLimiterTest {

    private static final String SERVICE = "mcpservice";
    private static final String OTHER_SERVICE = "otherservice";
    private static final String TOOL = "weather";
    private static final String OTHER_TOOL = "forecast";
    private static final String USER = "USER1";
    private static final String OTHER_USER = "USER2";
    private static final String AGENT = "agent-1";
    private static final String OTHER_AGENT = "agent-2";

    private final YamlMessageService messageService = new YamlMessageService("/gateway-log-messages.yml");
    private final ManualTimeMeter timeMeter = new ManualTimeMeter();
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(McpWorkloadLimiter.class)).addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(McpWorkloadLimiter.class)).detachAppender(logs);
    }

    private McpWorkloadLimiter limiter(int callsPerMinute, int maxConcurrentCalls) {
        return new McpWorkloadLimiter(
            new McpLimitsProperties(true, callsPerMinute, maxConcurrentCalls), messageService, timeMeter);
    }

    private Admission call(McpWorkloadLimiter limiter, String user, String agent) {
        return limiter.tryAcquire(SERVICE, TOOL, user, agent);
    }

    private static Map<String, String> metadata(String tool, String property, String value) {
        Map<String, String> metadata = new HashMap<>();
        metadata.put(McpServiceMetadata.MCP_LIMITS_TOOLS_PREFIX + tool + "." + property, value);
        return metadata;
    }

    private static String callsPerMinute() {
        return McpServiceMetadata.MCP_LIMITS_CALLS_PER_MINUTE;
    }

    private static String maxConcurrentCalls() {
        return McpServiceMetadata.MCP_LIMITS_MAX_CONCURRENT_CALLS;
    }

    private long warnings() {
        return logs.list.stream().filter(event -> event.getLevel() == Level.WARN).count();
    }

    @Test
    void givenExhaustedBucket_whenTheWindowPasses_thenCallsAreAllowedAgain() {
        McpWorkloadLimiter limiter = limiter(2, 10);

        assertTrue(call(limiter, USER, AGENT).isAllowed());
        assertTrue(call(limiter, USER, AGENT).isAllowed());

        Admission rejected = call(limiter, USER, AGENT);
        assertFalse(rejected.isAllowed());
        assertEquals(McpWorkloadLimiter.LIMIT_RATE, rejected.limit());
        assertNull(rejected.permit());

        timeMeter.advance(Duration.ofSeconds(60));

        assertTrue(call(limiter, USER, AGENT).isAllowed());
    }

    @Test
    void givenRejectedCalls_whenTheWindowPasses_thenTheWholeWindowIsAvailableAgain() {
        McpWorkloadLimiter limiter = limiter(2, 10);

        assertTrue(call(limiter, USER, AGENT).isAllowed());
        assertTrue(call(limiter, USER, AGENT).isAllowed());
        assertFalse(call(limiter, USER, AGENT).isAllowed());
        timeMeter.advance(Duration.ofSeconds(30));
        assertFalse(call(limiter, USER, AGENT).isAllowed(), "The rejected attempts must not refill the bucket");
        timeMeter.advance(Duration.ofSeconds(30));

        assertTrue(call(limiter, USER, AGENT).isAllowed());
        assertTrue(call(limiter, USER, AGENT).isAllowed());
        assertFalse(call(limiter, USER, AGENT).isAllowed());
    }

    @Test
    void givenExhaustedBucket_whenAnotherUserCalls_thenTheOtherUserIsNotLimited() {
        McpWorkloadLimiter limiter = limiter(1, 10);

        assertTrue(call(limiter, USER, AGENT).isAllowed());
        assertFalse(call(limiter, USER, AGENT).isAllowed());

        assertTrue(call(limiter, OTHER_USER, AGENT).isAllowed());
    }

    @Test
    void givenExhaustedBucket_whenAnotherAgentCalls_thenTheOtherAgentIsNotLimited() {
        McpWorkloadLimiter limiter = limiter(1, 10);

        assertTrue(call(limiter, USER, AGENT).isAllowed());
        assertFalse(call(limiter, USER, AGENT).isAllowed());

        assertTrue(call(limiter, USER, OTHER_AGENT).isAllowed());
    }

    @Test
    void givenExhaustedBucket_whenAnotherToolOrServiceCalls_thenTheyAreNotLimited() {
        McpWorkloadLimiter limiter = limiter(1, 10);

        assertTrue(limiter.tryAcquire(SERVICE, TOOL, USER, AGENT).isAllowed());
        assertFalse(limiter.tryAcquire(SERVICE, TOOL, USER, AGENT).isAllowed());

        assertTrue(limiter.tryAcquire(SERVICE, OTHER_TOOL, USER, AGENT).isAllowed());
        assertTrue(limiter.tryAcquire(OTHER_SERVICE, TOOL, USER, AGENT).isAllowed());
    }

    @Test
    void givenMissingUserIdAndAgentId_whenLimited_thenAllSuchCallersShareTheDashKey() {
        McpWorkloadLimiter limiter = limiter(1, 10);

        assertTrue(call(limiter, null, null).isAllowed());
        assertFalse(call(limiter, null, null).isAllowed());
        assertFalse(call(limiter, "", " ").isAllowed(), "A blank user or agent id is the '-' key too");
        assertTrue(call(limiter, USER, null).isAllowed(), "A missing agent id is still a separate key");
        assertTrue(call(limiter, null, AGENT).isAllowed(), "A missing user id is still a separate key");
    }

    @Test
    void givenExhaustedConcurrencySlots_whenPermitIsReleased_thenTheNextCallIsAllowed() {
        McpWorkloadLimiter limiter = limiter(10, 1);

        Admission first = call(limiter, USER, AGENT);
        assertTrue(first.isAllowed());
        assertNotNull(first.permit());

        Admission rejected = call(limiter, USER, AGENT);
        assertFalse(rejected.isAllowed());
        assertEquals(McpWorkloadLimiter.LIMIT_CONCURRENCY, rejected.limit());
        assertEquals(1L, rejected.retryAfterSeconds());

        first.permit().release();

        Admission next = call(limiter, USER, AGENT);
        assertTrue(next.isAllowed());
        next.permit().release();
    }

    @Test
    void givenExhaustedConcurrencySlots_whenAnotherUserCalls_thenRejectedAcrossCallers() {
        McpWorkloadLimiter limiter = limiter(10, 1);

        Admission first = call(limiter, USER, AGENT);
        assertTrue(first.isAllowed());

        assertEquals(McpWorkloadLimiter.LIMIT_CONCURRENCY, call(limiter, OTHER_USER, OTHER_AGENT).limit());
        assertTrue(call(limiter, OTHER_USER, OTHER_AGENT).isAllowed() == false);
    }

    @Test
    void givenExhaustedConcurrencySlots_whenAnotherToolCalls_thenItHasItsOwnSlots() {
        McpWorkloadLimiter limiter = limiter(10, 1);

        assertTrue(limiter.tryAcquire(SERVICE, TOOL, USER, AGENT).isAllowed());
        assertFalse(limiter.tryAcquire(SERVICE, TOOL, USER, AGENT).isAllowed());

        assertTrue(limiter.tryAcquire(SERVICE, OTHER_TOOL, USER, AGENT).isAllowed());
    }

    @Test
    void givenPermitReleasedTwice_whenNextCallComes_thenOnlyOneSlotIsFree() {
        McpWorkloadLimiter limiter = limiter(10, 1);

        Admission first = call(limiter, USER, AGENT);
        first.permit().release();
        first.permit().release();

        Admission second = call(limiter, USER, AGENT);
        assertTrue(second.isAllowed());
        assertFalse(call(limiter, USER, AGENT).isAllowed(),
            "The double release must not make two slots available");
    }

    @Test
    void givenRateRejected_whenTheSlotWasReserved_thenTheSlotIsReleased() {
        McpWorkloadLimiter limiter = limiter(1, 2);

        Admission first = call(limiter, USER, AGENT);
        assertTrue(first.isAllowed());
        Admission rateRejected = call(limiter, USER, AGENT);
        assertEquals(McpWorkloadLimiter.LIMIT_RATE, rateRejected.limit());

        Admission otherUser = call(limiter, OTHER_USER, AGENT);
        assertTrue(otherUser.isAllowed(), "The rate rejected call must not hold a concurrency slot");
        assertEquals(McpWorkloadLimiter.LIMIT_CONCURRENCY, call(limiter, OTHER_USER, AGENT).limit(),
            "Both slots are taken: one by the first call, one by the other user");
    }

    @Test
    void givenRateRejected_whenItWaitsForRetryAfter_thenRetryAfterIsTheRestOfTheWindow() {
        McpWorkloadLimiter limiter = limiter(1, 10);

        assertTrue(call(limiter, USER, AGENT).isAllowed());
        Admission rejected = call(limiter, USER, AGENT);
        assertEquals(60L, rejected.retryAfterSeconds());

        timeMeter.advance(Duration.ofSeconds(20));
        assertEquals(40L, call(limiter, USER, AGENT).retryAfterSeconds());
    }

    @Test
    void givenRateBucket_whenPermitIsReleased_thenTheRateBucketIsNotRefilled() {
        McpWorkloadLimiter limiter = limiter(1, 10);

        Admission first = call(limiter, USER, AGENT);
        first.permit().release();

        assertFalse(call(limiter, USER, AGENT).isAllowed(), "Releasing the slot must not return the rate token");
    }

    @Test
    void givenMetadataLoweringTheLimits_whenTheToolIsCalled_thenTheServiceLimitsAreApplied() {
        McpWorkloadLimiter limiter = limiter(60, 10);
        Map<String, String> metadata = new HashMap<>();
        metadata.put(McpServiceMetadata.MCP_LIMITS_TOOLS_PREFIX + TOOL + "." + callsPerMinute(), "2");
        metadata.put(McpServiceMetadata.MCP_LIMITS_TOOLS_PREFIX + TOOL + "." + maxConcurrentCalls(), "1");
        limiter.configure(SERVICE, metadata);

        Admission first = call(limiter, USER, AGENT);
        assertTrue(first.isAllowed());
        Admission second = call(limiter, USER, AGENT);
        assertEquals(McpWorkloadLimiter.LIMIT_CONCURRENCY, second.limit(),
            "One slot of the metadata overrides the Gateway default of 10");
        first.permit().release();

        Admission next = call(limiter, USER, AGENT);
        assertTrue(next.isAllowed());
        next.permit().release();
        assertEquals(McpWorkloadLimiter.LIMIT_RATE, call(limiter, USER, AGENT).limit(),
            "Two calls per minute of the metadata override the Gateway default of 60");
        assertTrue(limiter.tryAcquire(SERVICE, OTHER_TOOL, USER, AGENT).isAllowed(),
            "A tool without metadata keeps the Gateway limits");
        assertTrue(limiter.tryAcquire(OTHER_SERVICE, TOOL, USER, AGENT).isAllowed(),
            "A service without metadata keeps the Gateway limits");
    }

    @Test
    void givenMetadataAboveTheGatewayLimit_whenConfigured_thenIgnoredWithOneWarningPerService() {
        McpWorkloadLimiter limiter = limiter(2, 2);
        Map<String, String> metadata = new HashMap<>();
        metadata.put(McpServiceMetadata.MCP_LIMITS_TOOLS_PREFIX + TOOL + "." + callsPerMinute(), "50");
        metadata.put(McpServiceMetadata.MCP_LIMITS_TOOLS_PREFIX + TOOL + "." + maxConcurrentCalls(), "5");
        metadata.put(McpServiceMetadata.MCP_LIMITS_TOOLS_PREFIX + OTHER_TOOL + "." + callsPerMinute(), "100");

        limiter.configure(SERVICE, metadata);
        limiter.configure(SERVICE, metadata);

        assertEquals(1, warnings(), "One WARN per service at route build");
        Admission first = call(limiter, USER, AGENT);
        assertTrue(first.isAllowed());
        Admission second = call(limiter, USER, AGENT);
        assertTrue(second.isAllowed());
        first.permit().release();
        second.permit().release();
        assertEquals(McpWorkloadLimiter.LIMIT_RATE, call(limiter, USER, AGENT).limit(),
            "A value above the Gateway limit must not raise the Gateway limit");
        assertEquals(1, limiter.rateBucketCount());
    }

    @Test
    void givenMetadataWithAnInvalidValue_whenConfigured_thenIgnoredWithWarning() {
        McpWorkloadLimiter limiter = limiter(2, 5);

        limiter.configure(SERVICE, metadata(TOOL, callsPerMinute(), "many"));
        limiter.configure(SERVICE, metadata(TOOL, maxConcurrentCalls(), "0"));

        assertEquals(1, warnings());
        assertTrue(call(limiter, USER, AGENT).isAllowed());
        assertTrue(call(limiter, USER, AGENT).isAllowed());
        assertEquals(McpWorkloadLimiter.LIMIT_RATE, call(limiter, USER, AGENT).limit());
    }

    @Test
    void givenMetadataOfAnotherService_whenConfigured_thenTheOtherServiceKeepsTheGatewayLimits() {
        McpWorkloadLimiter limiter = limiter(60, 10);
        limiter.configure(SERVICE, metadata(TOOL, callsPerMinute(), "1"));

        assertTrue(call(limiter, USER, AGENT).isAllowed());
        assertEquals(McpWorkloadLimiter.LIMIT_RATE, call(limiter, USER, AGENT).limit());
        assertTrue(limiter.tryAcquire(OTHER_SERVICE, TOOL, USER, AGENT).isAllowed());
    }

    @Test
    void givenMetadataWithoutLimitKeys_whenConfigured_thenTheGatewayLimitsAreKept() {
        McpWorkloadLimiter limiter = limiter(2, 10);
        Map<String, String> metadata = new HashMap<>();
        metadata.put(McpServiceMetadata.MCP_ENABLED, "true");
        metadata.put(McpServiceMetadata.MCP_LIMITS_TOOLS_PREFIX + "broken", "5");
        limiter.configure(SERVICE, metadata);

        assertEquals(0, warnings());
        assertTrue(call(limiter, USER, AGENT).isAllowed());
        assertTrue(call(limiter, USER, AGENT).isAllowed());
        assertEquals(McpWorkloadLimiter.LIMIT_RATE, call(limiter, USER, AGENT).limit());
    }

    @Test
    void givenIdleKeys_whenTwiceTheWindowPasses_thenTheBucketsOfIdleKeysAreEvicted() {
        McpWorkloadLimiter limiter = limiter(5, 2);
        Admission held = call(limiter, USER, AGENT);
        assertTrue(held.isAllowed());
        Admission released = call(limiter, USER, OTHER_AGENT);
        assertTrue(released.isAllowed());
        released.permit().release();

        assertEquals(2, limiter.rateBucketCount());
        assertEquals(1, limiter.concurrencyStateCount());

        timeMeter.advance(Duration.ofSeconds(121));
        limiter.evictIdle();

        assertEquals(1, limiter.concurrencyStateCount(), "The tool still has a call in flight");
        held.permit().release();
        timeMeter.advance(Duration.ofSeconds(121));
        limiter.evictIdle();

        assertEquals(0, limiter.rateBucketCount());
        assertEquals(0, limiter.concurrencyStateCount(), "The slot of the finished call is evicted once idle");
    }

    @Test
    void givenActiveKeys_whenTheSweepRuns_thenTheirStateIsKept() {
        McpWorkloadLimiter limiter = limiter(2, 10);
        assertTrue(call(limiter, USER, AGENT).isAllowed());

        timeMeter.advance(Duration.ofSeconds(119));
        limiter.evictIdle();

        assertEquals(1, limiter.rateBucketCount(), "A key idle for less than twice the window is kept");
        assertEquals(1, limiter.concurrencyStateCount());
        assertTrue(call(limiter, USER, AGENT).isAllowed());
        assertTrue(call(limiter, USER, AGENT).isAllowed());
        assertEquals(McpWorkloadLimiter.LIMIT_RATE, call(limiter, USER, AGENT).limit());
    }

    @Test
    void givenEvictionDue_whenTheNextCallComes_thenTheSweepRunsWithoutARequestOfTheIdleKey() {
        McpWorkloadLimiter limiter = limiter(5, 2);
        assertTrue(limiter.tryAcquire(SERVICE, TOOL, USER, AGENT).isAllowed());
        Admission other = limiter.tryAcquire(SERVICE, OTHER_TOOL, OTHER_USER, AGENT);
        assertTrue(other.isAllowed());
        other.permit().release();
        assertEquals(2, limiter.concurrencyStateCount());

        timeMeter.advance(Duration.ofSeconds(121));
        assertTrue(limiter.tryAcquire(SERVICE, TOOL, OTHER_USER, AGENT).isAllowed());

        assertEquals(1, limiter.concurrencyStateCount(), "The idle tool of the previous window is evicted");
        assertEquals(1, limiter.rateBucketCount());
    }

    @Test
    void givenSwitchOff_whenCallsCome_thenNothingIsLimitedAndNoStateIsCreated() {
        McpWorkloadLimiter limiter = new McpWorkloadLimiter(
            new McpLimitsProperties(false, 1, 1), messageService, timeMeter);

        assertFalse(limiter.isEnabled());
        for (int call = 0; call < 5; call++) {
            Admission admission = call(limiter, USER, AGENT);
            assertTrue(admission.isAllowed());
            assertNull(admission.permit());
        }
        assertEquals(0, limiter.rateBucketCount());
        assertEquals(0, limiter.concurrencyStateCount());
        assertEquals(List.of(), logs.list);
    }

    @Test
    void givenSwitchOff_whenMetadataIsConfigured_thenNothingIsStoredAndNoWarningIsLogged() {
        McpWorkloadLimiter limiter = new McpWorkloadLimiter(
            new McpLimitsProperties(false, 1, 1), messageService, timeMeter);

        limiter.configure(SERVICE, metadata(TOOL, callsPerMinute(), "50"));

        assertEquals(0, warnings());
        for (int call = 0; call < 3; call++) {
            assertTrue(call(limiter, USER, AGENT).isAllowed());
        }
        assertEquals(0, limiter.rateBucketCount());
        assertEquals(List.of(), logs.list);
    }

    @Test
    void givenEnabledLimiter_whenAsked_thenItIsEnabled() {
        assertTrue(limiter(1, 1).isEnabled());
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
