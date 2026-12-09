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

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.zowe.apiml.cache.PATRevocationStore;
import org.zowe.apiml.caching.model.KeyValue;
import org.zowe.apiml.message.log.ApimlLogger;
import org.zowe.apiml.product.logging.annotations.InjectApimlLogger;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;

import static org.zowe.apiml.caching.service.infinispan.config.InfinispanConfig.CACHE_ZOWE;

/**
 * Revocation records are keyed by hashes salted with a value held in the same store. When an instance that ran
 * with standalone Infinispan joins a running cluster, state transfer replaces its salt with the cluster's one,
 * so the revocations it recorded while standalone stop matching any token on every instance. This tracker
 * remembers the salt used in standalone mode and, on clustered starts, alerts the operator for as long as such
 * revocations could still govern a valid personal access token.
 */
@Slf4j
@RequiredArgsConstructor
public class StandaloneStateTracker {

    static final String MARKER_FILE = "standalone-mode.marker";
    static final String SALT_FINGERPRINT = "saltFingerprint";
    static final String FIRST_CLUSTERED_START = "firstClusteredStart";
    static final String NO_SALT = "none";
    static final String UNKNOWN_SALT = "unknown";
    static final Duration ALERT_PERIOD = Duration.ofDays(PATRevocationStore.RULE_RETENTION_DAYS);

    private final Path root;
    private final boolean standalone;
    private final LazyCacheManager cacheManager;
    private final Clock clock;

    @InjectApimlLogger
    private final ApimlLogger apimlLog = ApimlLogger.empty();

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        try {
            if (standalone) {
                recordStandaloneSalt(saltFingerprint().orElse(UNKNOWN_SALT));
            } else if (Files.exists(marker())) {
                checkClusteredStart();
            }
        } catch (IOException | RuntimeException e) {
            log.warn("Cannot verify personal access token revocations recorded in standalone Infinispan mode under {}", root, e);
        }
    }

    public void onShutdown() {
        if (!standalone || !cacheManager.isInitialized()) {
            return;
        }
        try {
            recordStandaloneSalt(saltFingerprint().orElse(NO_SALT));
        } catch (IOException | RuntimeException e) {
            log.warn("Cannot record the standalone Infinispan salt under {}", root, e);
        }
    }

    private void recordStandaloneSalt(String fingerprint) throws IOException {
        var properties = new Properties();
        properties.setProperty(SALT_FINGERPRINT, fingerprint);
        Files.createDirectories(root);
        writeMarker(properties);
    }

    private void writeMarker(Properties properties) throws IOException {
        try (Writer writer = Files.newBufferedWriter(marker(), StandardCharsets.UTF_8)) {
            properties.store(writer, null);
        }
    }

    private void checkClusteredStart() throws IOException {
        var properties = new Properties();
        try (Reader reader = Files.newBufferedReader(marker(), StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        String standaloneSalt = properties.getProperty(SALT_FINGERPRINT, UNKNOWN_SALT);
        if (NO_SALT.equals(standaloneSalt)) {
            log.debug("No personal access token salt existed in standalone mode, no revocations can be affected");
            Files.delete(marker());
            return;
        }
        if (saltFingerprint().filter(standaloneSalt::equals).isPresent()) {
            log.debug("The cluster kept the standalone personal access token salt, revocations remain enforced");
            Files.delete(marker());
            return;
        }

        Instant now = clock.instant();
        Instant firstClusteredStart = Optional.ofNullable(properties.getProperty(FIRST_CLUSTERED_START))
            .map(Long::parseLong)
            .map(Instant::ofEpochMilli)
            .orElse(now);
        Instant alertUntil = firstClusteredStart.plus(ALERT_PERIOD);
        if (now.isAfter(alertUntil)) {
            log.info("Personal access token revocations recorded in standalone Infinispan mode have expired, the alert is no longer needed");
            Files.delete(marker());
            return;
        }

        if (!properties.containsKey(FIRST_CLUSTERED_START)) {
            properties.setProperty(FIRST_CLUSTERED_START, String.valueOf(firstClusteredStart.toEpochMilli()));
            writeMarker(properties);
        }
        apimlLog.log("org.zowe.apiml.cache.standaloneStateJoinedCluster", root.toAbsolutePath(), alertUntil);
    }

    /**
     * The salt is stored by ZAAS under a service ID the caching service does not know, so all salt entries count.
     */
    Optional<String> saltFingerprint() {
        Map<String, KeyValue> cache = cacheManager.getCache(CACHE_ZOWE);
        var salts = cache.values().stream()
            .filter(keyValue -> PATRevocationStore.SALT_KEY.equals(keyValue.getKey()))
            .map(keyValue -> keyValue.getServiceId() + '\0' + keyValue.getValue())
            .sorted()
            .toList();
        if (salts.isEmpty()) {
            return Optional.empty();
        }
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            salts.forEach(salt -> {
                digest.update(salt.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) '\n');
            });
            return Optional.of(HexFormat.of().formatHex(digest.digest()));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private Path marker() {
        return root.resolve(MARKER_FILE);
    }

}
