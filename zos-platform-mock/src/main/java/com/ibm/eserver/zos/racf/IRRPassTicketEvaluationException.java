/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package com.ibm.eserver.zos.racf;

/**
 * Test double of the z/OS class of the same name: a PassTicket could not be evaluated.
 */
public class IRRPassTicketEvaluationException extends Exception {

    private static final long serialVersionUID = 1L;

    private final int safRc;
    private final int racfRc;
    private final int racfRsn;

    public IRRPassTicketEvaluationException(int safRc, int racfRc, int racfRsn) {
        super("SAF return code " + safRc + ", RACF return code " + racfRc + ", RACF reason code " + racfRsn);
        this.safRc = safRc;
        this.racfRc = racfRc;
        this.racfRsn = racfRsn;
    }

    public int getSafRc() {
        return safRc;
    }

    public int getRacfRc() {
        return racfRc;
    }

    public int getRacfRsn() {
        return racfRsn;
    }

}
