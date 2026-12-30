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

class McpOpenApiPropertiesTest {

    @Test
    void givenDefaults_whenReading_thenDocumentedCacheTtlIsReported() {
        assertEquals(Duration.ofMinutes(10), McpOpenApiProperties.defaults().getCacheTtl());
    }

    @Test
    void givenConfiguredCacheTtl_whenReading_thenConfiguredValueIsReported() {
        assertEquals(Duration.ofSeconds(45), new McpOpenApiProperties(Duration.ofSeconds(45)).getCacheTtl());
    }

    @Test
    void givenMissingOrNonPositiveCacheTtl_whenReading_thenTheDefaultIsUsed() {
        assertEquals(Duration.ofMinutes(10), new McpOpenApiProperties(null).getCacheTtl());
        assertEquals(Duration.ofMinutes(10), new McpOpenApiProperties(Duration.ZERO).getCacheTtl());
        assertEquals(Duration.ofMinutes(10), new McpOpenApiProperties(Duration.ofSeconds(-1)).getCacheTtl());
    }

}
