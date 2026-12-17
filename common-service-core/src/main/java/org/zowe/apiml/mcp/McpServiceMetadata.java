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

import org.apache.commons.lang3.StringUtils;
import org.springframework.cloud.client.ServiceInstance;

import java.util.Locale;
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

    /**
     * Onboarding custom metadata key with the Gateway URL path of the service's MCP endpoint,
     * for example {@code /mcpserver/api/v1/mcp}. The path must start with {@code /<serviceId>/}
     * (case-insensitive), otherwise it is ignored.
     */
    public static final String MCP_PATH = "apiml.mcp.path";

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

    /**
     * Resolves the Gateway URL path of the MCP endpoint of a service instance.
     *
     * @param serviceInstance service instance to inspect, may be {@code null}
     * @return the announced path when it starts with {@code /<serviceId>/}
     *     (case-insensitive), {@code null} when it is missing, blank or belongs to another service
     */
    public static String getMcpPath(ServiceInstance serviceInstance) {
        return (serviceInstance == null) ? null : getMcpPath(serviceInstance.getServiceId(), serviceInstance.getMetadata());
    }

    /**
     * Resolves the Gateway URL path of the MCP endpoint from service metadata.
     *
     * @param serviceId ID of the service the path must belong to, matched case-insensitively
     * @param metadata  service instance metadata, may be {@code null}
     * @return the announced path when it starts with {@code /<serviceId>/}
     *     (case-insensitive), {@code null} when it is missing, blank or belongs to another service
     */
    public static String getMcpPath(String serviceId, Map<String, String> metadata) {
        if ((metadata == null) || StringUtils.isBlank(serviceId)) {
            return null;
        }
        String path = metadata.get(MCP_PATH);
        if (StringUtils.isBlank(path)) {
            return null;
        }
        String prefix = "/" + serviceId.toLowerCase(Locale.ROOT) + "/";
        return path.toLowerCase(Locale.ROOT).startsWith(prefix) ? path : null;
    }

}
