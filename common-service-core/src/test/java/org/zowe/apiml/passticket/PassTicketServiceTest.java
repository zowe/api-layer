/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.passticket;

import org.zowe.apiml.util.ClassOrDefaultProxyUtils;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class PassTicketServiceTest {

    private static final String TEST_USERID = "userId";

    private PassTicketService passTicketService;

    private static String evaluated;

    @BeforeEach
    void setUp() {
        passTicketService = new PassTicketService();
    }

    @Test
    void testIsUsingSafImplementation() {
        IRRPassTicket irrPassTicket = (IRRPassTicket) ReflectionTestUtils.getField(passTicketService, "irrPassTicket");
        ClassOrDefaultProxyUtils.ClassOrDefaultProxyState stateInterface = (ClassOrDefaultProxyUtils.ClassOrDefaultProxyState) irrPassTicket;
        assertEquals(stateInterface.isUsingBaseImplementation(), passTicketService.isUsingSafImplementation());
    }

    @Test
    void testInit() throws PassTicketException {
        PassTicketService passTicketService = new PassTicketService();
        ReflectionTestUtils.setField(passTicketService, "irrPassTicket", new IRRPassTicket() {
            @Override
            public void evaluate(String userId, String applId, String passTicket) {
                evaluated = userId + "-" + applId + "-" + passTicket;
            }

            @Override
            public String generate(String userId, String applId) {
                return userId + "-" + applId + "-" + "passticket";
            }
        });

        evaluated = null;
        passTicketService.evaluate("userId", "applId", "passTicket");
        assertEquals("USERID-APPLID-PASSTICKET", evaluated);
        passTicketService.evaluate("1", "2", "12345678");
        assertEquals("1-2-12345678", evaluated);

        assertEquals("USERID-APPLID-passticket", passTicketService.generate("userId", "applId"));
        assertEquals("1-2-passticket", passTicketService.generate("1", "2"));
    }

    @Test
    void testProxy() throws IRRPassTicketGenerationException {
        IRRPassTicket irrPassTicket = ClassOrDefaultProxyUtils.createProxy(
            IRRPassTicket.class,
            "notExistingClass",
            Impl::new
        );

        try {
            irrPassTicket.evaluate(TEST_USERID, "applId", "passTicket");
            fail();
        } catch (Exception e) {
            assertEquals("Dummy implementation of evaluate : userId x applId x passTicket", e.getMessage());
        }

        assertEquals("success", irrPassTicket.generate(TEST_USERID, "applId"));
    }

    @Test
    void testEmptyApplicationNameProvidedExceptionThrown() {
        assertThrows(ApplicationNameNotProvidedException.class, () -> {
            passTicketService.generate(TEST_USERID, "");
        });
    }

    @Test
    void testNullApplicationNameProvidedExceptionThrown() {
        assertThrows(ApplicationNameNotProvidedException.class, () -> {
            passTicketService.generate(TEST_USERID, null);
        });
    }

    @Test
    void testEmptyUsernameProvidedExceptionThrown() {
        assertThrows(UsernameNotProvidedException.class, () -> {
            passTicketService.generate(null, "applId");
        });
    }

    @Test
    void testNullUsernameProvidedExceptionThrown() {
        assertThrows(UsernameNotProvidedException.class, () -> {
            passTicketService.generate(null, "applId");
        });
    }


    @Nested
    class WithoutThePlatformClass {

        @Test
        void isNotUsingSafImplementation() {
            assertFalse(passTicketService.isUsingSafImplementation());
        }

        @Test
        void generationFailsWithTheReason() {
            PassTicketsNotAvailableException e = assertThrows(PassTicketsNotAvailableException.class,
                () -> passTicketService.generate(TEST_USERID, "applId"));
            assertTrue(e.getMessage().contains("com.ibm.eserver.zos.racf.IRRPassTicket"));
        }

        @Test
        void evaluationFailsWithTheReason() {
            assertThrows(PassTicketsNotAvailableException.class,
                () -> passTicketService.evaluate(TEST_USERID, "applId", "passTicket"));
        }

    }

    public static class Impl implements IRRPassTicket {

        @Override
        public void evaluate(String userId, String applId, String passTicket) {
            throw new RuntimeException("Dummy implementation of evaluate : " + userId + " x " + applId + " x " + passTicket);
        }

        @Override
        public String generate(String userId, String applId) {
            return "success";
        }

    }

}
