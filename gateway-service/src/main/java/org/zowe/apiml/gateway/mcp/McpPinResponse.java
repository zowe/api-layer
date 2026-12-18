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
 * One MCP tool and its pin as returned by the Gateway pins endpoint.
 */
public record McpPinResponse(
    @Schema(description = "The ID of the MCP-enabled service (lower case)") String serviceId,
    @Schema(description = "The name of the tool") String tool,
    @Schema(description = "The SHA-256 of the canonical JSON of the pinned tool definition (lower-case hex); null when the tool has no pin") String pinnedSha256,
    @Schema(description = "The SHA-256 of the canonical JSON of the definition the Gateway currently knows (lower-case hex); null when the Gateway never saw the tool in a tools/list response") String currentSha256,
    @Schema(description = "Pin status of the tool: 'pinned' (the definition matches its pin), 'changed' (it differs from its pin, or the tool is not listed and the pin cannot be verified) or 'unpinned' (the tool has no pin)") String status
) {

    /**
     * Converts a pin of the pinning into the response entry.
     *
     * @param pin pin of the tool
     * @return response entry of the pin
     */
    public static McpPinResponse of(McpToolPinning.Pin pin) {
        return new McpPinResponse(pin.serviceId(), pin.tool(), pin.pinnedSha256(), pin.currentSha256(),
            pin.status());
    }

}
