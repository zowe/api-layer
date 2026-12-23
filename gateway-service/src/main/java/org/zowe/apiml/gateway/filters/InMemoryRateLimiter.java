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
 * <p>
 * A request without a resolved identity is counted in a per-client-IP bucket of the service (using
 * the service settings) and in one aggregate bucket of the service shared by all unauthenticated
 * requests routed to that service (using {@code apiml.gateway.rateLimiterAnonymousCapacity},
 * {@code apiml.gateway.rateLimiterAnonymousTokens} and
 * {@code apiml.gateway.rateLimiterAnonymousRefillDuration}). The aggregate allowance is sized
 * larger than a single client's allowance by default, so one client cannot consume the whole
 * budget and the per-IP allowance still bounds it. The aggregate bucket is kept per service, so
 * unauthenticated traffic to one service cannot exhaust the allowance of another service.
 * <p>
 * Caller buckets (per user ID and per client IP) are never evicted, see
 * <a href="https://github.com/zowe/api-layer/issues/5113">#5113</a>.
 */
@Slf4j
@Component
public class InMemoryRateLimiter implements RateLimiter<InMemoryRateLimiter.Config> {

    static final int DEFAULT_ANONYMOUS_CAPACITY = 100;
    static final int DEFAULT_ANONYMOUS_TOKENS = 100;
    static final int DEFAULT_ANONYMOUS_REFILL_DURATION = 1;

    @Value("${apiml.gateway.rateLimiterCapacity:20}")
    int capacity;

    @Value("${apiml.gateway.rateLimiterTokens:20}")
    int tokens;

    @Value("${apiml.gateway.rateLimiterRefillDuration:1}")
    int refillDuration;

    @Value("${apiml.gateway.rateLimiterAnonymousCapacity:" + DEFAULT_ANONYMOUS_CAPACITY + "}")
    int anonymousCapacity = DEFAULT_ANONYMOUS_CAPACITY;

    @Value("${apiml.gateway.rateLimiterAnonymousTokens:" + DEFAULT_ANONYMOUS_TOKENS + "}")
    int anonymousTokens = DEFAULT_ANONYMOUS_TOKENS;

    @Value("${apiml.gateway.rateLimiterAnonymousRefillDuration:" + DEFAULT_ANONYMOUS_REFILL_DURATION + "}")
    int anonymousRefillDuration = DEFAULT_ANONYMOUS_REFILL_DURATION;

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
     * Applies the policy for a request without a resolved identity: the request is counted in a
     * bucket of its client IP, scoped to the service and using the effective service settings, and
     * in the aggregate bucket of the service shared by all unauthenticated requests routed to it.
     * The request is allowed only when both buckets have a token left; the per-IP bucket is consumed
     * first, so a request rejected by the per-IP allowance does not drain the aggregate allowance
     * and a client that keeps flooding keeps consuming its own bucket. A request rejected by the
     * aggregate allowance gets its per-IP token back.
     *
     * @param serviceId ID of the service the request is routed to
     * @param callerId  key resolved for the client IP of the unauthenticated request
     * @return whether the request is allowed by both unauthenticated buckets
     */
    public Mono<Response> isAllowedAnonymous(String serviceId, String callerId) {
        ServiceRateLimit serviceRateLimit = serviceRateLimits.computeIfAbsent(serviceId, this::constructServiceRateLimit);
        CallerBucket clientBucket = serviceRateLimit.buckets.computeIfAbsent(
            callerId,
            key -> newCallerBucket(serviceId, key, serviceRateLimit.configuration)
        );

        boolean clientAllowed = clientBucket.consume();
        logBucketState(serviceId, callerId, clientBucket, clientAllowed);
        if (!clientAllowed) {
            return Mono.just(new Response(false, clientBucket.responseHeaders()));
        }

        CallerBucket aggregateBucket = serviceRateLimit.anonymousAggregate;
        boolean aggregateAllowed = aggregateBucket.consume();
        logAggregateBucketState(serviceId, aggregateBucket, aggregateAllowed);
        if (!aggregateAllowed) {
            // the request is not admitted, so it must not cost the client its own allowance: otherwise
            // traffic that keeps the aggregate exhausted also drains the per-IP buckets of the other
            // clients, which stay rejected after the aggregate refills
            clientBucket.refund();
            return Mono.just(new AggregateRejection(aggregateBucket.responseHeaders()));
        }

        return Mono.just(new Response(true, clientBucket.responseHeaders()));
    }

    static final class AggregateRejection extends Response {
        private AggregateRejection(Map<String, String> headers) {
            super(false, headers);
        }
    }

    /**
     * A non-positive value of a setting is not a valid bucket configuration, so the default of
     * the setting is used instead - the same rule the service settings follow.
     *
     * @return configuration of the aggregate unauthenticated bucket
     */
    public RateLimitConfiguration anonymousConfiguration() {
        return new RateLimitConfiguration(
            resolveValue(anonymousCapacity, DEFAULT_ANONYMOUS_CAPACITY),
            resolveValue(anonymousTokens, DEFAULT_ANONYMOUS_TOKENS),
            resolveValue(anonymousRefillDuration, DEFAULT_ANONYMOUS_REFILL_DURATION)
        );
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
            return newServiceRateLimit(id, configuration);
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
     * Caller keys carry the validated user ID or the client address. Only a short, non-reversible
     * fingerprint is logged, so the logs stay usable for troubleshooting without exposing either.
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
        return newServiceRateLimit(serviceId, configuration);
    }

    private ServiceRateLimit newServiceRateLimit(String serviceId, RateLimitConfiguration configuration) {
        RateLimitConfiguration anonymous = anonymousConfiguration();
        Bucket bucket = Bucket.builder()
            .addLimit(anonymous.bandwidth())
            .withCustomTimePrecision(timeMeter)
            .build();
        log.debug("Rate limiter of service '{}' created the unauthenticated aggregate bucket with configuration {}",
            serviceId, anonymous);
        return new ServiceRateLimit(configuration, new CallerBucket(bucket));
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

    private void logAggregateBucketState(String serviceId, CallerBucket callerBucket, boolean allowed) {
        if (!allowed && !callerBucket.exhausted) {
            callerBucket.exhausted = true;
            log.debug("Rate limiter of service '{}' exhausted the unauthenticated aggregate bucket, the next unauthenticated request is rejected", serviceId);
        } else if (allowed && callerBucket.exhausted) {
            callerBucket.exhausted = false;
            log.debug("Rate limiter of service '{}' renewed the unauthenticated aggregate bucket, {} request(s) available", serviceId, callerBucket.remaining());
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
        private final CallerBucket anonymousAggregate;
        /**
         * Buckets of the callers of the service, by caller key (validated user ID or client IP). The
         * buckets are never evicted: the map grows with the number of distinct callers that reach
         * the service and is released only when the configuration of the service changes or the
         * Gateway restarts. Eviction of idle buckets is tracked in
         * <a href="https://github.com/zowe/api-layer/issues/5113">#5113</a>.
         */
        private final Map<String, CallerBucket> buckets = new ConcurrentHashMap<>();

        private ServiceRateLimit(RateLimitConfiguration configuration, CallerBucket anonymousAggregate) {
            this.configuration = configuration;
            this.anonymousAggregate = anonymousAggregate;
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

        private void refund() {
            bucket.addTokens(1);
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
