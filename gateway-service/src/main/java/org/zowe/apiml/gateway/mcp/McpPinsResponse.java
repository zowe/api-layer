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
 * Response of the Gateway pins endpoint: the pins of the MCP tool definitions of this Gateway
 * instance (decision H2 of #5108).
 */
public record McpPinsResponse(
    @Schema(description = "Mode of the pinning of the MCP tool definitions: 'off', 'warn' or 'enforce'") String mode,
    @Schema(description = "ID of this Gateway instance; pins are kept per instance") String instanceId,
    @Schema(description = "The MCP tools and pins known to this Gateway instance, ordered by service ID and tool name; empty when the pinning is off") List<McpPinResponse> pins
) {
}
