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

class McpPropertiesTest {

    @Test
    void givenIssuerConfigured_whenChecking_thenIssuerIsReported() {
        McpProperties properties = new McpProperties("https://idp.example.com/realm", "https://gateway.example.com:7554");

        assertTrue(properties.isIssuerConfigured());
        assertEquals("https://idp.example.com/realm", properties.getIssuer());
    }

    @Test
    void givenBlankIssuer_whenChecking_thenIssuerIsNotConfigured() {
        assertFalse(new McpProperties("  ", "https://gateway.example.com:7554").isIssuerConfigured());
        assertFalse(new McpProperties("", "https://gateway.example.com:7554").isIssuerConfigured());
        assertFalse(new McpProperties(null, "https://gateway.example.com:7554").isIssuerConfigured());
    }

    @Test
    void givenExternalUrlWithTrailingSlash_whenBuildingResourceUrl_thenNoDoubleSlash() {
        McpProperties properties = new McpProperties("https://idp.example.com", "https://gateway.example.com:7554/");

        assertEquals("https://gateway.example.com:7554/mcp/api/v1/tools",
            properties.getResourceUrl("mcp", "/api/v1/tools"));
        assertEquals("https://gateway.example.com:7554/mcp", properties.getResourceUrl("mcp", ""));
    }

    @Test
    void givenRequestPath_whenBuildingMetadataUrl_thenInsertsWellKnownPrefix() {
        McpProperties properties = new McpProperties("https://idp.example.com", "https://gateway.example.com:7554");

        assertEquals("https://gateway.example.com:7554/.well-known/oauth-protected-resource/mcp/api/v1/tools",
            properties.getMetadataUrlForRequestPath("/mcp/api/v1/tools"));
    }

    @Test
    void givenRoutePath_whenBuildingMetadataPath_thenInsertsServiceId() {
        McpProperties properties = new McpProperties("https://idp.example.com", "https://gateway.example.com:7554");

        assertEquals("/.well-known/oauth-protected-resource/mcp/api/v1/tools",
            properties.getMetadataPath("mcp", "/api/v1/tools"));
        assertEquals("/.well-known/oauth-protected-resource/mcp",
            properties.getMetadataPath("mcp", ""));
    }

}
