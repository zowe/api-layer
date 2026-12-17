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

import java.util.Locale;
import java.util.Objects;

/**
 * One backend MCP server aggregated by the Gateway: an MCP-enabled service registered as UP with
 * a valid {@code apiml.mcp.path}.
 *
 * @param serviceId ID of the service in lower case, used as the prefix of the aggregated tool
 *                  names
 * @param path      Gateway URL path of the MCP endpoint of the service ({@code apiml.mcp.path}),
 *                  starting with {@code /<serviceId>/}
 */
public record McpAggregationBackend(String serviceId, String path) {

    public McpAggregationBackend {
        Objects.requireNonNull(serviceId, "serviceId");
        Objects.requireNonNull(path, "path");
        serviceId = serviceId.toLowerCase(Locale.ROOT);
    }

}
