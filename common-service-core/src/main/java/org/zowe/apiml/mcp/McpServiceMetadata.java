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

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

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

    /**
     * Onboarding custom metadata key opting a REST service in to MCP tools generated from its
     * OpenAPI document.
     */
    public static final String MCP_OPENAPI_ENABLED = "apiml.mcp.openapi.enabled";

    /**
     * Onboarding custom metadata key selecting the {@code apiml.apiInfo.<n>} entry whose
     * {@code swaggerUrl} provides the OpenAPI document of the generated tools. When missing the
     * first entry with a {@code swaggerUrl} is used.
     */
    public static final String MCP_OPENAPI_API_ID = "apiml.mcp.openapi.apiId";

    /**
     * Onboarding custom metadata key with the comma separated list of HTTP methods whose
     * operations are turned into MCP tools, for example {@code GET,POST}. Defaults to
     * {@value #DEFAULT_OPENAPI_METHOD}.
     */
    public static final String MCP_OPENAPI_METHODS = "apiml.mcp.openapi.methods";

    /**
     * Default HTTP method of the operations turned into MCP tools.
     */
    public static final String DEFAULT_OPENAPI_METHOD = "GET";

    /**
     * Prefix of the onboarding custom metadata keys that lower the workload limits of one MCP
     * tool of the service. The full key is
     * {@code apiml.mcp.limits.tools.<tool>.callsPerMinute} or
     * {@code apiml.mcp.limits.tools.<tool>.maxConcurrentCalls}, where {@code <tool>} is the
     * name of the tool as the service lists it. A service may only lower the Gateway limits;
     * a value above them is ignored.
     */
    public static final String MCP_LIMITS_TOOLS_PREFIX = "apiml.mcp.limits.tools.";

    /**
     * Property name of the per-tool calls-per-minute limit in the
     * {@value #MCP_LIMITS_TOOLS_PREFIX} metadata.
     */
    public static final String MCP_LIMITS_CALLS_PER_MINUTE = "callsPerMinute";

    /**
     * Property name of the per-tool concurrent-calls limit in the
     * {@value #MCP_LIMITS_TOOLS_PREFIX} metadata.
     */
    public static final String MCP_LIMITS_MAX_CONCURRENT_CALLS = "maxConcurrentCalls";

    private static final Set<String> OPENAPI_METHODS = Set.of(
        "GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS", "TRACE"
    );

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

    /**
     * Checks whether the given service instance opted in to MCP tools generated from its
     * OpenAPI document.
     *
     * @param serviceInstance service instance to inspect, may be {@code null}
     * @return {@code true} when the instance metadata has {@value #MCP_OPENAPI_ENABLED} set to
     *     {@code true} (case-insensitive), {@code false} otherwise
     */
    public static boolean isOpenApiEnabled(ServiceInstance serviceInstance) {
        return (serviceInstance != null) && isOpenApiEnabled(serviceInstance.getMetadata());
    }

    /**
     * Checks whether the given metadata opted in to MCP tools generated from an OpenAPI
     * document.
     *
     * @param metadata service instance metadata, may be {@code null}
     * @return {@code true} when the metadata has {@value #MCP_OPENAPI_ENABLED} set to
     *     {@code true} (case-insensitive), {@code false} otherwise
     */
    public static boolean isOpenApiEnabled(Map<String, String> metadata) {
        return (metadata != null) && Boolean.parseBoolean(metadata.get(MCP_OPENAPI_ENABLED));
    }

    /**
     * Resolves the {@code apiId} of the {@code apiml.apiInfo} entry that provides the OpenAPI
     * document of the service.
     *
     * @param metadata service instance metadata, may be {@code null}
     * @return the configured API ID, {@code null} when missing or blank
     */
    public static String getOpenApiApiId(Map<String, String> metadata) {
        if (metadata == null) {
            return null;
        }
        String apiId = metadata.get(MCP_OPENAPI_API_ID);
        return StringUtils.isBlank(apiId) ? null : apiId.trim();
    }

    /**
     * Resolves the HTTP methods whose operations are turned into MCP tools.
     *
     * @param metadata service instance metadata, may be {@code null}
     * @return upper-cased HTTP methods in declaration order; {@code GET} when the metadata is
     *     missing, blank or lists no supported method
     */
    public static Set<String> getOpenApiMethods(Map<String, String> metadata) {
        if (metadata == null) {
            return Set.of(DEFAULT_OPENAPI_METHOD);
        }
        String configured = metadata.get(MCP_OPENAPI_METHODS);
        if (StringUtils.isBlank(configured)) {
            return Set.of(DEFAULT_OPENAPI_METHOD);
        }
        Set<String> methods = new LinkedHashSet<>();
        for (String token : configured.split(",")) {
            String method = token.trim().toUpperCase(Locale.ROOT);
            if (OPENAPI_METHODS.contains(method)) {
                methods.add(method);
            }
        }
        return methods.isEmpty() ? Set.of(DEFAULT_OPENAPI_METHOD) : Collections.unmodifiableSet(methods);
    }

}
