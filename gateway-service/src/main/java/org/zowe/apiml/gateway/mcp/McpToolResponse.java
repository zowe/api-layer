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

import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One MCP tool of a service as returned by the Gateway tools endpoint.
 */
public record McpToolResponse(
    @Schema(description = "The name of the tool") String name,
    @Schema(description = "The human-readable title of the tool") String title,
    @Schema(description = "The description of the tool") String description,
    @Schema(description = "The JSON Schema of the tool input as announced by the server", type = "object") Object inputSchema,
    @Schema(description = "The SHA-256 of the canonical JSON of the input schema (lower-case hex)") String inputSchemaSha256,
    @Schema(description = "The SHA-256 of the canonical JSON of the tool definition: the name, title, description, input schema, output schema and annotations of the tool as listed (lower-case hex)") String definitionSha256,
    @Schema(description = "Pin status of the tool definition: 'pinned' (the definition matches its pin), 'changed' (it differs from its pin), 'unpinned' (the tool has no pin and is not pinned on first sight) or 'off' (pinning is off)") String pinStatus,
    @Schema(description = "The time the tool was last seen in a tools/list response (ISO-8601)", type = "string", format = "date-time") String lastSeen
) {

    /**
     * Converts a stored tool into the response entry. The schema is converted into a plain JSON
     * tree so that it is serialized by any JSON mapper of the HTTP layer.
     *
     * @param tool         tool stored in the Gateway registry
     * @param objectMapper mapper used to parse the schema JSON
     * @param pinStatus    pin status of the tool definition
     * @return response entry of the tool
     */
    public static McpToolResponse of(McpTool tool, ObjectMapper objectMapper, String pinStatus) {
        Object schema = (tool.inputSchema() == null) ? null : objectMapper.convertValue(tool.inputSchema(), Object.class);
        return new McpToolResponse(
            tool.name(),
            tool.title(),
            tool.description(),
            schema,
            tool.inputSchemaHash(),
            tool.definitionHash(),
            pinStatus,
            (tool.lastSeen() == null) ? null : tool.lastSeen().toString()
        );
    }

}
