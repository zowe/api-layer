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

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.TimeMeter;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.zowe.apiml.mcp.McpServiceMetadata;
import org.zowe.apiml.message.core.MessageService;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Per-tool workload limits of the MCP tool calls (decision G1 of #5108): one shared component
 * used by the route filter of the MCP-enabled services and by the execution of the tools
 * generated from OpenAPI documents.
 * <p>
 * Rate: a token bucket per (service, tool, user, agent), full at {@code apiml.mcp.limits.callsPerMinute}
 * at the start of every one-minute window. A missing user or agent id is the {@value #MISSING_ID}
 * key, never a skipped limit.
 * <p>
 * Concurrency: a number of slots per (service, tool) across all callers, at most
 * {@code apiml.mcp.limits.maxConcurrentCalls}. A slot is held for the whole call and is released
 * through the {@link Permit} of the {@link Admission}: the caller releases it when the response
 * completes, errors or is cancelled ({@code doFinally}), so a Server-Sent Events stream holds the
 * slot until the stream ends.
 * <p>
 * A rejected call consumes neither a token nor a slot. The state of keys idle for twice the rate
 * window is swept, so an idle caller cannot grow the memory of the Gateway without bound.
 * <p>
 * Service owners may only lower the limits per tool through the metadata
 * {@code apiml.mcp.limits.tools.<tool>.callsPerMinute} and
 * {@code apiml.mcp.limits.tools.<tool>.maxConcurrentCalls}; a value above the Gateway limit or
 * not a positive integer is ignored with one WARN per service.
 * <p>
 * The counters are kept per Gateway instance; they are not shared between the instances of a
 * high-availability setup.
 */
@Component
@Slf4j
public class McpWorkloadLimiter {

    /**
     * Name of the rate limit reported when a token bucket is exhausted.
     */
    public static final String LIMIT_RATE = "rate";

    /**
     * Name of the concurrency limit reported when no slot is free.
     */
    public static final String LIMIT_CONCURRENCY = "concurrency";

    /**
     * Key of a caller whose user or agent id is not known. The key is never skipped.
     */
    public static final String MISSING_ID = "-";

    /**
     * Message key of the INFO audit line logged for a call rejected by a limit.
     */
    public static final String LIMIT_EXCEEDED_KEY = "org.zowe.apiml.gateway.mcp.limitExceeded";

    /**
     * Message key of the WARN logged for a metadata limit that is ignored.
     */
    public static final String LIMIT_IGNORED_KEY = "org.zowe.apiml.gateway.mcp.limitIgnored";

    /**
     * Length of the rate window: the bucket of a caller is full at the start of every window.
     */
    public static final Duration RATE_WINDOW = Duration.ofMinutes(1);

    /**
     * A key is idle after twice the rate window and is then swept.
     */
    public static final Duration IDLE_TIMEOUT = RATE_WINDOW.multipliedBy(2);

    private static final long NANOS_PER_SECOND = Duration.ofSeconds(1).toNanos();
    private static final long RETRY_AFTER_CONCURRENCY_SECONDS = 1L;

    private final McpLimitsProperties properties;
    private final MessageService messageService;
    private final TimeMeter timeMeter;

    private final Map<RateKey, RateBucket> rateBuckets = new ConcurrentHashMap<>();
    private final Map<ToolKey, ConcurrencyState> concurrencyStates = new ConcurrentHashMap<>();
    private final Map<String, ServiceLimits> serviceLimits = new ConcurrentHashMap<>();
    private final Set<String> warnedServices = ConcurrentHashMap.newKeySet();

    private volatile long lastSweepNanos;
    private volatile boolean swept;

    @Autowired
    public McpWorkloadLimiter(McpLimitsProperties properties, MessageService messageService) {
        this(properties, messageService, TimeMeter.SYSTEM_NANOTIME);
    }

    /**
     * @param properties     configuration of the limits
     * @param messageService message service of the Gateway
     * @param timeMeter      source of time of the buckets, tests replace it to refill without waiting
     */
    public McpWorkloadLimiter(McpLimitsProperties properties, MessageService messageService, TimeMeter timeMeter) {
        this.properties = properties;
        this.messageService = messageService;
        this.timeMeter = timeMeter;
    }

    /**
     * @return {@code true} when the Gateway limits the workload of the MCP tool calls
     */
    public boolean isEnabled() {
        return properties.isEnabled();
    }

    /**
     * Reads the per-tool limits a service announces in its metadata and stores them for the
     * service. A value above the Gateway limit or not a positive integer is ignored; a warning
     * is logged once per service.
     *
     * @param serviceId ID of the service
     * @param metadata  metadata of the service instance, may be {@code null}
     */
    public void configure(String serviceId, Map<String, String> metadata) {
        if (!properties.isEnabled() || StringUtils.isBlank(serviceId) || (metadata == null)) {
            return;
        }
        Map<String, ToolLimits> tools = new HashMap<>();
        IgnoredLimit ignored = null;
        for (Map.Entry<String, String> entry : metadata.entrySet()) {
            IgnoredLimit rejected = applyEntry(entry, tools);
            if ((ignored == null) && (rejected != null)) {
                ignored = rejected;
            }
        }
        if ((ignored != null) && warnedServices.add(serviceId)) {
            log.warn(messageService.createMessage(LIMIT_IGNORED_KEY, ignored.property(), ignored.tool(), serviceId,
                ignored.reason()).mapToLogMessage());
        }
        if (tools.isEmpty()) {
            serviceLimits.remove(serviceId);
        } else {
            serviceLimits.put(serviceId, new ServiceLimits(tools));
        }
    }

    /**
     * Applies one metadata entry of a service when it is a valid per-tool limit the service may
     * lower.
     *
     * @return the ignored limit of the entry, {@code null} when the entry is not a per-tool limit
     *     or was applied
     */
    private IgnoredLimit applyEntry(Map.Entry<String, String> entry, Map<String, ToolLimits> tools) {
        String key = entry.getKey();
        if ((key == null) || !key.startsWith(McpServiceMetadata.MCP_LIMITS_TOOLS_PREFIX)) {
            return null;
        }
        String rest = key.substring(McpServiceMetadata.MCP_LIMITS_TOOLS_PREFIX.length());
        int separator = rest.lastIndexOf('.');
        if (separator <= 0) {
            return null;
        }
        String tool = rest.substring(0, separator);
        String property = rest.substring(separator + 1);
        int gatewayLimit = gatewayLimit(property);
        if (gatewayLimit <= 0) {
            return null;
        }
        Integer value = parsePositive(entry.getValue());
        if (value == null) {
            return new IgnoredLimit(property, tool,
                "the value '" + StringUtils.defaultString(entry.getValue()) + "' is not a positive integer");
        }
        if (value > gatewayLimit) {
            return new IgnoredLimit(property, tool, "the value " + value + " is above the Gateway limit " + gatewayLimit);
        }
        ToolLimits limits = tools.computeIfAbsent(tool, name -> new ToolLimits());
        if (McpServiceMetadata.MCP_LIMITS_CALLS_PER_MINUTE.equals(property)) {
            limits.callsPerMinute = value;
        } else {
            limits.maxConcurrentCalls = value;
        }
        return null;
    }

    /**
     * Admits or rejects one {@code tools/call} of a tool of a service.
     *
     * @param serviceId ID of the service the tool belongs to
     * @param tool      name of the tool as the service lists it
     * @param userId    mapped z/OS user id of the caller, {@code null} or blank when unknown
     * @param agentId   agent id of the caller, {@code null} or blank when unknown
     * @return admission of the call; an admitted call carries the {@link Permit} to release when
     *     the call ends
     */
    public Admission tryAcquire(String serviceId, String tool, String userId, String agentId) {
        if (!properties.isEnabled() || StringUtils.isBlank(serviceId) || StringUtils.isBlank(tool)) {
            return Admission.allowed(null);
        }
        long now = timeMeter.currentTimeNanos();
        sweepIfDue(now);

        ToolKey toolKey = new ToolKey(serviceId, tool);
        ConcurrencyState state = admit(toolKey, maxConcurrentCalls(serviceId, tool), now);
        if (state == null) {
            return Admission.rejected(LIMIT_CONCURRENCY, RETRY_AFTER_CONCURRENCY_SECONDS);
        }

        RateKey rateKey = new RateKey(serviceId, tool, keyPart(userId), keyPart(agentId));
        RateBucket rateBucket = rateBuckets.compute(rateKey, (key, current) -> {
            int limit = callsPerMinute(key.serviceId(), key.tool());
            if ((current != null) && (current.limit == limit)) {
                current.lastUsedNanos = now;
                return current;
            }
            return new RateBucket(newBucket(limit), limit, now);
        });
        ConsumptionProbe probe = rateBucket.bucket.tryConsumeAndReturnRemaining(1);
        if (!probe.isConsumed()) {
            state.release(timeMeter.currentTimeNanos());
            return Admission.rejected(LIMIT_RATE, retryAfterSeconds(probe.getNanosToWaitForRefill()));
        }
        return Admission.allowed(new Permit(state));
    }

    /**
     * Reads the metadata of a service the way {@link #configure(String, Map)} does and then
     * admits or rejects one {@code tools/call} of the service. Used where the metadata is at
     * hand only with the call itself (the tools generated from OpenAPI documents).
     *
     * @param serviceId ID of the service the tool belongs to
     * @param tool      name of the tool as the service lists it
     * @param userId    mapped z/OS user id of the caller, {@code null} or blank when unknown
     * @param agentId   agent id of the caller, {@code null} or blank when unknown
     * @param metadata  metadata of the service instance, may be {@code null}
     * @return admission of the call
     */
    public Admission tryAcquire(
        String serviceId,
        String tool,
        String userId,
        String agentId,
        Map<String, String> metadata
    ) {
        configure(serviceId, metadata);
        return tryAcquire(serviceId, tool, userId, agentId);
    }

    /**
     * Removes the state of the keys idle for at least {@value #IDLE_TIMEOUT} seconds. Called by
     * every admission once per rate window; tests may call it directly.
     */
    void evictIdle() {
        long now = timeMeter.currentTimeNanos();
        long idleNanos = IDLE_TIMEOUT.toNanos();
        // computeIfPresent keeps the sweep atomic with the compute of tryAcquire, so a call that
        // starts while the sweep runs never holds a slot of a state that was just removed
        rateBuckets.keySet().forEach(key -> rateBuckets.computeIfPresent(key, (k, bucket) ->
            ((now - bucket.lastUsedNanos) >= idleNanos) ? null : bucket));
        concurrencyStates.keySet().forEach(key -> concurrencyStates.computeIfPresent(key, (k, state) ->
            ((state.inFlight.get() == 0) && ((now - state.lastUsedNanos) >= idleNanos)) ? null : state));
    }

    /**
     * @return number of rate buckets currently held
     */
    int rateBucketCount() {
        return rateBuckets.size();
    }

    /**
     * @return number of (service, tool) concurrency states currently held
     */
    int concurrencyStateCount() {
        return concurrencyStates.size();
    }

    private void sweepIfDue(long now) {
        if (swept && ((now - lastSweepNanos) < RATE_WINDOW.toNanos())) {
            return;
        }
        lastSweepNanos = now;
        swept = true;
        evictIdle();
    }

    /**
     * Reserves one concurrency slot of the tool atomically with the map update, so the sweep of
     * the idle keys cannot remove a state that is being taken.
     *
     * @return state holding the reserved slot, {@code null} when no slot is free
     */
    private ConcurrencyState admit(ToolKey key, int limit, long now) {
        ConcurrencyState[] admitted = new ConcurrencyState[1];
        concurrencyStates.compute(key, (toolKey, current) -> {
            ConcurrencyState state = (current == null) ? new ConcurrencyState() : current;
            if (state.tryAcquire(limit, now)) {
                admitted[0] = state;
            }
            return state;
        });
        return admitted[0];
    }

    private Bucket newBucket(int callsPerMinute) {
        return Bucket.builder()
            .addLimit(Bandwidth.builder()
                .capacity(callsPerMinute)
                .refillIntervally(callsPerMinute, RATE_WINDOW)
                .build())
            .withCustomTimePrecision(timeMeter)
            .build();
    }

    private int gatewayLimit(String property) {
        if (McpServiceMetadata.MCP_LIMITS_CALLS_PER_MINUTE.equals(property)) {
            return properties.getCallsPerMinute();
        }
        if (McpServiceMetadata.MCP_LIMITS_MAX_CONCURRENT_CALLS.equals(property)) {
            return properties.getMaxConcurrentCalls();
        }
        return -1;
    }

    private int callsPerMinute(String serviceId, String tool) {
        ToolLimits limits = toolLimits(serviceId, tool);
        return ((limits != null) && (limits.callsPerMinute != null))
            ? limits.callsPerMinute : properties.getCallsPerMinute();
    }

    private int maxConcurrentCalls(String serviceId, String tool) {
        ToolLimits limits = toolLimits(serviceId, tool);
        return ((limits != null) && (limits.maxConcurrentCalls != null))
            ? limits.maxConcurrentCalls : properties.getMaxConcurrentCalls();
    }

    private ToolLimits toolLimits(String serviceId, String tool) {
        ServiceLimits limits = serviceLimits.get(serviceId);
        return (limits == null) ? null : limits.tools.get(tool);
    }

    private static String keyPart(String value) {
        return StringUtils.isBlank(value) ? MISSING_ID : value;
    }

    private static Integer parsePositive(String raw) {
        if (StringUtils.isBlank(raw)) {
            return null;
        }
        try {
            int value = Integer.parseInt(raw.trim());
            return (value > 0) ? value : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static long retryAfterSeconds(long nanosToWaitForRefill) {
        if (nanosToWaitForRefill <= 0) {
            return 1L;
        }
        long seconds = (nanosToWaitForRefill + NANOS_PER_SECOND - 1) / NANOS_PER_SECOND;
        return Math.min(Math.max(seconds, 1L), RATE_WINDOW.toSeconds());
    }

    /**
     * Outcome of an attempt to run a tool call.
     *
     * @param allowed           whether the call may proceed
     * @param limit             {@value #LIMIT_RATE} or {@value #LIMIT_CONCURRENCY} when the call
     *                          was rejected, {@code null} when it was admitted
     * @param retryAfterSeconds value of the {@code Retry-After} header of a rejection
     * @param permit            handle releasing the concurrency slot of an admitted call,
     *                          {@code null} when the limits are off
     */
    public record Admission(boolean allowed, String limit, long retryAfterSeconds, Permit permit) {

        /**
         * @return {@code true} when the call may proceed
         */
        public boolean isAllowed() {
            return allowed;
        }

        /**
         * @param permit handle releasing the concurrency slot, may be {@code null}
         * @return admission of a call that may proceed
         */
        static Admission allowed(Permit permit) {
            return new Admission(true, null, 0L, permit);
        }

        /**
         * @param limit             limit that rejected the call
         * @param retryAfterSeconds value of the {@code Retry-After} header
         * @return admission of a rejected call
         */
        static Admission rejected(String limit, long retryAfterSeconds) {
            return new Admission(false, limit, retryAfterSeconds, null);
        }

    }

    /**
     * Handle of an admitted call: releases its concurrency slot, and only once, so that a
     * response completed and cancelled at the same time cannot release the slot twice.
     */
    public final class Permit {

        private final ConcurrencyState state;
        private final AtomicBoolean released = new AtomicBoolean();

        private Permit(ConcurrencyState state) {
            this.state = state;
        }

        /**
         * Releases the concurrency slot of the call. Calling it more than once has no effect.
         */
        public void release() {
            if (released.compareAndSet(false, true)) {
                state.release(timeMeter.currentTimeNanos());
            }
        }

    }

    private record RateKey(String serviceId, String tool, String userId, String agentId) {
    }

    private record ToolKey(String serviceId, String tool) {
    }

    private record IgnoredLimit(String property, String tool, String reason) {
    }

    private static final class ServiceLimits {

        private final Map<String, ToolLimits> tools;

        private ServiceLimits(Map<String, ToolLimits> tools) {
            this.tools = Map.copyOf(tools);
        }

    }

    private static final class ToolLimits {

        private Integer callsPerMinute;
        private Integer maxConcurrentCalls;

    }

    private static final class RateBucket {

        private final Bucket bucket;
        private final int limit;
        private volatile long lastUsedNanos;

        private RateBucket(Bucket bucket, int limit, long lastUsedNanos) {
            this.bucket = bucket;
            this.limit = limit;
            this.lastUsedNanos = lastUsedNanos;
        }

    }

    private static final class ConcurrencyState {

        private final AtomicInteger inFlight = new AtomicInteger();
        private volatile long lastUsedNanos;

        private boolean tryAcquire(int limit, long now) {
            while (true) {
                int current = inFlight.get();
                if (current >= limit) {
                    return false;
                }
                if (inFlight.compareAndSet(current, current + 1)) {
                    lastUsedNanos = now;
                    return true;
                }
            }
        }

        private void release(long now) {
            inFlight.updateAndGet(current -> Math.max(0, current - 1));
            lastUsedNanos = now;
        }

    }

}
