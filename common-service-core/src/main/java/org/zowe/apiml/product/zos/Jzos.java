/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.product.zos;

import lombok.experimental.UtilityClass;
import org.zowe.apiml.util.ClassOrDefaultProxyUtils;

import java.util.Optional;

/**
 * Access to JZOS, the z/OS Java library that provides information about the system and the job. JZOS exists
 * only on z/OS and has no replacement on another platform.
 */
@UtilityClass
public class Jzos {

    public static final String ZUTIL_CLASS = "com.ibm.jzos.ZUtil";

    /**
     * @return {@link ZUtil} of the platform, or empty when the class is not available
     */
    public static Optional<ZUtil> zUtil() {
        try {
            Class.forName(ZUTIL_CLASS);
        } catch (ClassNotFoundException e) {
            return Optional.empty();
        }
        return Optional.of(ClassOrDefaultProxyUtils.createProxy(ZUtil.class, ZUTIL_CLASS, () -> {
            throw new IllegalStateException("The class " + ZUTIL_CLASS + " cannot be used");
        }));
    }

}
