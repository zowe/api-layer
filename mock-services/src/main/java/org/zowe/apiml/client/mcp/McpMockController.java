/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.client.mcp;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Streamable HTTP endpoint of the mock MCP server, mounted at {@code /mcp} of the mock-services
 * instance. The Gateway route of the statically defined service {@code mcpmock}
 * ({@code /mcpmock/api/v1/mcp}) forwards to this path.
 * <p>
 * {@code POST} carries the JSON-RPC messages of the MCP methods and {@code DELETE} ends the
 * session. {@code GET} (server-initiated stream) is not supported and is answered with HTTP 405.
 */
@RestController
public class McpMockController {

    /**
     * Path of the MCP endpoint on the mock-services instance.
     */
    public static final String MCP_PATH = "/mcp";

    private final McpMockServer server;

    public McpMockController(McpMockServer server) {
        this.server = server;
    }

    /**
     * Handles one JSON-RPC message of the MCP methods.
     *
     * @param body    body of the request, may be empty
     * @param headers headers of the request (session ID, protocol version, agent identity and
     *                the names reported by {@code whoami})
     * @return the Streamable HTTP response
     */
    @PostMapping(MCP_PATH)
    public ResponseEntity<String> post(
        @RequestBody(required = false) String body,
        @RequestHeader HttpHeaders headers
    ) {
        return toResponse(server.post(
            body,
            headers.getFirst(McpMockServer.SESSION_ID_HEADER),
            headers.getFirst(McpMockServer.PROTOCOL_VERSION_HEADER),
            headerNames(headers),
            headers.getFirst(McpMockServer.AGENT_ID_HEADER)
        ));
    }

    /**
     * Ends the session of the {@code Mcp-Session-Id} header.
     *
     * @param headers headers of the request
     * @return HTTP 204 when the session ended, HTTP 404 for an unknown session, HTTP 400
     *     without a session ID
     */
    @DeleteMapping(MCP_PATH)
    public ResponseEntity<String> delete(@RequestHeader HttpHeaders headers) {
        return toResponse(server.delete(headers.getFirst(McpMockServer.SESSION_ID_HEADER)));
    }

    private static List<String> headerNames(HttpHeaders headers) {
        return headers.headerSet().stream().map(Map.Entry::getKey).toList();
    }

    private static ResponseEntity<String> toResponse(McpMockServer.Outcome outcome) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(outcome.status());
        if (outcome.sessionId() != null) {
            builder.header(McpMockServer.SESSION_ID_HEADER, outcome.sessionId());
        }
        if (outcome.body() == null) {
            return builder.build();
        }
        return builder.contentType(outcome.contentType()).body(outcome.body());
    }

}
