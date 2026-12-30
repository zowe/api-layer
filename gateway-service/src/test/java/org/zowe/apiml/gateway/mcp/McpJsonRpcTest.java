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
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpJsonRpcTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private JsonNode writeErrorAndRead(HttpStatus status, int code, String message, String rawId) throws Exception {
        MockServerWebExchange exchange =
            MockServerWebExchange.from(MockServerHttpRequest.post("/mcpservice/mcp").build());

        McpJsonRpc.writeError(exchange, status, code, message, rawId).block();

        assertEquals(status, exchange.getResponse().getStatusCode());
        return objectMapper.readTree(exchange.getResponse().getBodyAsString().block());
    }

    @Test
    void givenMessageWithJsonCharacters_whenErrorWritten_thenMessageIsEscapedAndIdIsKeptVerbatim() throws Exception {
        String message = "Access to tool 'we\"ather\\\n\t' is denied";

        JsonNode body = writeErrorAndRead(HttpStatus.BAD_REQUEST, McpJsonRpc.INVALID_REQUEST_CODE, message, "42");

        assertEquals("2.0", body.get(McpJsonRpc.FIELD_JSONRPC).asText());
        assertEquals(McpJsonRpc.INVALID_REQUEST_CODE, body.get(McpJsonRpc.FIELD_ERROR).get("code").asInt());
        assertEquals(message, body.get(McpJsonRpc.FIELD_ERROR).get("message").asText());
        assertEquals(42, body.get(McpJsonRpc.FIELD_ID).asInt());
    }

    @Test
    void givenNullId_whenErrorWritten_thenIdIsNull() throws Exception {
        JsonNode body = writeErrorAndRead(
            HttpStatus.FORBIDDEN, McpJsonRpc.ACCESS_DENIED_CODE, "Access to tool 'weather' is denied", null);

        assertEquals(McpJsonRpc.ACCESS_DENIED_CODE, body.get(McpJsonRpc.FIELD_ERROR).get("code").asInt());
        assertEquals("Access to tool 'weather' is denied", body.get(McpJsonRpc.FIELD_ERROR).get("message").asText());
        assertTrue(body.get(McpJsonRpc.FIELD_ID).isNull());
    }

    @Test
    void givenInternalError_whenErrorDocumentBuilt_thenDocumentIsAJsonRpcErrorWithTheRequestId() throws Exception {
        JsonNode body = objectMapper.readTree(McpJsonRpc.errorDocument(
            McpJsonRpc.INTERNAL_ERROR_CODE, McpJsonRpc.INTERNAL_ERROR_MESSAGE, "\"request-1\""));

        assertEquals("2.0", body.get(McpJsonRpc.FIELD_JSONRPC).asText());
        assertEquals(-32603, body.get(McpJsonRpc.FIELD_ERROR).get("code").asInt());
        assertEquals("Internal error", body.get(McpJsonRpc.FIELD_ERROR).get("message").asText());
        assertEquals("request-1", body.get(McpJsonRpc.FIELD_ID).asText());

        JsonNode withoutId = objectMapper.readTree(McpJsonRpc.errorDocument(
            McpJsonRpc.INTERNAL_ERROR_CODE, McpJsonRpc.INTERNAL_ERROR_MESSAGE, null));
        assertTrue(withoutId.get(McpJsonRpc.FIELD_ID).isNull());
    }

}
