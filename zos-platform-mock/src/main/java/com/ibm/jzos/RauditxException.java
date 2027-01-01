/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package com.ibm.jzos;

/**
 * Test double of the JZOS class of the same name: the audit record could not be written.
 */
public class RauditxException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int safReturnCode;
    private final int racfReturnCode;
    private final int racfReasonCode;

    public RauditxException(int safReturnCode, int racfReturnCode, int racfReasonCode) {
        super("SAF return code " + safReturnCode + ", RACF return code " + racfReturnCode
            + ", RACF reason code " + racfReasonCode);
        this.safReturnCode = safReturnCode;
        this.racfReturnCode = racfReturnCode;
        this.racfReasonCode = racfReasonCode;
    }

    public int getSafReturnCode() {
        return safReturnCode;
    }

    public int getRacfReturnCode() {
        return racfReturnCode;
    }

    public int getRacfReasonCode() {
        return racfReasonCode;
    }

}
