/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml;

import org.junit.jupiter.api.Test;
import org.zowe.apiml.extension.ExtensionsLoader;

import static org.junit.jupiter.api.Assertions.assertTrue;

class ApimlApplicationTest {

    @Test
    void registersExtensionsLoaderListener() {
        var application = ApimlApplication.createSpringApplication();

        assertTrue(application.getListeners().stream().anyMatch(ExtensionsLoader.class::isInstance));
    }

}
