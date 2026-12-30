/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.mcp;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.ServiceInstance;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpServiceMetadataTest {

    private static ServiceInstance instanceWithMetadata(Map<String, String> metadata) {
        return new DefaultServiceInstance("instance", "service", "localhost", 1234, true, metadata);
    }

    @Test
    void givenMetadataWithEnabledTrue_whenChecking_thenReturnTrue() {
        Map<String, String> metadata = new HashMap<>();
        metadata.put(McpServiceMetadata.MCP_ENABLED, "true");

        assertTrue(McpServiceMetadata.isMcpEnabled(instanceWithMetadata(metadata)));
    }

    @Test
    void givenMetadataWithEnabledTrueInDifferentCase_whenChecking_thenReturnTrue() {
        Map<String, String> metadata = new HashMap<>();
        metadata.put(McpServiceMetadata.MCP_ENABLED, "TrUe");

        assertTrue(McpServiceMetadata.isMcpEnabled(instanceWithMetadata(metadata)));
    }

    @Test
    void givenMetadataWithEnabledFalse_whenChecking_thenReturnFalse() {
        Map<String, String> metadata = new HashMap<>();
        metadata.put(McpServiceMetadata.MCP_ENABLED, "false");

        assertFalse(McpServiceMetadata.isMcpEnabled(instanceWithMetadata(metadata)));
    }

    @Test
    void givenMetadataWithoutMcpKey_whenChecking_thenReturnFalse() {
        Map<String, String> metadata = new HashMap<>();
        metadata.put("apiml.lb.type", "authentication");

        assertFalse(McpServiceMetadata.isMcpEnabled(instanceWithMetadata(metadata)));
    }

    @Test
    void givenMetadataWithMcpKeyKeyDiffersInCase_whenChecking_thenReturnFalse() {
        Map<String, String> metadata = new HashMap<>();
        metadata.put("APIML.MCP.ENABLED", "true");

        assertFalse(McpServiceMetadata.isMcpEnabled(instanceWithMetadata(metadata)));
    }

    @Test
    void givenInstanceWithNullMetadata_whenChecking_thenReturnFalse() {
        assertFalse(McpServiceMetadata.isMcpEnabled(instanceWithMetadata(null)));
    }

    @Test
    void givenNullInstance_whenChecking_thenReturnFalse() {
        assertFalse(McpServiceMetadata.isMcpEnabled((ServiceInstance) null));
    }

    @Test
    void givenPathWithOwnServicePrefix_whenGettingMcpPath_thenReturnPath() {
        Map<String, String> metadata = new HashMap<>();
        metadata.put(McpServiceMetadata.MCP_PATH, "/service/api/v1/mcp");

        assertEquals("/service/api/v1/mcp", McpServiceMetadata.getMcpPath(instanceWithMetadata(metadata)));
        assertEquals("/service/api/v1/mcp", McpServiceMetadata.getMcpPath("service", metadata));
    }

    @Test
    void givenPathWithOwnServicePrefixInDifferentCase_whenGettingMcpPath_thenReturnPath() {
        Map<String, String> metadata = new HashMap<>();
        metadata.put(McpServiceMetadata.MCP_PATH, "/SERVICE/api/v1/mcp");

        assertEquals("/SERVICE/api/v1/mcp", McpServiceMetadata.getMcpPath("Service", metadata));
    }

    @Test
    void givenPathWithOtherServicePrefix_whenGettingMcpPath_thenReturnNull() {
        Map<String, String> metadata = new HashMap<>();
        metadata.put(McpServiceMetadata.MCP_PATH, "/other/api/v1/mcp");
        metadata.put("apiml.mcp.path.other", "/service/api/v1/mcp");

        assertNull(McpServiceMetadata.getMcpPath("service", metadata));
    }

    @Test
    void givenPathPrefixWithoutSeparator_whenGettingMcpPath_thenReturnNull() {
        Map<String, String> metadata = new HashMap<>();
        metadata.put(McpServiceMetadata.MCP_PATH, "/service2/api/v1/mcp");
        assertNull(McpServiceMetadata.getMcpPath("service", metadata));

        metadata.put(McpServiceMetadata.MCP_PATH, "/service");
        assertNull(McpServiceMetadata.getMcpPath("service", metadata));
    }

    @Test
    void givenMissingPath_whenGettingMcpPath_thenReturnNull() {
        Map<String, String> metadata = new HashMap<>();
        metadata.put(McpServiceMetadata.MCP_ENABLED, "true");

        assertNull(McpServiceMetadata.getMcpPath("service", metadata));
    }

    @Test
    void givenBlankPath_whenGettingMcpPath_thenReturnNull() {
        Map<String, String> metadata = new HashMap<>();
        metadata.put(McpServiceMetadata.MCP_PATH, "   ");

        assertNull(McpServiceMetadata.getMcpPath("service", metadata));
    }

    @Test
    void givenNullInstanceOrMetadata_whenGettingMcpPath_thenReturnNull() {
        assertNull(McpServiceMetadata.getMcpPath((ServiceInstance) null));
        assertNull(McpServiceMetadata.getMcpPath("service", null));
        assertNull(McpServiceMetadata.getMcpPath(null, Map.of(McpServiceMetadata.MCP_PATH, "/service/api/v1/mcp")));
    }

    @Test
    void givenMetadataWithOpenApiEnabledTrue_whenChecking_thenReturnTrue() {
        Map<String, String> metadata = new HashMap<>();
        metadata.put(McpServiceMetadata.MCP_OPENAPI_ENABLED, "TrUe");

        assertTrue(McpServiceMetadata.isOpenApiEnabled(instanceWithMetadata(metadata)));
    }

    @Test
    void givenMetadataWithoutOpenApiEnabled_whenChecking_thenReturnFalse() {
        assertFalse(McpServiceMetadata.isOpenApiEnabled((ServiceInstance) null));
        assertFalse(McpServiceMetadata.isOpenApiEnabled(instanceWithMetadata(null)));
        assertFalse(McpServiceMetadata.isOpenApiEnabled(Map.of(McpServiceMetadata.MCP_ENABLED, "true")));
        assertFalse(McpServiceMetadata.isOpenApiEnabled(Map.of(McpServiceMetadata.MCP_OPENAPI_ENABLED, "false")));
    }

    @Test
    void givenOpenApiApiId_whenResolving_thenTrimmedValueIsReturned() {
        assertEquals("zowe.apiml.persons",
            McpServiceMetadata.getOpenApiApiId(Map.of(McpServiceMetadata.MCP_OPENAPI_API_ID, "  zowe.apiml.persons ")));
        assertNull(McpServiceMetadata.getOpenApiApiId(Map.of(McpServiceMetadata.MCP_OPENAPI_API_ID, "  ")));
        assertNull(McpServiceMetadata.getOpenApiApiId(Map.of()));
        assertNull(McpServiceMetadata.getOpenApiApiId(null));
    }

    @Test
    void givenOpenApiMethods_whenResolving_thenDefaultIsGet() {
        assertEquals(java.util.Set.of("GET"), McpServiceMetadata.getOpenApiMethods(null));
        assertEquals(java.util.Set.of("GET"), McpServiceMetadata.getOpenApiMethods(Map.of()));
        assertEquals(java.util.Set.of("GET"),
            McpServiceMetadata.getOpenApiMethods(Map.of(McpServiceMetadata.MCP_OPENAPI_METHODS, " ")));
        assertEquals(java.util.Set.of("GET"),
            McpServiceMetadata.getOpenApiMethods(Map.of(McpServiceMetadata.MCP_OPENAPI_METHODS, "FOO,BAR")));
    }

    @Test
    void givenOpenApiMethodsList_whenResolving_thenKnownMethodsAreUpperCasedInOrder() {
        assertEquals(java.util.List.of("GET", "POST", "PATCH"),
            java.util.List.copyOf(McpServiceMetadata.getOpenApiMethods(
                Map.of(McpServiceMetadata.MCP_OPENAPI_METHODS, " get , PoSt,unknown,PATCH "))));
    }

}
