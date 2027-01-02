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

import org.zowe.apiml.zosmock.ZosMock;

/**
 * Test double of the z/OS class of the same name. It answers from the scenario of the z/OS platform mock.
 */
public final class PlatformUser {

    private PlatformUser() {
    }

    /**
     * @return {@code null} when the password is valid, otherwise the failure
     */
    public static PlatformReturned authenticate(String userid, String password) {
        return MockResults.of(ZosMock.get().security().authenticate(userid, password));
    }

    /**
     * @return {@code null} when the password was changed, otherwise the failure
     */
    public static PlatformReturned changePassword(String userid, String oldPassword, String newPassword) {
        return MockResults.of(ZosMock.get().security().changePassword(userid, oldPassword, newPassword));
    }

}
