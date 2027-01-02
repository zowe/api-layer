/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.eurekaservice.client.impl;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DefaultCustomMetadataHelperTest {

    @Test
    void givenZosWithoutJzos_whenUpdate_thenZosMetadataAreLeftOut() {
        DefaultCustomMetadataHelper helper = new DefaultCustomMetadataHelper() {
            @Override
            protected boolean isRunningOnZos() {
                return true;
            }
        };
        Map<String, Object> metadata = new HashMap<>();

        helper.update(metadata);

        assertEquals(Map.of("os.name", System.getProperty("os.name")), metadata);
    }

}
