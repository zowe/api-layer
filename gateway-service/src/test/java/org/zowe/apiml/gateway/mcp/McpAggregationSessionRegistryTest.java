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

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpAggregationSessionRegistryTest {

    private static final Instant NOW = Instant.parse("2026-12-17T10:00:00Z");
    private static final String USER = "USER1";
    private static final String OTHER_USER = "USER2";

    private final MutableClock clock = new MutableClock(NOW);

    private static McpAggregationProperties properties(Duration timeout, int maxSessions) {
        return new McpAggregationProperties(true, timeout, maxSessions, "__", Duration.ofSeconds(10));
    }

    private McpAggregationSessionRegistry registry() {
        return registry(Duration.ofMinutes(30), 1000);
    }

    private McpAggregationSessionRegistry registry(Duration timeout, int maxSessions) {
        return new McpAggregationSessionRegistry(properties(timeout, maxSessions), clock);
    }

    @Test
    void givenPrincipal_whenCreate_thenSessionIsLiveAndBoundToPrincipal() {
        McpAggregationSessionRegistry registry = registry();

        Optional<McpAggregationSession> created = registry.create(USER);

        assertTrue(created.isPresent());
        McpAggregationSession session = created.get();
        assertNotNull(session.id());
        assertFalse(session.id().isBlank());
        assertEquals(USER, session.principal());
        assertEquals(NOW, session.lastAccess());
        assertEquals(session, registry.find(session.id(), USER));
        assertEquals(1, registry.size());
    }

    @Test
    void givenTwoCreatedSessions_whenCreateAgain_thenEachHasItsOwnId() {
        McpAggregationSessionRegistry registry = registry();

        String first = registry.create(USER).orElseThrow().id();
        String second = registry.create(USER).orElseThrow().id();

        assertNotEquals(first, second);
        assertEquals(2, registry.size());
    }

    @Test
    void givenBlankPrincipal_whenCreate_thenNoSessionIsCreated() {
        McpAggregationSessionRegistry registry = registry();

        assertTrue(registry.create(null).isEmpty());
        assertTrue(registry.create("").isEmpty());
        assertTrue(registry.create("   ").isEmpty());
        assertEquals(0, registry.size());
    }

    @Test
    void givenLiveSession_whenFind_thenLastAccessIsRefreshed() {
        McpAggregationSessionRegistry registry = registry(Duration.ofMinutes(30), 1000);
        McpAggregationSession session = registry.create(USER).orElseThrow();

        clock.advance(Duration.ofMinutes(20));
        assertNotNull(registry.find(session.id(), USER));
        assertEquals(NOW.plus(Duration.ofMinutes(20)), session.lastAccess());

        // the idle time restarted at the last access, so the session is still alive 20 minutes later
        clock.advance(Duration.ofMinutes(20));
        assertNotNull(registry.find(session.id(), USER));
    }

    @Test
    void givenMissingOrUnknownSessionId_whenFind_thenReturnNull() {
        McpAggregationSessionRegistry registry = registry();
        registry.create(USER);

        assertNull(registry.find(null, USER));
        assertNull(registry.find("  ", USER));
        assertNull(registry.find("unknown-session", USER));
    }

    @Test
    void givenForeignPrincipal_whenFind_thenReturnNullAndSessionStaysAliveForOwner() {
        McpAggregationSessionRegistry registry = registry();
        McpAggregationSession session = registry.create(USER).orElseThrow();

        clock.advance(Duration.ofMinutes(5));
        assertNull(registry.find(session.id(), OTHER_USER));
        assertEquals(NOW, session.lastAccess());

        assertNotNull(registry.find(session.id(), USER));
        assertEquals(1, registry.size());
    }

    @Test
    void givenIdleSessionBeyondTimeout_whenFind_thenReturnNullAndSessionIsRemoved() {
        McpAggregationSessionRegistry registry = registry(Duration.ofMinutes(30), 1000);
        McpAggregationSession session = registry.create(USER).orElseThrow();

        clock.advance(Duration.ofMinutes(30));
        assertNull(registry.find(session.id(), USER));
        assertEquals(0, registry.size());
    }

    @Test
    void givenIdleSessionJustBeforeTimeout_whenFind_thenReturnSession() {
        McpAggregationSessionRegistry registry = registry(Duration.ofMinutes(30), 1000);
        McpAggregationSession session = registry.create(USER).orElseThrow();

        clock.advance(Duration.ofMinutes(29).plusSeconds(59));
        assertNotNull(registry.find(session.id(), USER));
    }

    @Test
    void givenMaxSessionsReached_whenCreate_thenNoSessionIsCreated() {
        McpAggregationSessionRegistry registry = registry(Duration.ofMinutes(30), 2);
        registry.create(USER).orElseThrow();
        registry.create(USER).orElseThrow();

        assertTrue(registry.create(USER).isEmpty());
        assertEquals(2, registry.size());
    }

    @Test
    void givenMaxSessionsReached_whenExpiredSessions_only_thenNewSessionIsCreated() {
        McpAggregationSessionRegistry registry = registry(Duration.ofMinutes(30), 2);
        registry.create(USER).orElseThrow();
        registry.create(USER).orElseThrow();

        clock.advance(Duration.ofMinutes(30));

        assertTrue(registry.create(USER).isPresent());
        assertEquals(1, registry.size());
    }

    @Test
    void givenForeignPrincipal_whenRemove_thenSessionStaysAliveForOwner() {
        McpAggregationSessionRegistry registry = registry();
        McpAggregationSession session = registry.create(USER).orElseThrow();

        assertFalse(registry.remove(session.id(), OTHER_USER));
        assertNotNull(registry.find(session.id(), USER));
    }

    @Test
    void givenOwner_whenRemove_thenSessionIsGone() {
        McpAggregationSessionRegistry registry = registry();
        McpAggregationSession session = registry.create(USER).orElseThrow();

        assertTrue(registry.remove(session.id(), USER));
        assertNull(registry.find(session.id(), USER));
        assertFalse(registry.remove(session.id(), USER));
    }

    @Test
    void givenExpiredSession_whenRemove_thenReturnFalseAndSessionIsEvicted() {
        McpAggregationSessionRegistry registry = registry(Duration.ofMinutes(30), 1000);
        McpAggregationSession session = registry.create(USER).orElseThrow();

        clock.advance(Duration.ofMinutes(31));

        assertFalse(registry.remove(session.id(), USER));
        assertEquals(0, registry.size());
    }

}
