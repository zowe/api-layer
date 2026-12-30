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

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Configuration of the per-tool workload limits of MCP tool calls (decision G1 of #5108): the
 * rate limit of one tool for one user and agent ({@code apiml.mcp.limits.callsPerMinute}) and the
 * cap on the calls of one tool in flight ({@code apiml.mcp.limits.maxConcurrentCalls}), both
 * enforced only when {@code apiml.mcp.limits.enabled} is true.
 */
@Component
public class McpLimitsProperties {

    /**
     * Default of {@code apiml.mcp.limits.enabled}: the workload limits are off.
     */
    public static final boolean DEFAULT_ENABLED = false;

    /**
     * Default of {@code apiml.mcp.limits.callsPerMinute}: calls of one tool per user and agent
     * in a one-minute window.
     */
    public static final int DEFAULT_CALLS_PER_MINUTE = 60;

    /**
     * Default of {@code apiml.mcp.limits.maxConcurrentCalls}: calls of one tool in flight
     * across all callers.
     */
    public static final int DEFAULT_MAX_CONCURRENT_CALLS = 10;

    private final boolean enabled;
    private final int callsPerMinute;
    private final int maxConcurrentCalls;

    public McpLimitsProperties(
        @Value("${apiml.mcp.limits.enabled:false}") boolean enabled,
        @Value("${apiml.mcp.limits.callsPerMinute:60}") int callsPerMinute,
        @Value("${apiml.mcp.limits.maxConcurrentCalls:10}") int maxConcurrentCalls
    ) {
        this.enabled = enabled;
        this.callsPerMinute = positiveOrDefault(callsPerMinute, DEFAULT_CALLS_PER_MINUTE);
        this.maxConcurrentCalls = positiveOrDefault(maxConcurrentCalls, DEFAULT_MAX_CONCURRENT_CALLS);
    }

    /**
     * @return configuration carrying every documented default
     */
    public static McpLimitsProperties defaults() {
        return new McpLimitsProperties(DEFAULT_ENABLED, DEFAULT_CALLS_PER_MINUTE, DEFAULT_MAX_CONCURRENT_CALLS);
    }

    private static int positiveOrDefault(int value, int defaultValue) {
        return (value > 0) ? value : defaultValue;
    }

    /**
     * @return {@code true} when the Gateway limits the workload of the MCP tool calls
     */
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * @return largest number of calls of one tool for one user and agent in a one-minute window
     */
    public int getCallsPerMinute() {
        return callsPerMinute;
    }

    /**
     * @return largest number of calls of one tool in flight across all callers
     */
    public int getMaxConcurrentCalls() {
        return maxConcurrentCalls;
    }

}
