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
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpLimitsPropertiesTest {

    @Test
    void givenNoConfiguration_whenDefaults_thenTheLimitsAreOff() {
        McpLimitsProperties properties = McpLimitsProperties.defaults();

        assertFalse(properties.isEnabled());
        assertEquals(60, properties.getCallsPerMinute());
        assertEquals(10, properties.getMaxConcurrentCalls());
    }

    @Test
    void givenPositiveValues_whenConfigured_thenTheValuesAreUsed() {
        McpLimitsProperties properties = new McpLimitsProperties(true, 5, 2);

        assertTrue(properties.isEnabled());
        assertEquals(5, properties.getCallsPerMinute());
        assertEquals(2, properties.getMaxConcurrentCalls());
    }

    @Test
    void givenNonPositiveValues_whenConfigured_thenTheDefaultsAreUsed() {
        McpLimitsProperties properties = new McpLimitsProperties(true, 0, -1);

        assertEquals(60, properties.getCallsPerMinute());
        assertEquals(10, properties.getMaxConcurrentCalls());
    }

}
