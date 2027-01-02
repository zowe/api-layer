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

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SafPlatformClassFactoryTest {

    private final SafPlatformClassFactory factory = new SafPlatformClassFactory();

    /**
     * The z/OS classes are not on the class path of the unit tests. The tests with them are in the module
     * zos-platform-mock.
     */
    @Nested
    class WithoutThePlatformClasses {

        @Test
        void thereIsNoReplacementOfThePlatformUser() {
            ClassNotFoundException e = assertThrows(ClassNotFoundException.class, factory::getPlatformUser);
            assertEquals(SafPlatformClassFactory.PLATFORM_USER_CLASS, e.getMessage());
            assertThrows(ClassNotFoundException.class, factory::getPlatformUserClass);
        }

        @Test
        void thereIsNoReplacementOfThePlatformReturned() {
            ClassNotFoundException e = assertThrows(ClassNotFoundException.class, factory::getPlatformReturnedClass);
            assertEquals(SafPlatformClassFactory.PLATFORM_RETURNED_CLASS, e.getMessage());
        }

    }

}
