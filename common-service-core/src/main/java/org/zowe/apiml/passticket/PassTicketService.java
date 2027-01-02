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

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.lang3.StringUtils;
import org.zowe.apiml.util.ClassOrDefaultProxyUtils;

/**
 * This class allows to get a PassTicket from SAF. PassTickets are available only on z/OS. On another platform
 * {@link #generate(String, String)} and {@link #evaluate(String, String, String)} throw
 * {@link PassTicketsNotAvailableException}.
 */
@Slf4j
public class PassTicketService {

    static final String IRR_PASS_TICKET_CLASS = "com.ibm.eserver.zos.racf.IRRPassTicket";

    private final IRRPassTicket irrPassTicket;

    @SuppressWarnings("unchecked")
    public PassTicketService() {
        this.irrPassTicket = ClassOrDefaultProxyUtils.createProxy(IRRPassTicket.class,
            IRR_PASS_TICKET_CLASS, UnavailablePassTicket::new,
            new ClassOrDefaultProxyUtils.ByMethodName<>(
                "com.ibm.eserver.zos.racf.IRRPassTicketEvaluationException",
                IRRPassTicketEvaluationException.class, "getSafRc", "getRacfRc", "getRacfRsn"),
            new ClassOrDefaultProxyUtils.ByMethodName<>(
                "com.ibm.eserver.zos.racf.IRRPassTicketGenerationException",
                IRRPassTicketGenerationException.class, "getSafRc", "getRacfRc", "getRacfRsn"));
    }

    // IRRPassTicket is not thread-safe, must be synchronized
    public synchronized void evaluate(String userId, String applId, String passTicket) throws PassTicketException {
        validateUserIdAndApplId(userId, applId);
        irrPassTicket.evaluate(userId.toUpperCase(), applId.toUpperCase(), passTicket.toUpperCase());
    }

    // IRRPassTicket is not thread-safe, must be synchronized
    public synchronized String generate(String userId, String applId) throws PassTicketException {
        try {
            log.debug("Generating PassTicket for user: {} and applid: {}", userId, applId);
            validateUserIdAndApplId(userId, applId);
            var passTicket = irrPassTicket.generate(userId.toUpperCase(), applId.toUpperCase());
            log.debug("PassTicket generated. Last 15 characters of hash: {}",
                StringUtils.right(DigestUtils.sha256Hex(passTicket.substring(4)),15));
            return passTicket;
        } catch (RuntimeException e) {
            log.debug("Error during pass ticket generation, userId={}, applid={}, exception={}", userId, applId, e.getMessage(), e);
            throw e;
        }
    }

    public boolean isUsingSafImplementation() {
        ClassOrDefaultProxyUtils.ClassOrDefaultProxyState stateInterface = (ClassOrDefaultProxyUtils.ClassOrDefaultProxyState) irrPassTicket;
        return stateInterface.isUsingBaseImplementation();
    }

    private void validateUserIdAndApplId(String userId, String applId) throws ApplicationNameNotProvidedException, UsernameNotProvidedException {
        if (StringUtils.isBlank(applId)) {
           throw new ApplicationNameNotProvidedException();
        }

        if (StringUtils.isBlank(userId)) {
            throw new UsernameNotProvidedException();
        }
    }

    /**
     * Used when the z/OS class is missing. PassTickets exist only on z/OS and nothing can stand in for them,
     * so every request fails and says why. The class is public because the proxy calls it by reflection.
     */
    public static class UnavailablePassTicket implements IRRPassTicket {

        @Override
        public void evaluate(String userId, String applId, String passTicket) {
            throw new PassTicketsNotAvailableException();
        }

        @Override
        public String generate(String userId, String applId) {
            throw new PassTicketsNotAvailableException();
        }

    }

}
