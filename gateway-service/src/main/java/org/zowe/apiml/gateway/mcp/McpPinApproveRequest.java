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

/**
 * Request of the Gateway pins endpoint to approve the definition hash of an MCP tool.
 */
public record McpPinApproveRequest(
    @Schema(description = "The SHA-256 (hex) of the definition of the tool as currently listed; it must equal the definition the Gateway knows", requiredMode = Schema.RequiredMode.REQUIRED) String definitionSha256
) {
}
