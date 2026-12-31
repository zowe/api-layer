/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.registry;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * R-3: the registry version is a Lamport clock shared by every node through {@code adoptVersion}. A peer must not
 * be able to pin it or drive it into overflow with a single implausible value.
 */
class RegistryVersionAdoptionTest {

    private static final long T0 = 1_700_000_000_000L;

    private InMemoryServiceRegistry registry;
    private Logger registryLogger;
    private Level previousLevel;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        registry = new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), () -> T0);
        registryLogger = (Logger) LoggerFactory.getLogger(InMemoryServiceRegistry.class);
        previousLevel = registryLogger.getLevel();
        appender = new ListAppender<>();
        appender.start();
        registryLogger.setLevel(Level.DEBUG);
        registryLogger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        registryLogger.detachAppender(appender);
        registryLogger.setLevel(previousLevel);
        appender.stop();
    }

    private ServiceInstance instance() {
        return ServiceInstance.builder()
            .instanceId("localhost:gateway:10010")
            .appName("GATEWAY")
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(10010, true)
            .status(InstanceStatus.UP)
            .lease(Lease.renewable(30, 90, T0))
            .build();
    }

    @Test
    @DisplayName("a peer version above the ceiling is ignored, so Long.MAX_VALUE cannot pin the counter")
    void aVersionAboveTheCeilingIsIgnored() {
        assertFalse(registry.adoptVersion(Long.MAX_VALUE));

        assertEquals(1, registry.version(), "the counter must stay where it was");
    }

    @Test
    @DisplayName("a cold node catches up with a peer far ahead of it, and local writes continue above it")
    void aColdNodeAdoptsALongRunningPeersVersion() {
        long peer = 50_000L;

        assertTrue(registry.adoptVersion(peer));
        assertEquals(peer, registry.version());

        registry.register(instance(), RegistrationKind.DYNAMIC);
        assertEquals(peer + 1, registry.version());
    }

    @Test
    @DisplayName("the ceiling is adopted, one past it is refused")
    void theCeilingIsTheLastAdoptedVersion() {
        assertTrue(registry.adoptVersion(InMemoryServiceRegistry.MAX_ADOPTABLE_VERSION));
        assertFalse(registry.adoptVersion(InMemoryServiceRegistry.MAX_ADOPTABLE_VERSION + 1));
        assertEquals(InMemoryServiceRegistry.MAX_ADOPTABLE_VERSION, registry.version());
    }

    @Test
    void anOlderOrEqualVersionIsAcceptedWithoutMovingTheCounter() {
        assertTrue(registry.adoptVersion(1));
        assertTrue(registry.adoptVersion(0));
        assertTrue(registry.adoptVersion(-5));
        assertEquals(1, registry.version());
    }

    @Test
    @DisplayName("a refused version leaves the next local change counting up, not wrapping negative")
    void aRefusedVersionCannotOverflowTheCounter() {
        assertFalse(registry.adoptVersion(Long.MAX_VALUE));

        registry.register(instance(), RegistrationKind.DYNAMIC);

        assertEquals(2, registry.version());
    }

    @Test
    @DisplayName("the refusal is logged once per registry, at DEBUG - the endpoint owns the single WARN")
    void theRefusalIsLoggedOnce() {
        registry.adoptVersion(Long.MAX_VALUE);
        registry.adoptVersion(Long.MAX_VALUE);
        registry.adoptVersion(InMemoryServiceRegistry.MAX_ADOPTABLE_VERSION + 1);

        List<ILoggingEvent> refusals = appender.list.stream()
            .filter(event -> event.getFormattedMessage().startsWith("Ignoring a replicated registry version"))
            .toList();
        assertEquals(1, refusals.size(), "a peer flooding implausible versions must not flood the log");
        assertEquals(Level.DEBUG, refusals.get(0).getLevel(),
            "one WARN per refusal in the process; the replication endpoint logs it with the item's identifiers");
        assertTrue(refusals.get(0).getFormattedMessage().contains(String.valueOf(Long.MAX_VALUE)));
        assertTrue(refusals.get(0).getFormattedMessage()
            .contains(String.valueOf(InMemoryServiceRegistry.MAX_ADOPTABLE_VERSION)));
        assertTrue(appender.list.stream().noneMatch(event -> event.getLevel() == Level.WARN),
            "the registry must not log a second WARN beside the endpoint's");
    }

    @Test
    void anAdoptedVersionIsNotLogged() {
        registry.adoptVersion(2);

        assertTrue(appender.list.stream().noneMatch(
            event -> event.getFormattedMessage().startsWith("Ignoring a replicated registry version")));
    }

}
