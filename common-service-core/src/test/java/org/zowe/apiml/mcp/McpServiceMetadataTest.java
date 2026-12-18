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

import static org.junit.jupiter.api.Assertions.assertFalse;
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

}
