/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.model;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * Response of the API Catalog MCP tools endpoint of a service.
 * <p>
 * {@code source} tells where the tools come from: {@value #SOURCE_CATALOG_DISCOVERY} when the
 * Catalog discovered them itself with the technical user, {@value #SOURCE_GATEWAY_REGISTRY} when
 * they come from the Gateway registry (discovery switched off) and {@value #SOURCE_UNAVAILABLE}
 * when the service does not announce an MCP endpoint path.
 */
public record McpServiceToolsResponse(
    @Schema(description = "The ID of the service") String serviceId,
    @Schema(description = "The source of the tools: catalog-discovery, gateway-registry or unavailable") String source,
    @Schema(description = "User id of the technical user the Catalog discovered the tools as") String discoveredAs,
    @Schema(description = "Time of the last successful discovery (ISO-8601)", type = "string", format = "date-time") String lastRefresh,
    @Schema(description = "Short reason of the last failed refresh, null when the last refresh succeeded") String error,
    @Schema(description = "The MCP tools of the service") List<McpCatalogTool> tools
) {

    /**
     * Tools discovered by the API Catalog itself with the technical user.
     */
    public static final String SOURCE_CATALOG_DISCOVERY = "catalog-discovery";

    /**
     * Tools provided by the Gateway MCP tools registry endpoint.
     */
    public static final String SOURCE_GATEWAY_REGISTRY = "gateway-registry";

    /**
     * No tools can be provided because the service does not announce an MCP endpoint path.
     */
    public static final String SOURCE_UNAVAILABLE = "unavailable";

}
