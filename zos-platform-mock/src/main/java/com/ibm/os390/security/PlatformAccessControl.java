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
public final class PlatformAccessControl {

    public static final int READ = 1;
    public static final int UPDATE = 2;
    public static final int CONTROL = 3;
    public static final int ALTER = 4;

    private PlatformAccessControl() {
    }

    /**
     * @return {@code null} when the user has the access, otherwise the failure
     */
    public static PlatformReturned checkPermission(String userid, String resourceType, String resourceName, int accessLevel) {
        return MockResults.of(ZosMock.get().security().checkPermission(userid, resourceType, resourceName, accessLevel));
    }

}
