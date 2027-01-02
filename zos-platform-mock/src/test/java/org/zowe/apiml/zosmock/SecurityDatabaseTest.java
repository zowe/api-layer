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
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class SecurityDatabaseTest {

    @TempDir
    Path directory;

    private SecurityDatabase security;

    @BeforeEach
    void setUp() {
        TestScenario.activate(directory, TestScenario.SCENARIO);
        security = ZosMock.get().security();
    }

    @AfterEach
    void tearDown() {
        TestScenario.deactivate();
    }

    private static Errno errno(Outcome outcome) {
        return outcome == null ? null : outcome.errno();
    }

    @Nested
    class Authenticate {

        @ParameterizedTest(name = "{0}/{1} -> {2}")
        @CsvSource(value = {
            "USER,validPassword,",
            "user,validPassword,",
            "USER,VALIDPASSWORD,EACCES",
            "USER,wrong,EACCES",
            "SHORT,SECRET,",
            "EXPIRED,validPassword,EMVSEXPIRE",
            "EXPIRED,wrong,EACCES",
            "REVOKED,validPassword,EMVSSAFEXTRERR",
            "NOBODY,validPassword,ESRCH",
            "STCUSER,anything,EACCES",
            "TOOLONGUSERID,validPassword,EINVAL",
            "USER,'',EINVAL"
        })
        void reportsTheOutcomeOfThePlatform(String userId, String password, Errno expected) {
            assertEquals(expected, errno(security.authenticate(userId, password)));
        }

        @Test
        void revokesTheUserAfterTheConfiguredNumberOfWrongPasswords() {
            assertEquals(Errno.EACCES, errno(security.authenticate("USER", "wrong")));
            assertEquals(Errno.EACCES, errno(security.authenticate("USER", "wrong")));
            assertEquals(Scenario.UserState.ACTIVE, security.state("USER"));
            assertEquals(Errno.EACCES, errno(security.authenticate("USER", "wrong")));

            assertEquals(Scenario.UserState.REVOKED, security.state("USER"));
            assertEquals(Errno.EMVSSAFEXTRERR, errno(security.authenticate("USER", "validPassword")));
        }

        @Test
        void aValidPasswordResetsTheCountOfWrongPasswords() {
            security.authenticate("USER", "wrong");
            security.authenticate("USER", "wrong");
            assertNull(security.authenticate("USER", "validPassword"));
            security.authenticate("USER", "wrong");

            assertEquals(Scenario.UserState.ACTIVE, security.state("USER"));
        }

        @Test
        void honoursMixedCasePasswords() {
            TestScenario.activate(directory, """
                system:
                    mixedCasePasswords: true
                users:
                    SHORT: Secret
                """);
            security = ZosMock.get().security();

            assertNull(security.authenticate("SHORT", "Secret"));
            assertEquals(Errno.EACCES, errno(security.authenticate("SHORT", "SECRET")));
        }

    }

    @Nested
    class ChangePassword {

        @Test
        void changesThePassword() {
            assertNull(security.changePassword("USER", "validPassword", "newPassword1"));

            assertNull(security.authenticate("USER", "newPassword1"));
            assertEquals(Errno.EACCES, errno(security.authenticate("USER", "validPassword")));
        }

        @Test
        void makesAnExpiredPasswordValidAgain() {
            assertNull(security.changePassword("EXPIRED", "validPassword", "newPassword1"));

            assertNull(security.authenticate("EXPIRED", "newPassword1"));
        }

        @ParameterizedTest(name = "{0}/{1} -> {2}: {3}")
        @CsvSource(value = {
            "USER,wrong,newPassword1,EACCES",
            "USER,validPassword,validPassword,EMVSPASSWORD",
            "REVOKED,validPassword,newPassword1,EMVSSAFEXTRERR",
            "NOBODY,validPassword,newPassword1,ESRCH",
            "USER,validPassword,'',EINVAL"
        })
        void rejectsAnInvalidChange(String userId, String password, String newPassword, Errno expected) {
            assertEquals(expected, errno(security.changePassword(userId, password, newPassword)));
        }

    }

    @Nested
    class CheckPermission {

        @ParameterizedTest(name = "{0} {1}/{2} level {3} -> {4}")
        @CsvSource(value = {
            "USER,ZOWE,APIML.SERVICES,1,,0",
            "USER,ZOWE,APIML.SERVICES,2,,0",
            "user,zowe,apiml.services,2,,0",
            "USER,ZOWE,APIML.SERVICES,3,EPERM,217",
            "SHORT,ZOWE,APIML.SERVICES,1,,0",
            "SHORT,ZOWE,APIML.SERVICES,2,EPERM,217",
            "EXPIRED,ZOWE,APIML.SERVICES,1,EPERM,217",
            "USER,ZOWE,APIML.LOCKED,1,EPERM,217",
            "USER,ZOWE,APIML.BROKEN,1,EMVSSAF2ERR,254",
            "USER,ZOWE,APIML.UNDEFINED,1,ESRCH,207",
            "USER,NOCLASS,APIML.SERVICES,1,ESRCH,207",
            "NOBODY,ZOWE,APIML.SERVICES,1,ESRCH,249",
            "USER,ZOWE,APIML.SERVICES,0,EINVAL,0",
            "USER,ZOWE,APIML.SERVICES,5,EINVAL,0",
            "'',ZOWE,APIML.SERVICES,1,EINVAL,0"
        })
        void reportsTheOutcomeOfThePlatform(String userId, String resourceClass, String resource, int level, Errno expected, int reason) {
            Outcome outcome = security.checkPermission(userId, resourceClass, resource, level);

            assertEquals(expected, errno(outcome));
            assertEquals(reason, outcome == null ? 0 : outcome.errno2() & 0xffff);
        }

        @Test
        void topSecretReportsAnUndefinedUserAsAnUndefinedResource() {
            TestScenario.activate(directory, """
                system:
                    esm: TSS
                safAccess:
                    ZOWE:
                        APIML.SERVICES:
                            READ: [USER]
                """);

            Outcome outcome = ZosMock.get().security().checkPermission("NOBODY", "ZOWE", "APIML.SERVICES", 1);

            assertEquals(Errno.ESRCH, outcome.errno());
            assertEquals(Errno.JR_SAF_RESOURCE_UNDEFINED, outcome.errno2());
        }

    }

}
