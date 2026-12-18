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
 * Response of the Gateway pins endpoint to an approved or removed pin: the state of the pin after
 * the change.
 */
public record McpPinChangeResponse(
    @Schema(description = "The ID of the MCP-enabled service (lower case)") String serviceId,
    @Schema(description = "The name of the tool") String tool,
    @Schema(description = "The SHA-256 of the canonical JSON of the pinned tool definition (lower-case hex); null when the tool has no pin") String pinnedSha256,
    @Schema(description = "The SHA-256 of the canonical JSON of the definition the Gateway currently knows (lower-case hex); null when the Gateway never saw the tool in a tools/list response") String currentSha256,
    @Schema(description = "Pin status of the tool after the change: 'pinned', 'changed' or 'unpinned'") String status,
    @Schema(description = "True only when the pin file was written; false when no pin file is configured or the file could not be written (the change is then kept in memory of this instance only)") boolean persisted
) {

    /**
     * Converts the outcome of a change of a pin into the response entry.
     *
     * @param change outcome of the change
     * @return response entry of the changed pin
     */
    public static McpPinChangeResponse of(McpToolPinning.PinChange change) {
        McpToolPinning.Pin pin = change.pin();
        return new McpPinChangeResponse(pin.serviceId(), pin.tool(), pin.pinnedSha256(), pin.currentSha256(),
            pin.status(), change.persisted());
    }

}
