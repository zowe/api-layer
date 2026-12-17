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

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Configuration of the MCP message parsing and method allow-list of MCP-enabled services.
 */
@Component
public class McpMessageProperties {

    /**
     * Largest request body (in bytes) accepted on a POST to an MCP-enabled service.
     */
    public static final int DEFAULT_MAX_REQUEST_BODY_SIZE = 1048576;

    /**
     * Methods allowed by default: every client-to-server request and notification of the MCP
     * specification 2025-11-25 ({@code ClientRequest} and {@code ClientNotification} of its
     * TypeScript schema). JSON-RPC responses never carry a method and always pass.
     */
    public static final List<String> DEFAULT_ALLOWED_METHODS = List.of(
        "initialize",
        "ping",
        McpMessageParser.METHOD_TOOLS_LIST,
        McpMessageParser.METHOD_TOOLS_CALL,
        "resources/list",
        "resources/read",
        "resources/templates/list",
        "resources/subscribe",
        "resources/unsubscribe",
        "prompts/list",
        "prompts/get",
        "completion/complete",
        "logging/setLevel",
        "tasks/get",
        "tasks/list",
        "tasks/result",
        "tasks/cancel",
        "notifications/initialized",
        "notifications/cancelled",
        "notifications/progress",
        "notifications/roots/list_changed",
        "notifications/tasks/status"
    );

    private final int maxRequestBodySize;
    private final Set<String> allowedMethods;

    public McpMessageProperties(
        @Value("${apiml.mcp.maxRequestBodySize:1048576}") int maxRequestBodySize,
        @Value("${apiml.mcp.allowedMethods:}") String allowedMethods
    ) {
        this.maxRequestBodySize = (maxRequestBodySize > 0) ? maxRequestBodySize : DEFAULT_MAX_REQUEST_BODY_SIZE;
        this.allowedMethods = parseAllowedMethods(allowedMethods);
    }

    /**
     * @return largest request body in bytes accepted on a POST to an MCP-enabled service
     */
    public int getMaxRequestBodySize() {
        return maxRequestBodySize;
    }

    /**
     * @return unmodifiable set of MCP methods allowed to reach an MCP-enabled service
     */
    public Set<String> getAllowedMethods() {
        return Collections.unmodifiableSet(allowedMethods);
    }

    /**
     * @param method JSON-RPC method of the message, may be {@code null}
     * @return {@code true} when the configured allow-list contains the method
     */
    public boolean isAllowed(String method) {
        return (method != null) && allowedMethods.contains(method);
    }

    private static Set<String> parseAllowedMethods(String allowedMethods) {
        Set<String> methods = new LinkedHashSet<>();
        if (StringUtils.isNotBlank(allowedMethods)) {
            for (String method : allowedMethods.split(",")) {
                String trimmed = method.trim();
                if (!trimmed.isEmpty()) {
                    methods.add(trimmed);
                }
            }
        }
        if (methods.isEmpty()) {
            methods.addAll(DEFAULT_ALLOWED_METHODS);
        }
        return methods;
    }

}
