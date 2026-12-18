/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.mcp;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpAuthorizationPropertiesTest {

    @Test
    void givenDisabledSwitch_whenBuilt_thenDisabled() {
        assertFalse(new McpAuthorizationProperties(false).isEnabled());
    }

    @Test
    void givenEnabledSwitch_whenBuilt_thenEnabled() {
        assertTrue(new McpAuthorizationProperties(true).isEnabled());
    }

}
