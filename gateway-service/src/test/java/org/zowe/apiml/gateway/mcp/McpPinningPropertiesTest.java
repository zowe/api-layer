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

class McpPinningPropertiesTest {

    @Test
    void givenDefaults_whenConstructed_thenPinningIsOffWithTrustOnFirstUseAndNoFile() {
        McpPinningProperties properties = McpPinningProperties.defaults();

        assertEquals("off", properties.getMode());
        assertFalse(properties.isActive());
        assertFalse(properties.isWarn());
        assertFalse(properties.isEnforce());
        assertNull(properties.getFile());
        assertTrue(properties.isTrustOnFirstUse());
    }

    @Test
    void givenModes_whenConstructed_thenEveryDocumentedModeIsRecognized() {
        assertTrue(new McpPinningProperties("warn", null, true).isWarn());
        assertTrue(new McpPinningProperties("warn", null, true).isActive());
        assertFalse(new McpPinningProperties("warn", null, true).isEnforce());
        assertTrue(new McpPinningProperties("enforce", null, true).isEnforce());
        assertTrue(new McpPinningProperties("enforce", null, true).isActive());
        assertFalse(new McpPinningProperties("off", null, true).isActive());
    }

    @Test
    void givenModeWithBlankCaseAndUnknownValue_whenConstructed_thenItIsNormalizedOrDefaultsToOff() {
        assertEquals("enforce", new McpPinningProperties(" Enforce ", null, true).getMode());
        assertEquals("warn", new McpPinningProperties("WARN", null, true).getMode());
        assertFalse(new McpPinningProperties("", null, true).isActive());
        assertFalse(new McpPinningProperties(null, null, true).isActive());
        assertFalse(new McpPinningProperties("enforced", null, true).isActive());
    }

    @Test
    void givenBlankFile_whenConstructed_thenNoFileIsConfigured() {
        assertNull(new McpPinningProperties("warn", "   ", true).getFile());
        assertEquals("/var/pins/pins.json", new McpPinningProperties("warn", "/var/pins/pins.json", true).getFile());
    }

}
