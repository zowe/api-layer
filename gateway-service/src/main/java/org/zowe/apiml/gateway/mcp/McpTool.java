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

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

/**
 * One tool known to the Gateway from a {@code tools/list} response of an MCP-enabled service.
 *
 * @param name             name of the tool
 * @param title            human-readable title of the tool, {@code null} when the server does not declare one
 * @param description      description of the tool, {@code null} when the server does not declare one
 * @param inputSchema      the tool's {@code inputSchema} JSON as received, {@code null} when the server does not declare one
 * @param inputSchemaHash  SHA-256 (lower-case hex) of the canonical JSON of the tool's {@code inputSchema}
 * @param definitionHash   SHA-256 (lower-case hex) of the canonical JSON of the tool definition (decision G2 of
 *                         #5108): the {@code name}, {@code title}, {@code description}, {@code inputSchema},
 *                         {@code outputSchema} and {@code annotations} of the tool as listed, a field the server does
 *                         not declare being {@code null}
 * @param lastSeen         time the tool was last seen in a {@code tools/list} response
 */
public record McpTool(
    String name,
    String title,
    String description,
    JsonNode inputSchema,
    String inputSchemaHash,
    String definitionHash,
    Instant lastSeen
) {
}
