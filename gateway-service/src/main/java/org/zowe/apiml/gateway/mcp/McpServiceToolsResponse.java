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

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * Response of the Gateway tools endpoint of an MCP-enabled service.
 */
public record McpServiceToolsResponse(
    @Schema(description = "The ID of the MCP-enabled service") String serviceId,
    @Schema(description = "The Gateway URL path of the service's MCP endpoint") String mcpPath,
    @Schema(description = "The source of the tools") String source,
    @Schema(description = "The MCP tools known to the Gateway") List<McpToolResponse> tools
) {
}
