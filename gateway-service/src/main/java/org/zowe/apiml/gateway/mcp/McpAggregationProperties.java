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

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Configuration of the aggregated MCP endpoint of the Gateway ({@code /gateway/api/v1/mcp}) that
 * exposes the MCP-enabled services under one MCP server.
 */
@Component
public class McpAggregationProperties {

    /**
     * Default of {@code apiml.mcp.aggregation.enabled}: the aggregated endpoint is off.
     */
    public static final boolean DEFAULT_ENABLED = false;

    /**
     * Default of {@code apiml.mcp.aggregation.sessionTimeout}: idle timeout of an aggregated session.
     */
    public static final Duration DEFAULT_SESSION_TIMEOUT = Duration.ofMinutes(30);

    /**
     * Default of {@code apiml.mcp.aggregation.maxSessions}: cap on concurrent aggregated sessions.
     */
    public static final int DEFAULT_MAX_SESSIONS = 1000;

    /**
     * Default of {@code apiml.mcp.aggregation.separator}: separates the service ID from the tool
     * name in an aggregated tool name.
     */
    public static final String DEFAULT_SEPARATOR = "__";

    /**
     * Default of {@code apiml.mcp.aggregation.backendTimeout}: timeout of a call to a backend MCP
     * server.
     */
    public static final Duration DEFAULT_BACKEND_TIMEOUT = Duration.ofSeconds(10);

    private final boolean enabled;
    private final Duration sessionTimeout;
    private final int maxSessions;
    private final String separator;
    private final Duration backendTimeout;

    public McpAggregationProperties(
        @Value("${apiml.mcp.aggregation.enabled:false}") boolean enabled,
        @Value("${apiml.mcp.aggregation.sessionTimeout:30m}") Duration sessionTimeout,
        @Value("${apiml.mcp.aggregation.maxSessions:1000}") int maxSessions,
        @Value("${apiml.mcp.aggregation.separator:__}") String separator,
        @Value("${apiml.mcp.aggregation.backendTimeout:10s}") Duration backendTimeout
    ) {
        this.enabled = enabled;
        this.sessionTimeout = positiveOrDefault(sessionTimeout, DEFAULT_SESSION_TIMEOUT);
        this.maxSessions = (maxSessions > 0) ? maxSessions : DEFAULT_MAX_SESSIONS;
        this.separator = StringUtils.isBlank(separator) ? DEFAULT_SEPARATOR : separator;
        this.backendTimeout = positiveOrDefault(backendTimeout, DEFAULT_BACKEND_TIMEOUT);
    }

    /**
     * @return configuration carrying every documented default
     */
    public static McpAggregationProperties defaults() {
        return new McpAggregationProperties(
            DEFAULT_ENABLED, DEFAULT_SESSION_TIMEOUT, DEFAULT_MAX_SESSIONS, DEFAULT_SEPARATOR, DEFAULT_BACKEND_TIMEOUT);
    }

    private static Duration positiveOrDefault(Duration value, Duration defaultValue) {
        return ((value == null) || value.isZero() || value.isNegative()) ? defaultValue : value;
    }

    /**
     * @return {@code true} when the aggregated MCP endpoint is enabled
     */
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * @return idle timeout after which an aggregated session expires
     */
    public Duration getSessionTimeout() {
        return sessionTimeout;
    }

    /**
     * @return largest number of concurrent aggregated sessions, new {@code initialize} requests
     *     over the cap are rejected with HTTP 503
     */
    public int getMaxSessions() {
        return maxSessions;
    }

    /**
     * @return separator between the service ID and the tool name of an aggregated tool
     */
    public String getSeparator() {
        return separator;
    }

    /**
     * @return timeout of a call to a backend MCP server
     */
    public Duration getBackendTimeout() {
        return backendTimeout;
    }

}
