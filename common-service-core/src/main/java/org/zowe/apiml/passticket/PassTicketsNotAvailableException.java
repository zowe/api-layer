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

/**
 * Exception thrown when a PassTicket is requested or evaluated on a platform without PassTickets.
 */
public class PassTicketsNotAvailableException extends PassTicketException {

    public PassTicketsNotAvailableException() {
        super("PassTickets are not available. The class " + PassTicketService.IRR_PASS_TICKET_CLASS
            + " was not found; PassTickets require z/OS.");
    }

}
