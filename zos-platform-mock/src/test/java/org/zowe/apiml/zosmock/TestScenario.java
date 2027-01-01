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

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Activates a scenario for a test and restores the default afterwards.
 */
public final class TestScenario {

    public static final String SCENARIO = """
        system:
            sysname: TEST1
            sysplex: TESTPLEX
            userid: STCUSER
            passwordRevokeAfter: 3
            symbols:
                ENVIRON: QA
        users:
            USER: validPassword
            SHORT:
                password: secret
            EXPIRED:
                password: validPassword
                state: EXPIRED
            REVOKED:
                password: validPassword
                state: REVOKED
            STCUSER: {}
        safAccess:
            ZOWE:
                APIML.SERVICES:
                    UPDATE: [USER]
                    READ: [SHORT]
                APIML.LOCKED:
                    NONE: [USER]
                APIML.BROKEN:
                    FAILURE: [USER]
            FACILITY:
                IRR.RAUDITX:
                    READ: STCUSER
        passTickets:
            ZOWEAPPL:
                key: test-key
            REPLAY:
                replayProtection: false
        """;

    private TestScenario() {
    }

    public static Path activate(Path directory, String content) {
        try {
            Path file = directory.resolve("scenario.yml");
            Files.writeString(file, content);
            System.setProperty(ZosMock.SCENARIO_PROPERTY, file.toString());
            ZosMock.reset();
            return file;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static void deactivate() {
        System.clearProperty(ZosMock.SCENARIO_PROPERTY);
        ZosMock.reset();
    }

}
