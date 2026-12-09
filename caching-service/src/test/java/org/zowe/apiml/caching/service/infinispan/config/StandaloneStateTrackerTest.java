/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.caching.service.infinispan.config;

import org.infinispan.configuration.cache.ConfigurationBuilder;
import org.infinispan.configuration.parsing.ConfigurationBuilderHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;
import org.zowe.apiml.caching.model.KeyValue;
import org.zowe.apiml.message.log.ApimlLogger;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zowe.apiml.caching.service.infinispan.config.InfinispanConfig.CACHE_ZOWE;
import static org.zowe.apiml.caching.service.infinispan.config.StandaloneStateTracker.*;

class StandaloneStateTrackerTest {

    private static final String ALERT = "org.zowe.apiml.cache.standaloneStateJoinedCluster";
    private static final Instant FIRST_CLUSTERED_START_TIME = Instant.parse("2026-12-08T10:00:00Z");

    @TempDir
    Path root;

    private LazyCacheManager cacheManager;
    private final Clock clock = mock(Clock.class);
    private final ApimlLogger apimlLog = mock(ApimlLogger.class);

    @BeforeEach
    void setUp() {
        cacheManager = new LazyCacheManager(new ConfigurationBuilderHolder(), new HashMap<>(Map.of(CACHE_ZOWE, new ConfigurationBuilder())));
        when(clock.instant()).thenReturn(FIRST_CLUSTERED_START_TIME);
    }

    @AfterEach
    void tearDown() {
        cacheManager.stop();
    }

    private StandaloneStateTracker tracker(boolean standalone) {
        var tracker = new StandaloneStateTracker(root, standalone, cacheManager, clock);
        ReflectionTestUtils.setField(tracker, "apimlLog", apimlLog);
        return tracker;
    }

    private void storeSalt(String serviceId, String value) {
        var salt = new KeyValue("salt", value);
        salt.setServiceId(serviceId);
        cacheManager.<String, KeyValue>getCache(CACHE_ZOWE).put(serviceId + "salt", salt);
    }

    private Path marker() {
        return root.resolve(MARKER_FILE);
    }

    private Properties markerContent() throws IOException {
        var properties = new Properties();
        try (Reader reader = Files.newBufferedReader(marker())) {
            properties.load(reader);
        }
        return properties;
    }

    @Nested
    class StandaloneMode {

        @Test
        void givenNoSaltYet_whenStarting_thenMarkerRecordsUnknownSalt() throws IOException {
            tracker(true).onStartup();

            assertEquals(UNKNOWN_SALT, markerContent().getProperty(SALT_FINGERPRINT));
            verifyNoInteractions(apimlLog);
        }

        @Test
        void givenSalt_whenStarting_thenMarkerRecordsSaltFingerprint() throws IOException {
            storeSalt("zaas", "saltX");
            var tracker = tracker(true);

            tracker.onStartup();

            assertEquals(tracker.saltFingerprint().orElseThrow(), markerContent().getProperty(SALT_FINGERPRINT));
        }

        @Test
        void givenSaltCreatedWhileRunning_whenShuttingDown_thenMarkerRecordsSaltFingerprint() throws IOException {
            var tracker = tracker(true);
            tracker.onStartup();
            storeSalt("zaas", "saltX");

            tracker.onShutdown();

            assertEquals(tracker.saltFingerprint().orElseThrow(), markerContent().getProperty(SALT_FINGERPRINT));
        }

        @Test
        void givenNoSalt_whenShuttingDown_thenMarkerRecordsNoSalt() throws IOException {
            var tracker = tracker(true);
            tracker.onStartup();

            tracker.onShutdown();

            assertEquals(NO_SALT, markerContent().getProperty(SALT_FINGERPRINT));
        }

        @Test
        void givenUninitializedCacheManager_whenShuttingDown_thenCacheManagerIsNotStartedAndNoMarkerIsWritten() {
            tracker(true).onShutdown();

            assertFalse(cacheManager.isInitialized());
            assertFalse(Files.exists(marker()));
        }

        @Test
        void givenUnwritableRoot_whenStarting_thenStartupContinues() throws IOException {
            Files.createDirectory(marker());

            assertDoesNotThrow(() -> tracker(true).onStartup());
        }

    }

    @Nested
    class ClusteredMode {

        private void runStandalone(String salt) {
            if (salt != null) {
                storeSalt("zaas", salt);
            }
            var tracker = tracker(true);
            tracker.onStartup();
            tracker.onShutdown();
        }

        @Test
        void givenNoMarker_whenStarting_thenNothingIsReportedAndCacheIsNotTouched() {
            tracker(false).onStartup();

            assertFalse(cacheManager.isInitialized());
            assertFalse(Files.exists(marker()));
            verifyNoInteractions(apimlLog);
        }

        @Test
        void givenStandaloneRunWithoutSalt_whenStarting_thenMarkerIsRemovedWithoutAlert() {
            runStandalone(null);

            tracker(false).onStartup();

            assertFalse(Files.exists(marker()));
            verifyNoInteractions(apimlLog);
        }

        @Test
        void givenClusterKeptStandaloneSalt_whenStarting_thenMarkerIsRemovedWithoutAlert() {
            runStandalone("saltX");

            tracker(false).onStartup();

            assertFalse(Files.exists(marker()));
            verifyNoInteractions(apimlLog);
        }

        @Test
        void givenClusterReplacedStandaloneSalt_whenStarting_thenOperatorIsAlertedAndMarkerIsKept() throws IOException {
            runStandalone("saltX");
            storeSalt("zaas", "saltY");

            tracker(false).onStartup();

            verify(apimlLog).log(ALERT, root.toAbsolutePath(), FIRST_CLUSTERED_START_TIME.plus(ALERT_PERIOD));
            assertEquals(String.valueOf(FIRST_CLUSTERED_START_TIME.toEpochMilli()), markerContent().getProperty(FIRST_CLUSTERED_START));
        }

        @Test
        void givenReplacedSalt_whenRestartingWithinAlertPeriod_thenAlertRepeatsWithOriginalDeadline() {
            runStandalone("saltX");
            storeSalt("zaas", "saltY");
            tracker(false).onStartup();
            when(clock.instant()).thenReturn(FIRST_CLUSTERED_START_TIME.plus(Duration.ofDays(30)));

            tracker(false).onStartup();

            verify(apimlLog, times(2)).log(ALERT, root.toAbsolutePath(), FIRST_CLUSTERED_START_TIME.plus(ALERT_PERIOD));
            assertTrue(Files.exists(marker()));
        }

        @Test
        void givenReplacedSalt_whenRestartingAfterAlertPeriod_thenMarkerIsRemovedWithoutAlert() {
            runStandalone("saltX");
            storeSalt("zaas", "saltY");
            tracker(false).onStartup();
            reset(apimlLog);
            when(clock.instant()).thenReturn(FIRST_CLUSTERED_START_TIME.plus(ALERT_PERIOD).plusSeconds(1));

            tracker(false).onStartup();

            assertFalse(Files.exists(marker()));
            verifyNoInteractions(apimlLog);
        }

        @Test
        void givenStandaloneRunEndedAbruptlyWithUnknownSalt_whenStarting_thenOperatorIsAlerted() {
            tracker(true).onStartup();
            storeSalt("zaas", "saltX");

            tracker(false).onStartup();

            verify(apimlLog).log(ALERT, root.toAbsolutePath(), FIRST_CLUSTERED_START_TIME.plus(ALERT_PERIOD));
        }

        @Test
        void givenSaltsOfSeveralServices_whenOnlyOneIsReplaced_thenOperatorIsAlerted() {
            storeSalt("other", "saltO");
            runStandalone("saltX");
            storeSalt("zaas", "saltY");

            tracker(false).onStartup();

            verify(apimlLog).log(ALERT, root.toAbsolutePath(), FIRST_CLUSTERED_START_TIME.plus(ALERT_PERIOD));
        }

        @Test
        void givenUnreadableMarker_whenStarting_thenStartupContinues() throws IOException {
            Files.createDirectory(marker());

            assertDoesNotThrow(() -> tracker(false).onStartup());
            verifyNoInteractions(apimlLog);
        }

    }

}
