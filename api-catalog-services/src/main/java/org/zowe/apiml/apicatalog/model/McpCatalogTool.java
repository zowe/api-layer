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

/**
 * One MCP tool as returned by the API Catalog MCP tools endpoint.
 */
public record McpCatalogTool(
    @Schema(description = "The name of the tool") String name,
    @Schema(description = "The human-readable title of the tool") String title,
    @Schema(description = "The description of the tool") String description,
    @Schema(description = "The JSON Schema of the tool input as announced by the server", type = "object") Object inputSchema
) {
}
