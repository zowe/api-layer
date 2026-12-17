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

import io.github.bucket4j.Bucket;
import io.github.bucket4j.TimeMeter;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.ratelimit.RateLimiter;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory implementation of the {@link RateLimiter} keeping an independent set of caller buckets
 * for every service.
 * <p>
 * Gateway defaults ({@code apiml.gateway.rateLimiterCapacity}, {@code apiml.gateway.rateLimiterTokens},
 * {@code apiml.gateway.rateLimiterRefillDuration}) are never modified. A service can override them
 * through its onboarding metadata - the override is stored for that service only and every setting
 * the metadata omits falls back to the gateway default. Buckets are indexed by the service ID and
 * the resolved caller key, so a caller exhausting the allowance of one service does not affect the
 * allowance of the same caller on any other service.
 */
@Slf4j
@Component
public class InMemoryRateLimiter implements RateLimiter<InMemoryRateLimiter.Config> {

    @Value("${apiml.gateway.rateLimiterCapacity:20}")
    int capacity;

    @Value("${apiml.gateway.rateLimiterTokens:20}")
    int tokens;

    @Value("${apiml.gateway.rateLimiterRefillDuration:1}")
    int refillDuration;

    /**
     * Source of time used by the buckets. Tests replace it to exercise refilling without waiting.
     */
    TimeMeter timeMeter = TimeMeter.SYSTEM_NANOTIME;

    private final Map<String, ServiceRateLimit> serviceRateLimits = new ConcurrentHashMap<>();

    /**
     * @param serviceId ID of the service the request is routed to
     * @param callerId  key resolved for the caller, the same key is reused across services
     * @return whether the request is allowed by the allowance of the service
     */
    @Override
    public Mono<Response> isAllowed(String serviceId, String callerId) {
        ServiceRateLimit serviceRateLimit = serviceRateLimits.computeIfAbsent(serviceId, this::constructServiceRateLimit);
        CallerBucket callerBucket = serviceRateLimit.buckets.computeIfAbsent(
            callerId,
            key -> newCallerBucket(serviceId, key, serviceRateLimit.configuration)
        );

        boolean allowed = callerBucket.consume();
        logBucketState(serviceId, callerId, callerBucket, allowed);

        return Mono.just(new Response(allowed, callerBucket.responseHeaders()));
    }

    /**
     * Resolves the effective configuration of a service and stores it for that service only.
     * <p>
     * A {@code null} or non-positive value means the service does not override the setting and the
     * gateway default is used. Configuring a service with the settings it already has is a no-op, so
     * rebuilding routes with an unchanged configuration neither resets the existing buckets nor
     * touches any other service.
     *
     * @param serviceId      ID of the service the configuration belongs to
     * @param capacity       capacity requested by the service, {@code null} or non-positive to use the default
     * @param tokens         refill token count requested by the service, {@code null} or non-positive to use the default
     * @param refillDuration refill interval in minutes requested by the service, {@code null} or non-positive to use the default
     */
    public void configure(String serviceId, Integer capacity, Integer tokens, Integer refillDuration) {
        RateLimitConfiguration configuration = resolveConfiguration(capacity, tokens, refillDuration);
        serviceRateLimits.compute(serviceId, (id, current) -> {
            if ((current != null) && current.configuration.equals(configuration)) {
                log.debug("Rate limiter of service '{}' keeps its configuration {}", id, configuration);
                return current;
            }
            if (current != null) {
                log.debug("Rate limiter of service '{}' changes its configuration from {} to {}, buckets of the service are recreated",
                    id, current.configuration, configuration);
            } else {
                log.debug("Rate limiter of service '{}' is constructed with configuration {}", id, configuration);
            }
            return new ServiceRateLimit(configuration);
        });
    }

    /**
     * @param serviceId ID of the service
     * @return effective configuration of the service, the gateway defaults for a service without an override
     */
    public RateLimitConfiguration serviceConfiguration(String serviceId) {
        ServiceRateLimit serviceRateLimit = serviceRateLimits.get(serviceId);
        return (serviceRateLimit == null) ? defaultConfiguration() : serviceRateLimit.configuration;
    }

    /**
     * @return configuration every service without its own override uses
     */
    public RateLimitConfiguration defaultConfiguration() {
        return new RateLimitConfiguration(capacity, tokens, refillDuration);
    }

    /**
     * Caller keys are authentication tokens. Only a short, non-reversible fingerprint is logged, so
     * the logs stay usable for troubleshooting without exposing the credentials.
     *
     * @param callerId resolved caller key
     * @return first eight hexadecimal characters of the SHA-256 of the key
     */
    public static String callerFingerprint(String callerId) {
        if ((callerId == null) || callerId.isEmpty()) {
            return "-";
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(callerId.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 8);
        } catch (NoSuchAlgorithmException e) {
            return "-";
        }
    }

    private RateLimitConfiguration resolveConfiguration(Integer capacity, Integer tokens, Integer refillDuration) {
        RateLimitConfiguration defaults = defaultConfiguration();
        return new RateLimitConfiguration(
            resolveValue(capacity, defaults.capacity()),
            resolveValue(tokens, defaults.tokens()),
            resolveValue(refillDuration, defaults.refillDuration())
        );
    }

    private int resolveValue(Integer requested, int defaultValue) {
        return ((requested == null) || (requested <= 0)) ? defaultValue : requested;
    }

    private ServiceRateLimit constructServiceRateLimit(String serviceId) {
        RateLimitConfiguration configuration = defaultConfiguration();
        log.debug("Rate limiter of service '{}' is constructed with the gateway defaults {}", serviceId, configuration);
        return new ServiceRateLimit(configuration);
    }

    private CallerBucket newCallerBucket(String serviceId, String callerId, RateLimitConfiguration configuration) {
        Bucket bucket = Bucket.builder()
            .addLimit(configuration.bandwidth())
            .withCustomTimePrecision(timeMeter)
            .build();
        log.debug("Rate limiter of service '{}' created a bucket for caller '{}' with configuration {}",
            serviceId, callerFingerprint(callerId), configuration);
        return new CallerBucket(bucket);
    }

    private void logBucketState(String serviceId, String callerId, CallerBucket callerBucket, boolean allowed) {
        if (!allowed && !callerBucket.exhausted) {
            callerBucket.exhausted = true;
            log.debug("Rate limiter of service '{}' exhausted the bucket of caller '{}', the next request is rejected",
                serviceId, callerFingerprint(callerId));
        } else if (allowed && callerBucket.exhausted) {
            callerBucket.exhausted = false;
            log.debug("Rate limiter of service '{}' renewed the bucket of caller '{}', {} request(s) available",
                serviceId, callerFingerprint(callerId), callerBucket.remaining());
        }
    }

    @Override
    public Map<String, Config> getConfig() {
        Map<String, Config> configMap = new ConcurrentHashMap<>();
        configMap.put("default", newConfig());
        return configMap;
    }

    @Override
    public Class<Config> getConfigClass() {
        return Config.class;
    }

    @Override
    public Config newConfig() {
        Config config = new Config();
        config.setCapacity(capacity);
        config.setTokens(tokens);
        config.setRefillDuration(refillDuration);
        return config;
    }

    private static final class ServiceRateLimit {

        private final RateLimitConfiguration configuration;
        private final Map<String, CallerBucket> buckets = new ConcurrentHashMap<>();

        private ServiceRateLimit(RateLimitConfiguration configuration) {
            this.configuration = configuration;
        }

    }

    private static final class CallerBucket {

        private final Bucket bucket;
        private volatile boolean exhausted;

        private CallerBucket(Bucket bucket) {
            this.bucket = bucket;
        }

        private boolean consume() {
            return bucket.tryConsume(1);
        }

        private long remaining() {
            return bucket.getAvailableTokens();
        }

        private Map<String, String> responseHeaders() {
            Map<String, String> headers = new ConcurrentHashMap<>();
            headers.put("X-RateLimit-Remaining", String.valueOf(remaining()));
            return headers;
        }

    }

    @Setter
    @Getter
    public static class Config {
        private int capacity;
        private int tokens;
        private int refillDuration;
    }

}
