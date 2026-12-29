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
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpResponseDecoderTest {

    private static final String TOOLS_RESULT = "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"tools\":[{\"name\":\"weather\"}]}}";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final McpResponseDecoder decoder = new McpResponseDecoder(objectMapper);

    private JsonNode json(String text) {
        try {
            return objectMapper.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Nested
    class WhenApplicationJson {

        @Test
        void givenResponseWithMatchingId_whenDecode_thenResponseIsFound() {
            McpResponseDecoder.Decoded decoded = decoder.decode(MediaType.APPLICATION_JSON, TOOLS_RESULT, "1");

            assertTrue(decoded.hasResponse());
            assertEquals(1, decoded.response().get("id").asInt());
            assertEquals("weather", decoded.response().get("result").get("tools").get(0).get("name").asText());
        }

        @Test
        void givenResponseWithStringId_whenDecode_thenMatchingQuotedRawIdFindsIt() {
            String body = "{\"jsonrpc\":\"2.0\",\"id\":\"request-7\",\"result\":{}}";

            McpResponseDecoder.Decoded decoded = decoder.decode(
                MediaType.APPLICATION_JSON, body, "\"request-7\"");

            assertTrue(decoded.hasResponse());
        }

        @Test
        void givenResponseWithDifferentId_whenDecode_thenNoResponse() {
            McpResponseDecoder.Decoded decoded = decoder.decode(MediaType.APPLICATION_JSON, TOOLS_RESULT, "2");

            assertFalse(decoded.hasResponse());
            assertEquals(TOOLS_RESULT, decoded.encode(json("{\"ignored\":true}")));
        }

        @Test
        void givenMalformedJson_whenDecode_thenNoResponse() {
            String body = "{\"jsonrpc\":\"2.0\",\"id\":1,";

            McpResponseDecoder.Decoded decoded = decoder.decode(MediaType.APPLICATION_JSON, body, "1");

            assertFalse(decoded.hasResponse());
            assertEquals(body, decoded.encode(json(TOOLS_RESULT)));
        }

        @Test
        void givenBatchArray_whenDecode_thenNoResponse() {
            String body = "[" + TOOLS_RESULT + "]";

            assertFalse(decoder.decode(MediaType.APPLICATION_JSON, body, "1").hasResponse());
        }

        @Test
        void givenMatchingResponse_whenEncodeReplacement_thenBodyIsReplaced() {
            McpResponseDecoder.Decoded decoded = decoder.decode(MediaType.APPLICATION_JSON, TOOLS_RESULT, "1");

            String encoded = decoded.encode(json("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"tools\":[]}}"));

            assertEquals("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"tools\":[]}}", encoded);
        }

    }

    @Nested
    class WhenEventStream {

        @Test
        void givenSingleEventResponse_whenDecode_thenResponseIsFound() {
            String body = "data: " + TOOLS_RESULT + "\n\n";

            McpResponseDecoder.Decoded decoded = decoder.decode(MediaType.TEXT_EVENT_STREAM, body, "1");

            assertTrue(decoded.hasResponse());
            assertEquals("weather", decoded.response().get("result").get("tools").get(0).get("name").asText());
        }

        @Test
        void givenProgressNotificationBeforeResponse_whenDecode_thenNotificationIsUntouchedAndResponseFound() {
            String progress = """
                event: message
                data: {"jsonrpc":"2.0","method":"notifications/progress","params":{"progress":1}}

                """;
            String responseEvent = "event: message\n"
                + "data: " + TOOLS_RESULT + "\n\n";
            String replacement = "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"tools\":[]}}";

            McpResponseDecoder.Decoded decoded =
                decoder.decode(MediaType.TEXT_EVENT_STREAM, progress + responseEvent, "1");

            assertTrue(decoded.hasResponse());
            String encoded = decoded.encode(json(replacement));
            assertEquals(progress + "event: message\ndata: " + replacement + "\n\n", encoded);
        }

        @Test
        void givenResponseInMultiLineData_whenDecode_thenLinesAreJoined() {
            String body = """
                data: {"jsonrpc":"2.0",
                data: "id":1,"result":{"tools":[{"name":"weather"}]}}

                """;

            McpResponseDecoder.Decoded decoded = decoder.decode(MediaType.TEXT_EVENT_STREAM, body, "1");

            assertTrue(decoded.hasResponse());
            assertEquals("weather", decoded.response().get("result").get("tools").get(0).get("name").asText());
        }

        @Test
        void givenResponseWithDifferentId_whenDecode_thenNoResponse() {
            String body = "data: " + TOOLS_RESULT + "\n\n";

            McpResponseDecoder.Decoded decoded = decoder.decode(MediaType.TEXT_EVENT_STREAM, body, "2");

            assertFalse(decoded.hasResponse());
            assertEquals(body, decoded.encode(json(TOOLS_RESULT)));
        }

        @Test
        void givenMalformedData_whenDecode_thenNoResponseAndOriginalBodyKept() {
            String body = "data: not-json\n\n";

            McpResponseDecoder.Decoded decoded = decoder.decode(MediaType.TEXT_EVENT_STREAM, body, "1");

            assertFalse(decoded.hasResponse());
            assertEquals(body, decoded.encode(json(TOOLS_RESULT)));
        }

        @Test
        void givenMalformedEventBeforeValidResponse_whenDecode_thenMalformedEventIsSkipped() {
            String malformed = "data: not-json\n\n";
            String response = "data: " + TOOLS_RESULT + "\n\n";

            McpResponseDecoder.Decoded decoded = decoder.decode(MediaType.TEXT_EVENT_STREAM, malformed + response, "1");

            assertTrue(decoded.hasResponse());
            String replacement = "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"tools\":[]}}";
            assertEquals(malformed + "data: " + replacement + "\n\n", decoded.encode(json(replacement)));
        }

        @Test
        void givenEmptyStream_whenDecode_thenNoResponse() {
            McpResponseDecoder.Decoded decoded = decoder.decode(MediaType.TEXT_EVENT_STREAM, "", "1");

            assertFalse(decoded.hasResponse());
            assertEquals("", decoded.encode(json(TOOLS_RESULT)));
        }

        @Test
        void givenErrorResponse_whenDecode_thenResponseIsFound() {
            String body = "data: {\"jsonrpc\":\"2.0\",\"id\":1,\"error\":{\"code\":-32603,\"message\":\"boom\"}}\n\n";

            McpResponseDecoder.Decoded decoded = decoder.decode(MediaType.TEXT_EVENT_STREAM, body, "1");

            assertTrue(decoded.hasResponse());
            assertTrue(decoded.response().has("error"));
        }

    }

    @Nested
    class WhenContentTypeIsNotSupported {

        @Test
        void givenPlainTextContentType_whenDecode_thenNoResponse() {
            assertFalse(decoder.decode(MediaType.TEXT_PLAIN, TOOLS_RESULT, "1").hasResponse());
        }

        @Test
        void givenMissingContentType_whenDecode_thenNoResponse() {
            assertFalse(decoder.decode((MediaType) null, TOOLS_RESULT, "1").hasResponse());
        }

        @Test
        void givenInvalidContentTypeString_whenDecode_thenNoResponse() {
            assertFalse(decoder.decode("not-a-media-type", TOOLS_RESULT, "1").hasResponse());
        }

    }

}
