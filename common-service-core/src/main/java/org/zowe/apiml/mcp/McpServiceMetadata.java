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

import org.springframework.cloud.client.ServiceInstance;

import java.util.Map;

/**
 * Resolves MCP-specific metadata of service instances.
 */
public final class McpServiceMetadata {

    /**
     * Onboarding custom metadata key marking a service as MCP-enabled.
     */
    public static final String MCP_ENABLED = "apiml.mcp.enabled";

    /** Set to oidc when the MCP service validates its own Bearer access tokens. */
    public static final String MCP_AUTHENTICATION = "apiml.mcp.authentication";

    private McpServiceMetadata() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * Checks whether the given service instance is MCP-enabled.
     *
     * @param serviceInstance service instance to inspect, may be {@code null}
     * @return {@code true} when the instance metadata has {@value #MCP_ENABLED} set to {@code true}
     *     (case-insensitive), {@code false} otherwise
     */
    public static boolean isMcpEnabled(ServiceInstance serviceInstance) {
        return (serviceInstance != null) && isMcpEnabled(serviceInstance.getMetadata());
    }

    /**
     * Checks whether the given metadata marks a service as MCP-enabled.
     *
     * @param metadata service instance metadata, may be {@code null}
     * @return {@code true} when the metadata has {@value #MCP_ENABLED} set to {@code true}
     *     (case-insensitive), {@code false} otherwise
     */
    public static boolean isMcpEnabled(Map<String, String> metadata) {
        return (metadata != null) && Boolean.parseBoolean(metadata.get(MCP_ENABLED));
    }

}
