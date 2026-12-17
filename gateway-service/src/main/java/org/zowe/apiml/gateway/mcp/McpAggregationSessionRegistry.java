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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory registry of the sessions of the aggregated MCP endpoint. Single Gateway instance
 * only: a session created by one instance is unknown to another one.
 * <p>
 * A session is bound to the principal that created it and expires after
 * {@code apiml.mcp.aggregation.sessionTimeout} of inactivity; expired sessions are removed
 * lazily. At most {@code apiml.mcp.aggregation.maxSessions} live sessions are kept, a new
 * session over the cap is refused.
 */
@Component
public class McpAggregationSessionRegistry {

    private final Map<String, McpAggregationSession> sessions = new ConcurrentHashMap<>();
    private final McpAggregationProperties properties;
    private final Clock clock;

    /**
     * Creates the registry with the system UTC clock.
     *
     * @param properties aggregation configuration
     */
    @Autowired
    public McpAggregationSessionRegistry(McpAggregationProperties properties) {
        this(properties, Clock.systemUTC());
    }

    /**
     * Creates the registry with the given clock. The Gateway has no clock bean (the modulith
     * already defines one for OIDC tokens), so the clock is an implementation detail of the
     * registry passed in directly.
     *
     * @param properties aggregation configuration
     * @param clock      clock whose instant decides about session expiry
     */
    McpAggregationSessionRegistry(McpAggregationProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * Creates a session for the given principal unless the cap of live sessions is reached.
     *
     * @param principal name of the authenticated principal of the request
     * @return the created session, empty when the principal is blank or the cap is reached
     */
    public Optional<McpAggregationSession> create(String principal) {
        if (StringUtils.isBlank(principal)) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        evictExpired(now);
        if (sessions.size() >= properties.getMaxSessions()) {
            return Optional.empty();
        }
        McpAggregationSession session = new McpAggregationSession(UUID.randomUUID().toString(), principal, now);
        sessions.put(session.id(), session);
        return Optional.of(session);
    }

    /**
     * Looks up a live session bound to the given principal and marks it as used.
     *
     * @param sessionId value of the {@code Mcp-Session-Id} header, may be {@code null}
     * @param principal name of the authenticated principal of the request, may be {@code null}
     * @return the session, or {@code null} when the id is missing, unknown, expired or the
     *     session belongs to another principal
     */
    public McpAggregationSession find(String sessionId, String principal) {
        if (StringUtils.isBlank(sessionId) || StringUtils.isBlank(principal)) {
            return null;
        }
        Instant now = clock.instant();
        McpAggregationSession session = sessions.get(sessionId);
        if (session == null) {
            return null;
        }
        if (session.isExpired(now, properties.getSessionTimeout())) {
            sessions.remove(sessionId, session);
            return null;
        }
        if (!session.principal().equals(principal)) {
            return null;
        }
        session.touch(now);
        return session;
    }

    /**
     * Ends a live session bound to the given principal. A session of another principal is left
     * untouched.
     *
     * @param sessionId value of the {@code Mcp-Session-Id} header, may be {@code null}
     * @param principal name of the authenticated principal of the request, may be {@code null}
     * @return {@code true} when the session existed and was removed
     */
    public boolean remove(String sessionId, String principal) {
        McpAggregationSession session = find(sessionId, principal);
        if (session == null) {
            return false;
        }
        return sessions.remove(session.id(), session);
    }

    /**
     * @return number of sessions currently held in memory, including not yet evicted expired ones
     */
    int size() {
        return sessions.size();
    }

    private void evictExpired(Instant now) {
        for (McpAggregationSession session : sessions.values()) {
            if (session.isExpired(now, properties.getSessionTimeout())) {
                sessions.remove(session.id(), session);
            }
        }
    }

}
