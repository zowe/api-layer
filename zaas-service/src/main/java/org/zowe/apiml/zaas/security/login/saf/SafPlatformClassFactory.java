/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.zaas.security.login.saf;

import org.zowe.apiml.util.ClassOrDefaultProxyUtils;

/**
 * Provides the z/OS classes that verify and change a password in SAF. The classes exist only on z/OS; there is
 * no replacement for them, so SAF authentication cannot be used on another platform.
 */
public class SafPlatformClassFactory implements PlatformClassFactory {

    static final String PLATFORM_USER_CLASS = "com.ibm.os390.security.PlatformUser";
    static final String PLATFORM_RETURNED_CLASS = "com.ibm.os390.security.PlatformReturned";

    @Override
    public Class<?> getPlatformUserClass() throws ClassNotFoundException {
        return getPlatformUser().getClass();
    }

    @Override
    public Class<?> getPlatformReturnedClass() throws ClassNotFoundException {
        return Class.forName(PLATFORM_RETURNED_CLASS);
    }

    @Override
    public Object getPlatformUser() throws ClassNotFoundException {
        // fail with the name of the missing class instead of the message of the proxy
        Class.forName(PLATFORM_USER_CLASS);
        return ClassOrDefaultProxyUtils.createProxy(PlatformUser.class, PLATFORM_USER_CLASS, () -> {
            throw new IllegalStateException("The class " + PLATFORM_USER_CLASS + " cannot be used");
        });
    }

}
