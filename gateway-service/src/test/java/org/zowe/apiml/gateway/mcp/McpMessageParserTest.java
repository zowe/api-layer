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
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpMessageParserTest {

    private final McpMessageParser parser = new McpMessageParser(new ObjectMapper());

    @Nested
    class ValidMessages {

        @Test
        void givenToolsCallRequest_whenParse_thenFieldsAreExtracted() {
            McpMessageParser.Result result = parser.parse(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"get_weather\",\"arguments\":{\"city\":\"Prague\"}}}");

            assertTrue(result.isValid());
            McpMessage message = result.message();
            assertEquals(McpMessage.Kind.REQUEST, message.kind());
            assertEquals("tools/call", message.method());
            assertEquals("1", message.rawId());
            assertEquals("get_weather", message.toolName());
            assertNull(message.sessionId());
            assertNull(message.protocolVersion());
        }

        @Test
        void givenRequestWithStringId_whenParse_thenRawIdKeepsJsonEncoding() {
            McpMessageParser.Result result = parser.parse(
                "{\"jsonrpc\":\"2.0\",\"id\":\"request-7\",\"method\":\"tools/list\"}");

            assertTrue(result.isValid());
            assertEquals(McpMessage.Kind.REQUEST, result.message().kind());
            assertEquals("tools/list", result.message().method());
            assertEquals("\"request-7\"", result.message().rawId());
            assertNull(result.message().toolName());
        }

        @Test
        void givenRequestWithNullId_whenParse_thenRawIdIsJsonNull() {
            McpMessageParser.Result result = parser.parse(
                "{\"jsonrpc\":\"2.0\",\"id\":null,\"method\":\"ping\"}");

            assertTrue(result.isValid());
            assertEquals(McpMessage.Kind.REQUEST, result.message().kind());
            assertEquals("null", result.message().rawId());
        }

        @Test
        void givenNotification_whenParse_thenNotificationWithoutId() {
            McpMessageParser.Result result = parser.parse(
                "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");

            assertTrue(result.isValid());
            McpMessage message = result.message();
            assertEquals(McpMessage.Kind.NOTIFICATION, message.kind());
            assertTrue(message.isNotification());
            assertEquals("notifications/initialized", message.method());
            assertNull(message.rawId());
        }

        @Test
        void givenResponseWithResult_whenParse_thenResponseWithoutMethod() {
            McpMessageParser.Result result = parser.parse(
                "{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"tools\":[]}}");

            assertTrue(result.isValid());
            McpMessage message = result.message();
            assertEquals(McpMessage.Kind.RESPONSE, message.kind());
            assertTrue(message.isResponse());
            assertNull(message.method());
            assertEquals("7", message.rawId());
            assertNull(message.toolName());
        }

        @Test
        void givenResponseWithError_whenParse_thenResponseWithoutMethod() {
            McpMessageParser.Result result = parser.parse(
                "{\"jsonrpc\":\"2.0\",\"id\":\"x\",\"error\":{\"code\":-32601,\"message\":\"Method not found\"}}");

            assertTrue(result.isValid());
            McpMessage message = result.message();
            assertEquals(McpMessage.Kind.RESPONSE, message.kind());
            assertNull(message.method());
            assertEquals("\"x\"", message.rawId());
        }

        @Test
        void givenToolsCallWithoutParamsName_whenParse_thenToolNameIsNull() {
            assertNull(parser.parse("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{}}")
                .message().toolName());
            assertNull(parser.parse("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\"}")
                .message().toolName());
        }

        @Test
        void givenOtherMethodWithParamsName_whenParse_thenToolNameIsNull() {
            McpMessageParser.Result result = parser.parse(
                "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"ping\",\"params\":{\"name\":\"not-a-tool\"}}");

            assertTrue(result.isValid());
            assertNull(result.message().toolName());
        }

        @Test
        void givenToolsListRequestWithCursor_whenParse_thenCursorIsExtracted() {
            McpMessageParser.Result result = parser.parse(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{\"cursor\":\"page-2\"}}");

            assertTrue(result.isValid());
            assertEquals("page-2", result.message().cursor());
        }

        @Test
        void givenToolsListRequestWithoutCursor_whenParse_thenCursorIsNull() {
            assertEquals(null, parser.parse(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}").message().cursor());
            assertEquals(null, parser.parse(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{\"cursor\":\"\"}}")
                .message().cursor());
        }

        @Test
        void givenToolsCallWithCursor_whenParse_thenCursorIsNull() {
            assertNull(parser.parse(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"weather\",\"cursor\":\"page-2\"}}")
                .message().cursor());
        }

        @Test
        void givenMessageWithCursor_whenWithDelivery_thenCursorIsKept() {
            McpMessage message = parser.parse(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{\"cursor\":\"page-2\"}}")
                .message()
                .withDelivery("session-1", "2025-11-25");

            assertEquals("page-2", message.cursor());
        }

        @Test
        void givenMessage_whenWithDelivery_thenHeadersAreAddedWithoutChangingTheMessage() {
            McpMessage message = parser.parse("{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"ping\"}")
                .message()
                .withDelivery("session-1", "2025-11-25");

            assertEquals(McpMessage.Kind.REQUEST, message.kind());
            assertEquals("ping", message.method());
            assertEquals("5", message.rawId());
            assertEquals("session-1", message.sessionId());
            assertEquals("2025-11-25", message.protocolVersion());
        }

    }

    @Nested
    class ParseErrors {

        @Test
        void givenMalformedJson_whenParse_thenParseError() {
            assertParseError("{\"jsonrpc\":\"2.0\",", McpMessageParser.Error.PARSE_ERROR);
        }

        @Test
        void givenEmptyBody_whenParse_thenParseError() {
            assertParseError("", McpMessageParser.Error.PARSE_ERROR);
            assertParseError("   ", McpMessageParser.Error.PARSE_ERROR);
            assertParseError(null, McpMessageParser.Error.PARSE_ERROR);
        }

        @Test
        void givenTrailingContent_whenParse_thenParseError() {
            assertParseError("{\"jsonrpc\":\"2.0\",\"method\":\"ping\"} extra", McpMessageParser.Error.PARSE_ERROR);
        }

    }

    @Nested
    class InvalidRequests {

        @Test
        void givenBatchArray_whenParse_thenInvalidRequest() {
            assertParseError(
                "[{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"},"
                    + "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"ping\"}]",
                McpMessageParser.Error.INVALID_REQUEST);
            assertParseError("[]", McpMessageParser.Error.INVALID_REQUEST);
        }

        @Test
        void givenNonObjectJson_whenParse_thenInvalidRequest() {
            assertParseError("\"ping\"", McpMessageParser.Error.INVALID_REQUEST);
            assertParseError("42", McpMessageParser.Error.INVALID_REQUEST);
        }

        @Test
        void givenMissingOrWrongJsonRpcVersion_whenParse_thenInvalidRequest() {
            assertParseError("{\"id\":1,\"method\":\"ping\"}", McpMessageParser.Error.INVALID_REQUEST);
            assertParseError("{\"jsonrpc\":\"1.0\",\"id\":1,\"method\":\"ping\"}", McpMessageParser.Error.INVALID_REQUEST);
            assertParseError("{\"jsonrpc\":2.0,\"id\":1,\"method\":\"ping\"}", McpMessageParser.Error.INVALID_REQUEST);
        }

        @Test
        void givenWrongMethodType_whenParse_thenInvalidRequest() {
            assertParseError("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":5}", McpMessageParser.Error.INVALID_REQUEST);
            assertParseError("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"\"}", McpMessageParser.Error.INVALID_REQUEST);
        }

        @Test
        void givenObjectThatIsNeitherRequestNorResponse_whenParse_thenInvalidRequest() {
            assertParseError("{\"jsonrpc\":\"2.0\",\"id\":1}", McpMessageParser.Error.INVALID_REQUEST);
            assertParseError("{\"jsonrpc\":\"2.0\"}", McpMessageParser.Error.INVALID_REQUEST);
        }

        @Test
        void givenResponseWithoutIdOrWithInvalidId_whenParse_thenInvalidRequest() {
            assertParseError("{\"jsonrpc\":\"2.0\",\"result\":{}}", McpMessageParser.Error.INVALID_REQUEST);
            assertParseError("{\"jsonrpc\":\"2.0\",\"id\":{\"a\":1},\"method\":\"ping\"}",
                McpMessageParser.Error.INVALID_REQUEST);
            assertParseError("{\"jsonrpc\":\"2.0\",\"id\":[1],\"method\":\"ping\"}",
                McpMessageParser.Error.INVALID_REQUEST);
        }

    }

    private void assertParseError(String body, McpMessageParser.Error expected) {
        McpMessageParser.Result result = parser.parse(body);

        assertFalse(result.isValid(), "body must be rejected: " + body);
        assertNull(result.message());
        assertEquals(expected, result.error(), "body: " + body);
    }

}
