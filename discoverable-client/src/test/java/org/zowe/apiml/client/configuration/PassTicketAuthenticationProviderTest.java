/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.client.configuration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.RememberMeAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.zowe.apiml.passticket.AbstractIRRPassTicketException;
import org.zowe.apiml.passticket.IRRPassTicketEvaluationException;
import org.zowe.apiml.passticket.PassTicketService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class PassTicketAuthenticationProviderTest {

    private static final String APPLICATION_ID = "ZOWEAPPL";
    private static final String USER_ID = "USER";
    private static final String PASS_TICKET = "ZOWE_DUMMY_PASS_TICKET";

    @Mock
    private PassTicketService passTicketService;

    private PassTicketAuthenticationProvider provider;

    @BeforeEach
    void setUp() {
        provider = new PassTicketAuthenticationProvider(passTicketService, APPLICATION_ID);
    }

    @Nested
    class GivenAPassTicket {

        @Test
        void givenTheTicketIsValidForTheUserAndApplication_whenAuthenticating_thenTheUserIsAuthenticated() throws Exception {
            Authentication result = provider.authenticate(new UsernamePasswordAuthenticationToken(USER_ID, PASS_TICKET));

            assertTrue(result.isAuthenticated());
            assertEquals(USER_ID, result.getName());
            assertNull(result.getCredentials());
            assertTrue(result.getAuthorities().isEmpty());
            verify(passTicketService).evaluate(USER_ID, APPLICATION_ID, PASS_TICKET);
        }

        @Test
        void givenTheTicketIsRejected_whenAuthenticating_thenCredentialsAreRejectedWithoutEchoingTheTicket() throws Exception {
            doThrow(new IRRPassTicketEvaluationException(AbstractIRRPassTicketException.ErrorCode.ERR_8_16_32))
                .when(passTicketService).evaluate(USER_ID, APPLICATION_ID, PASS_TICKET);

            var credentials = new UsernamePasswordAuthenticationToken(USER_ID, PASS_TICKET);
            BadCredentialsException exception = assertThrows(BadCredentialsException.class,
                () -> provider.authenticate(credentials));

            assertEquals("Invalid user name or PassTicket", exception.getMessage());
            assertFalse(exception.getMessage().contains(PASS_TICKET));
        }
    }

    @Nested
    class GivenCredentialsThatAreNotAPassTicket {

        @Test
        void givenABlankTicket_whenAuthenticating_thenTheProviderAbstains() {
            assertNull(provider.authenticate(new UsernamePasswordAuthenticationToken(USER_ID, " ")));
            verifyNoInteractions(passTicketService);
        }

        @Test
        void givenABlankUser_whenAuthenticating_thenTheProviderAbstains() {
            assertNull(provider.authenticate(new UsernamePasswordAuthenticationToken("", PASS_TICKET)));
            verifyNoInteractions(passTicketService);
        }

        @Test
        void givenNoCredentials_whenAuthenticating_thenTheProviderAbstains() {
            assertNull(provider.authenticate(new UsernamePasswordAuthenticationToken(USER_ID, null)));
            verifyNoInteractions(passTicketService);
        }
    }

    @Nested
    class GivenTheAuthenticationType {

        @Test
        void givenABasicAuthenticationToken_thenTheProviderSupportsIt() {
            assertTrue(provider.supports(UsernamePasswordAuthenticationToken.class));
        }

        @Test
        void givenAnotherAuthenticationType_thenTheProviderDoesNotSupportIt() {
            assertFalse(provider.supports(RememberMeAuthenticationToken.class));
        }
    }
}
