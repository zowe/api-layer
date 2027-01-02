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

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class JzosTest {

    /**
     * JZOS is not on the class path of the unit tests. The test with it is in the module zos-platform-mock.
     */
    @Test
    void givenNoJzos_thenZUtilIsEmpty() {
        assertTrue(Jzos.zUtil().isEmpty());
    }

}
