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

import org.zowe.apiml.zosmock.Outcome;

/**
 * Converts outcomes of the mock into the structure the z/OS classes return.
 */
final class MockResults {

    private MockResults() {
    }

    static PlatformReturned of(Outcome outcome) {
        if (outcome == null) {
            return null;
        }
        PlatformReturned returned = new PlatformReturned();
        returned.success = false;
        returned.rc = -1;
        returned.errno = outcome.errno().number();
        returned.errno2 = outcome.errno2();
        returned.errnoMsg = outcome.errno().message();
        return returned;
    }

}
