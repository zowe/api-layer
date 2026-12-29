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

import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * In-memory session of the aggregated MCP endpoint. A session is identified by its random
 * {@code Mcp-Session-Id} and bound to the principal that created it; another principal using the
 * same id is answered as if the session did not exist.
 * <p>
 * The session also keeps the lazy sessions of the backend MCP servers it called: one backend
 * session per service ID, initialized on first use and reused by every later request of the
 * aggregated session. A failed initialization is forgotten so that a later request tries again.
 */
public class McpAggregationSession {

    private final String id;
    private final String principal;
    private volatile Instant lastAccess;
    private final Map<String, BackendSession> backends = new ConcurrentHashMap<>();

    McpAggregationSession(String id, String principal, Instant createdAt) {
        this.id = id;
        this.principal = principal;
        this.lastAccess = createdAt;
    }

    /**
     * @return the {@code Mcp-Session-Id} of the session
     */
    public String id() {
        return id;
    }

    /**
     * @return name of the principal that created the session
     */
    public String principal() {
        return principal;
    }

    /**
     * @return instant of the last request that used the session
     */
    public Instant lastAccess() {
        return lastAccess;
    }

    /**
     * @param now current instant
     * @return {@code true} when the session has been idle for at least the given timeout
     */
    public boolean isExpired(Instant now, Duration timeout) {
        return !lastAccess.plus(timeout).isAfter(now);
    }

    void touch(Instant now) {
        this.lastAccess = now;
    }

    /**
     * Returns the session of a backend MCP server, initialized on first use and reused
     * afterwards. The initialization runs once per backend and session; its result (the backend
     * {@code Mcp-Session-Id}) is cached, a failure is not cached.
     *
     * @param backend     backend MCP server
     * @param initializer initialization to run when the backend session does not exist yet
     * @return the backend {@code Mcp-Session-Id}, empty when the backend assigned none
     */
    public Mono<String> backendSession(McpAggregationBackend backend, Supplier<Mono<String>> initializer) {
        String key = backend.serviceId();
        BackendSession existing = backends.get(key);
        if (existing != null) {
            return existing.session();
        }

        BackendSession created = new BackendSession(backend);
        Mono<String> session = initializer.get()
            .doOnNext(created::resolved)
            .doOnError(error -> backends.remove(key, created))
            .cache();
        created.session(session);
        BackendSession raced = backends.putIfAbsent(key, created);
        return (raced == null) ? session : raced.session();
    }

    /**
     * @return snapshot of the backend sessions initialized by this session, for the DELETE
     *     fan-out
     */
    public List<BackendSession> backendSessions() {
        return List.copyOf(backends.values());
    }

    /**
     * Session of one backend MCP server of an aggregated session.
     */
    public static final class BackendSession {

        private final McpAggregationBackend backend;
        private final AtomicReference<Mono<String>> session = new AtomicReference<>();
        private volatile String sessionId;

        private BackendSession(McpAggregationBackend backend) {
            this.backend = backend;
        }

        /**
         * @return the backend MCP server
         */
        public McpAggregationBackend backend() {
            return backend;
        }

        /**
         * @return the backend {@code Mcp-Session-Id} once the initialization completed, may be
         *     {@code null} when the backend session was not initialized (yet) or assigned none
         */
        public String sessionId() {
            return sessionId;
        }

        private Mono<String> session() {
            return session.get();
        }

        private void session(Mono<String> session) {
            this.session.set(session);
        }

        private void resolved(String sessionId) {
            this.sessionId = sessionId;
        }

    }

}
