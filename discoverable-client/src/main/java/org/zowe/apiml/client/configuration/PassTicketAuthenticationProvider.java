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

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.zowe.apiml.passticket.PassTicketException;
import org.zowe.apiml.passticket.PassTicketService;

import java.util.List;

/**
 * Authenticates the HTTP Basic credentials the Gateway sends to a service onboarded with the
 * {@code httpBasicPassTicket} scheme: the user name of the identity the Gateway authenticated and the PassTicket
 * issued for this application.
 *
 * <p>Credentials that are not a valid PassTicket are rejected through {@link BadCredentialsException}, so the
 * remaining {@link AuthenticationProvider} instances (the sample's in-memory user) still get their turn and any
 * request none of them accepts stays unauthenticated.</p>
 */
@Slf4j
public class PassTicketAuthenticationProvider implements AuthenticationProvider {

    private final PassTicketService passTicketService;
    private final String applicationId;

    public PassTicketAuthenticationProvider(PassTicketService passTicketService, String applicationId) {
        this.passTicketService = passTicketService;
        this.applicationId = applicationId;
    }

    @Override
    public Authentication authenticate(Authentication authentication) throws AuthenticationException {
        String userId = authentication.getName();
        Object credentials = authentication.getCredentials();
        if (StringUtils.isBlank(userId) || !(credentials instanceof String passTicket) || StringUtils.isBlank(passTicket)) {
            return null;
        }

        try {
            passTicketService.evaluate(userId, applicationId, passTicket);
        } catch (PassTicketException e) {
            log.debug("PassTicket authentication failed for user {} and application {}: {}", userId, applicationId, e.getMessage());
            throw new BadCredentialsException("Invalid user name or PassTicket");
        }

        log.debug("PassTicket authentication succeeded for user {} and application {}", userId, applicationId);
        return UsernamePasswordAuthenticationToken.authenticated(userId, null, List.of());
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return UsernamePasswordAuthenticationToken.class.isAssignableFrom(authentication);
    }
}
