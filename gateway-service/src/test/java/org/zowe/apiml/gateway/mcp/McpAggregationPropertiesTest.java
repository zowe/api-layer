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

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpAggregationPropertiesTest {

    private static McpAggregationProperties properties(
        boolean enabled,
        Duration sessionTimeout,
        int maxSessions,
        String separator,
        Duration backendTimeout
    ) {
        return new McpAggregationProperties(enabled, sessionTimeout, maxSessions, separator, backendTimeout);
    }

    @Test
    void givenDefaults_whenReading_thenDocumentedDefaultsAreReported() {
        McpAggregationProperties defaults = McpAggregationProperties.defaults();

        assertFalse(defaults.isEnabled());
        assertEquals(Duration.ofMinutes(30), defaults.getSessionTimeout());
        assertEquals(1000, defaults.getMaxSessions());
        assertEquals("__", defaults.getSeparator());
        assertEquals(Duration.ofSeconds(10), defaults.getBackendTimeout());
    }

    @Test
    void givenConfiguredValues_whenReading_thenConfiguredValuesAreReported() {
        McpAggregationProperties configured = properties(
            true, Duration.ofMinutes(5), 25, "-", Duration.ofSeconds(3));

        assertTrue(configured.isEnabled());
        assertEquals(Duration.ofMinutes(5), configured.getSessionTimeout());
        assertEquals(25, configured.getMaxSessions());
        assertEquals("-", configured.getSeparator());
        assertEquals(Duration.ofSeconds(3), configured.getBackendTimeout());
    }

    @Test
    void givenMissingOrNonPositiveValues_whenReading_thenDefaultsAreUsed() {
        McpAggregationProperties invalid = properties(false, null, 0, "  ", null);

        assertEquals(Duration.ofMinutes(30), invalid.getSessionTimeout());
        assertEquals(1000, invalid.getMaxSessions());
        assertEquals("__", invalid.getSeparator());
        assertEquals(Duration.ofSeconds(10), invalid.getBackendTimeout());

        McpAggregationProperties negative = properties(false, Duration.ofSeconds(-1), -5, "", Duration.ZERO);

        assertEquals(Duration.ofMinutes(30), negative.getSessionTimeout());
        assertEquals(1000, negative.getMaxSessions());
        assertEquals("__", negative.getSeparator());
        assertEquals(Duration.ofSeconds(10), negative.getBackendTimeout());
    }

}
