/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package com.ibm.os390.security;

/**
 * Test double of the z/OS class of the same name: the result of a failed platform security call.
 */
@SuppressWarnings("squid:S1104") // public fields mirror the z/OS class
public class PlatformReturned {

    public boolean success;
    public int rc;
    public int errno;
    public int errno2;
    public String errnoMsg;
    public String stringRet;
    public Object objectRet;

    @Override
    public String toString() {
        return "PlatformReturned{success=" + success + ", rc=" + rc + ", errno=" + errno
            + ", errno2=0x" + Integer.toHexString(errno2) + ", errnoMsg=" + errnoMsg + "}";
    }

}
