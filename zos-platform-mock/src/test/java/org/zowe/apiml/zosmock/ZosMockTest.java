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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ZosMockTest {

    @TempDir
    Path directory;

    @AfterEach
    void tearDown() {
        TestScenario.deactivate();
    }

    @Test
    void usesTheBundledScenarioByDefault() {
        TestScenario.deactivate();

        ZosMock mock = ZosMock.get();

        assertEquals("classpath:zos-mock-default.yml", mock.scenario().source());
        assertEquals(Scenario.Esm.RACF, mock.scenario().esm());
        assertNull(mock.security().authenticate("USER", "validPassword"));
        assertNull(mock.security().checkPermission("ZWESVUSR", "FACILITY", "IRR.RAUDITX", 1));
        assertNull(mock.passTickets().checkGeneration("ZOWEAPPL"));
        assertSame(mock, ZosMock.get());
    }

    @Test
    void readsTheScenarioAgainWhenTheFileChanges() throws IOException {
        Path file = TestScenario.activate(directory, "users:\n    USER: first\n");
        ZosMock first = ZosMock.get();
        assertNull(first.security().authenticate("USER", "first"));
        assertSame(first, ZosMock.get());

        Files.writeString(file, "users:\n    USER: second\n");
        Files.setLastModifiedTime(file, FileTime.fromMillis(Files.getLastModifiedTime(file).toMillis() + 5000));

        ZosMock second = ZosMock.get();
        assertNotSame(first, second);
        assertNull(second.security().authenticate("USER", "second"));
    }

    @Test
    void anEmptyScenarioDefinesNothing() {
        TestScenario.activate(directory, "");

        ZosMock mock = ZosMock.get();

        assertEquals(Errno.ESRCH, mock.security().authenticate("USER", "validPassword").errno());
        assertNotNull(mock.passTickets().checkGeneration("ZOWEAPPL"));
        assertNull(mock.scenario().auditFile());
        assertNull(mock.scenario().symbol("ENVIRON"));
        assertNull(mock.scenario().symbol(null));
    }

    @Test
    void reportsAScenarioThatCannotBeRead() {
        System.setProperty(ZosMock.SCENARIO_PROPERTY, directory.resolve("missing.yml").toString());
        ZosMock.reset();

        assertThrows(UncheckedIOException.class, ZosMock::get);
    }

    @Test
    void reportsAMalformedScenario() {
        TestScenario.activate(directory, "users: notAMap\n");
        IllegalArgumentException notAMap = assertThrows(IllegalArgumentException.class, ZosMock::get);
        assertThat(notAMap.getMessage(), containsString("'users' must be a map"));

        TestScenario.activate(directory, "system:\n    passwordRevokeAfter: many\n");
        IllegalArgumentException notANumber = assertThrows(IllegalArgumentException.class, ZosMock::get);
        assertThat(notANumber.getMessage(), containsString("'system.passwordRevokeAfter' must be a number"));
    }

    @Test
    void theStrongestAccessOfAUserWinsAndFailureOverridesIt() {
        TestScenario.activate(directory, """
            users:
                USER: validPassword
            safAccess:
                ZOWE:
                    MANY:
                        READ: [USER]
                        CONTROL: [USER]
                        UPDATE: [USER]
                    BROKEN:
                        ALTER: [USER]
                        FAILURE: [USER]
            """);
        SecurityDatabase security = ZosMock.get().security();

        assertNull(security.checkPermission("USER", "ZOWE", "MANY", 3));
        assertEquals(Errno.EPERM, security.checkPermission("USER", "ZOWE", "MANY", 4).errno());
        assertEquals(Errno.EMVSSAF2ERR, security.checkPermission("USER", "ZOWE", "BROKEN", 1).errno());
    }

}
