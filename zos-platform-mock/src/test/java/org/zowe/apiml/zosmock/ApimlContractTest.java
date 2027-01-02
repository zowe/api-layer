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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.zowe.apiml.passticket.AbstractIRRPassTicketException.ErrorCode;
import org.zowe.apiml.passticket.IRRPassTicketEvaluationException;
import org.zowe.apiml.passticket.IRRPassTicketGenerationException;
import org.zowe.apiml.passticket.PassTicketService;
import org.zowe.apiml.product.zos.ZosSystemInformation;
import org.zowe.apiml.security.common.audit.RauditxService;
import org.zowe.apiml.security.common.auth.saf.AccessControlError;
import org.zowe.apiml.security.common.auth.saf.PlatformReturned;
import org.zowe.apiml.security.common.auth.saf.SafResourceAccessSaf;
import org.zowe.apiml.security.common.error.PlatformPwdErrno;
import org.zowe.apiml.security.common.error.ZosAuthenticationException;
import org.zowe.apiml.zaas.security.login.saf.SafPlatformClassFactory;
import org.zowe.apiml.zaas.security.login.saf.SafPlatformUser;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs the API ML classes that call z/OS against the mock. They find the {@code com.ibm} classes of this
 * library by name, the same way they find the real ones on z/OS, so a change of what API ML expects from
 * the platform fails here.
 */
class ApimlContractTest {

    @TempDir
    Path directory;

    @BeforeEach
    void setUp() {
        TestScenario.activate(directory, TestScenario.SCENARIO);
    }

    @AfterEach
    void tearDown() {
        TestScenario.deactivate();
    }

    @Nested
    class NativeSafAuthorization {

        private boolean hasAccess(String userId, String resource, String level) throws Exception {
            return new SafResourceAccessSaf().hasSafResourceAccess(
                new UsernamePasswordAuthenticationToken(userId, null), "ZOWE", resource, level);
        }

        @ParameterizedTest(name = "{0} {1} {2} -> {3}")
        @CsvSource({
            "USER,APIML.SERVICES,READ,true",
            "USER,APIML.SERVICES,UPDATE,true",
            "USER,APIML.SERVICES,CONTROL,false",
            "SHORT,APIML.SERVICES,UPDATE,false",
            "USER,APIML.LOCKED,READ,false",
            "USER,APIML.UNDEFINED,READ,false",
            "NOBODY,APIML.SERVICES,READ,false"
        })
        void decidesFromThePlatformAnswer(String userId, String resource, String level, boolean expected) throws Exception {
            assertEquals(expected, hasAccess(userId, resource, level));
        }

        @Test
        void reportsASecurityProductError() {
            AccessControlError error = assertThrows(AccessControlError.class, () -> hasAccess("USER", "APIML.BROKEN", "READ"));

            assertEquals(Errno.EMVSSAF2ERR.number(), error.getPlatformReturned().getErrno());
        }

    }

    @Nested
    class PassTickets {

        private final PassTicketService passTicketService = new PassTicketService();

        @Test
        void usesThePlatformImplementation() {
            assertTrue(passTicketService.isUsingSafImplementation());
        }

        @Test
        void generatesATicketThatIsValidOnce() throws Exception {
            String ticket = passTicketService.generate("user", "zoweappl");

            passTicketService.evaluate("user", "zoweappl", ticket);

            IRRPassTicketEvaluationException replayed = assertThrows(IRRPassTicketEvaluationException.class,
                () -> passTicketService.evaluate("user", "zoweappl", ticket));
            assertEquals(ErrorCode.ERR_8_16_32, replayed.getErrorCode());
        }

        @Test
        void reportsAnApplicationWithoutPassTicketDefinition() {
            IRRPassTicketGenerationException exception = assertThrows(IRRPassTicketGenerationException.class,
                () -> passTicketService.generate("USER", "NOAPPL"));

            assertEquals(ErrorCode.ERR_8_16_28, exception.getErrorCode());
        }

    }

    @Nested
    class SafLogin {

        private SafPlatformUser platformUser() throws Exception {
            return new SafPlatformUser(new SafPlatformClassFactory());
        }

        @Test
        void acceptsAValidPassword() throws Exception {
            assertNull(platformUser().authenticate("USER", "validPassword"));
        }

        @ParameterizedTest(name = "{0}/{1} -> {2}")
        @CsvSource({
            "USER,wrong,EACCES",
            "EXPIRED,validPassword,EMVSEXPIRE",
            "REVOKED,validPassword,EMVSSAFEXTRERR",
            "NOBODY,validPassword,ESRCH",
            "TOOLONGUSERID,validPassword,EINVAL"
        })
        void mapsThePlatformErrnoToTheApimlError(String userId, String password, PlatformPwdErrno expected) throws Exception {
            PlatformReturned returned = platformUser().authenticate(userId, password);

            assertFalse(returned.isSuccess());
            assertEquals(expected, new ZosAuthenticationException(returned).getPlatformError());
        }

        @Test
        void changesThePassword() throws Exception {
            assertNull(platformUser().changePassword("EXPIRED", "validPassword", "newPassword1"));
            assertNull(platformUser().authenticate("EXPIRED", "newPassword1"));

            PlatformReturned rejected = platformUser().changePassword("USER", "validPassword", "validPassword");
            assertEquals(PlatformPwdErrno.EMVSPASSWORD, new ZosAuthenticationException(rejected).getPlatformError());
        }

    }

    @Nested
    class Audit {

        @Test
        void issuesTheRecordThroughThePlatformClass() {
            RauditxService rauditxService = new RauditxService();
            rauditxService.verifyPrivileges();

            rauditxService.builder()
                .userId("USER")
                .messageSegment("An attempt to generate PAT")
                .alwaysLogSuccesses()
                .alwaysLogFailures()
                .authentication()
                .success()
                .issue();

            List<Map<String, Object>> records = ZosMock.get().audit().records();
            assertEquals(1, records.size());
            assertEquals("SUCCESS", records.get(0).get("result"));
            assertEquals(List.of("An attempt to generate PAT"), records.get(0).get("messageSegments"));
            assertEquals(List.of(Map.of("type", 103, "data", "USER")), records.get(0).get("relocateSections"));
        }

    }

    @Nested
    class SystemInformation {

        private String osName;

        @BeforeEach
        void pretendZos() {
            osName = System.getProperty(ZosSystemInformation.OS_NAME);
            System.setProperty(ZosSystemInformation.OS_NAME, "z/OS");
        }

        @AfterEach
        void restore() {
            System.setProperty(ZosSystemInformation.OS_NAME, osName);
        }

        @Test
        void readsTheIdentityOfTheSystem() throws Exception {
            ZosSystemInformation zosSystemInformation = new ZosSystemInformation();
            zosSystemInformation.afterPropertiesSet();

            Map<String, Object> information = zosSystemInformation.get();

            assertEquals("TEST1", information.get(ZosSystemInformation.ZOS_SYSNAME));
            assertEquals("TESTPLEX", information.get(ZosSystemInformation.ZOS_SYSPLEX));
            assertEquals("MCK1", information.get(ZosSystemInformation.ZOS_SMF_ID));
            assertEquals("QA", information.get(ZosSystemInformation.ZOS_ENVIRON));
            assertEquals("STCUSER", information.get(ZosSystemInformation.ZOS_USER_ID));
            assertEquals("ZWE1AG", information.get(ZosSystemInformation.ZOS_JOB_NAME));
            assertEquals("STC00001", information.get(ZosSystemInformation.ZOS_JOB_ID));
        }

    }

}
