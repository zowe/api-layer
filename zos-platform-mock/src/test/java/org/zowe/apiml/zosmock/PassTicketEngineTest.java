/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.zosmock;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PassTicketEngineTest {

    @TempDir
    Path directory;

    private final AtomicLong clock = new AtomicLong(1_800_000_000L);
    private PassTicketEngine passTickets;

    @BeforeEach
    void setUp() {
        TestScenario.activate(directory, TestScenario.SCENARIO);
        ZosMock.setClock(clock::get);
        passTickets = ZosMock.get().passTickets();
    }

    @AfterEach
    void tearDown() {
        TestScenario.deactivate();
    }

    @Test
    void generatesEightUpperCaseCharacters() {
        assertTrue(passTickets.generate("USER", "ZOWEAPPL").matches("[A-Z0-9]{8}"));
    }

    @Test
    void acceptsTheTicketOnce() {
        String ticket = passTickets.generate("user", "zoweappl");

        assertNull(passTickets.evaluate("USER", "ZOWEAPPL", ticket));
        assertEquals(PassTicketEngine.EVALUATION_FAILED, passTickets.evaluate("USER", "ZOWEAPPL", ticket));
    }

    @Test
    void acceptsTheTicketRepeatedlyWithoutReplayProtection() {
        String ticket = passTickets.generate("USER", "REPLAY");

        assertNull(passTickets.evaluate("USER", "REPLAY", ticket));
        assertNull(passTickets.evaluate("USER", "REPLAY", ticket));
    }

    @Test
    void generatesTheSameTicketWithinOneSecondAndADifferentOneLater() {
        String first = passTickets.generate("USER", "ZOWEAPPL");
        assertEquals(first, passTickets.generate("USER", "ZOWEAPPL"));

        clock.incrementAndGet();

        assertNotEquals(first, passTickets.generate("USER", "ZOWEAPPL"));
    }

    @Test
    void acceptsTheTicketForTenMinutes() {
        String ticket = passTickets.generate("USER", "ZOWEAPPL");
        clock.addAndGet(PassTicketEngine.VALIDITY_SECONDS);

        assertNull(passTickets.evaluate("USER", "ZOWEAPPL", ticket));
    }

    @Test
    void rejectsAnExpiredTicket() {
        String ticket = passTickets.generate("USER", "ZOWEAPPL");
        clock.addAndGet(PassTicketEngine.VALIDITY_SECONDS + 1L);

        assertEquals(PassTicketEngine.EVALUATION_FAILED, passTickets.evaluate("USER", "ZOWEAPPL", ticket));
    }

    @Test
    void rejectsATicketOfAnotherUserOrApplication() {
        String ticket = passTickets.generate("USER", "ZOWEAPPL");

        assertEquals(PassTicketEngine.EVALUATION_FAILED, passTickets.evaluate("SHORT", "ZOWEAPPL", ticket));
        assertEquals(PassTicketEngine.EVALUATION_FAILED, passTickets.evaluate("USER", "REPLAY", ticket));
        assertEquals(PassTicketEngine.EVALUATION_FAILED, passTickets.evaluate("USER", "ZOWEAPPL", "short"));
        assertEquals(PassTicketEngine.EVALUATION_FAILED, passTickets.evaluate("USER", "ZOWEAPPL", null));
    }

    @Test
    void reportsAnApplicationThatIsNotDefined() {
        assertEquals(PassTicketEngine.NOT_CONFIGURED, passTickets.checkGeneration("NOAPPL"));
        assertEquals(PassTicketEngine.NOT_CONFIGURED, passTickets.evaluate("USER", "NOAPPL", "ABCDEFGH"));
        assertThrows(IllegalStateException.class, () -> passTickets.generate("USER", "NOAPPL"));
        assertNull(passTickets.checkGeneration("ZOWEAPPL"));
    }

    @Test
    void anotherProcessWithTheSameScenarioAcceptsTheTicket() {
        String ticket = passTickets.generate("USER", "ZOWEAPPL");

        // a reload stands for a second process: same scenario, no shared run-time state
        ZosMock.reset();
        ZosMock.setClock(clock::get);

        assertNull(ZosMock.get().passTickets().evaluate("USER", "ZOWEAPPL", ticket));
    }

}
