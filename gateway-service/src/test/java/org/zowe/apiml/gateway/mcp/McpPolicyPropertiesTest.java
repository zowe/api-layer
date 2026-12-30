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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Configuration of the embedded policy engine (decision G5 of #5108): the policy is opt-in and
 * there is no policy file by default.
 */
class McpPolicyPropertiesTest {

    @Test
    void givenNoConfiguration_whenDefaultsAreUsed_thenThePolicyEngineIsOffAndHasNoFile() {
        McpPolicyProperties properties = McpPolicyProperties.defaults();

        assertFalse(properties.isEnabled());
        assertNull(properties.getFile());
    }

    @Test
    void givenTheSwitchOnAndAFile_whenConfigured_thenTheValuesAreKept() {
        McpPolicyProperties properties = new McpPolicyProperties(true, " /etc/zowe/mcp-policy.yml ");

        assertTrue(properties.isEnabled());
        assertEquals("/etc/zowe/mcp-policy.yml", properties.getFile());
    }

    @Test
    void givenTheSwitchOff_whenConfigured_thenTheSwitchStaysOff() {
        McpPolicyProperties properties = new McpPolicyProperties(false, "/etc/zowe/mcp-policy.yml");

        assertFalse(properties.isEnabled());
        assertEquals("/etc/zowe/mcp-policy.yml", properties.getFile());
    }

    @Test
    void givenABlankFile_whenConfigured_thenThereIsNoFile() {
        assertNull(new McpPolicyProperties(true, "   ").getFile());
        assertNull(new McpPolicyProperties(true, null).getFile());
    }

}
