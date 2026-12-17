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

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Decoder of the responses MCP servers send to the Gateway: plain {@code application/json}
 * bodies and Server-Sent Events ({@code text/event-stream}).
 * <p>
 * In a Server-Sent Events stream the decoder finds the event whose data is the JSON-RPC 2.0
 * response carrying the id of the request; all other events (for example progress
 * notifications) are kept untouched. Malformed data and responses with another id are never
 * matched. The decoder does not fail on any input: a body it cannot decode simply carries no
 * response.
 */
public class McpResponseDecoder {

    private static final String FIELD_JSONRPC = McpJsonRpc.FIELD_JSONRPC;
    private static final String FIELD_ID = McpJsonRpc.FIELD_ID;
    private static final String FIELD_METHOD = McpJsonRpc.FIELD_METHOD;
    private static final String FIELD_RESULT = McpJsonRpc.FIELD_RESULT;
    private static final String FIELD_ERROR = McpJsonRpc.FIELD_ERROR;
    private static final String DATA_FIELD = "data:";

    private final ObjectMapper objectMapper;

    public McpResponseDecoder(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * Decodes a response body of the given content type.
     *
     * @param contentType    content type of the response, parsed leniently; {@code null} or an
     *                       unsupported type yields a result without a response
     * @param body           body of the response as text
     * @param expectedRawId  JSON value of the id of the request (a quoted string, a number or
     *                       {@code null} as JSON text), may be {@code null}
     * @return the decoded body, never {@code null}
     */
    public Decoded decode(String contentType, String body, String expectedRawId) {
        if (contentType == null) {
            return Decoded.none(body);
        }
        try {
            return decode(MediaType.parseMediaType(contentType), body, expectedRawId);
        } catch (InvalidMediaTypeException e) {
            return Decoded.none(body);
        }
    }

    /**
     * Decodes a response body of the given content type.
     *
     * @param contentType    content type of the response, may be {@code null}
     * @param body           body of the response as text
     * @param expectedRawId  JSON value of the id of the request, may be {@code null}
     * @return the decoded body, never {@code null}
     */
    public Decoded decode(MediaType contentType, String body, String expectedRawId) {
        if (contentType == null) {
            return Decoded.none(body);
        }
        if (contentType.isCompatibleWith(MediaType.APPLICATION_JSON)) {
            return decodeJson(body, expectedRawId);
        }
        if (contentType.isCompatibleWith(MediaType.TEXT_EVENT_STREAM)) {
            return decodeEventStream(body, expectedRawId);
        }
        return Decoded.none(body);
    }

    /**
     * Decodes a plain JSON response body.
     *
     * @param body          body of the response as text
     * @param expectedRawId JSON value of the id of the request
     * @return the decoded body, never {@code null}
     */
    public Decoded decodeJson(String body, String expectedRawId) {
        if (body == null) {
            return Decoded.none(null);
        }
        JsonNode expectedId = parseExpectedId(expectedRawId);
        if (expectedId == null) {
            return Decoded.none(body);
        }
        JsonNode root = parseJson(body);
        JsonNode response = matchResponse(root, expectedId);
        return new Decoded(body, response, false, null, -1);
    }

    /**
     * Decodes a Server-Sent Events response body.
     *
     * @param body          body of the response as text
     * @param expectedRawId JSON value of the id of the request
     * @return the decoded body, never {@code null}
     */
    public Decoded decodeEventStream(String body, String expectedRawId) {
        if (body == null) {
            return Decoded.none(null);
        }
        JsonNode expectedId = parseExpectedId(expectedRawId);
        if (expectedId == null) {
            return Decoded.none(body);
        }
        List<SseEvent> events = parseEvents(body);
        for (int i = 0; i < events.size(); i++) {
            SseEvent event = events.get(i);
            JsonNode response = matchResponse(parseJson(event.data()), expectedId);
            if (response != null) {
                return new Decoded(body, response, true, events, i);
            }
        }
        return Decoded.none(body);
    }

    private JsonNode parseExpectedId(String expectedRawId) {
        if (StringUtils.isBlank(expectedRawId)) {
            return null;
        }
        JsonNode id;
        try {
            id = objectMapper.reader()
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .readValue(expectedRawId, JsonNode.class);
        } catch (IOException e) {
            return null;
        }
        return (id == null) ? null : id;
    }

    private JsonNode parseJson(String text) {
        if (StringUtils.isBlank(text)) {
            return null;
        }
        try {
            return objectMapper.reader()
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .readValue(text, JsonNode.class);
        } catch (IOException e) {
            return null;
        }
    }

    private static JsonNode matchResponse(JsonNode node, JsonNode expectedId) {
        if ((node == null) || !node.isObject() || node.has(FIELD_METHOD)) {
            return null;
        }
        JsonNode version = node.get(FIELD_JSONRPC);
        if ((version == null) || !version.isTextual() || !McpJsonRpc.VERSION.equals(version.asText())) {
            return null;
        }
        if (!node.has(FIELD_RESULT) && !node.has(FIELD_ERROR)) {
            return null;
        }
        JsonNode id = node.get(FIELD_ID);
        if ((id == null) || !id.equals(expectedId)) {
            return null;
        }
        return node;
    }

    /**
     * Splits a Server-Sent Events body into events. Each event keeps its exact original text
     * (including its terminating blank line) so that unrelated events can be relayed untouched.
     */
    private static List<SseEvent> parseEvents(String body) {
        List<SseEvent> events = new ArrayList<>();
        int start = 0;
        int index = 0;
        while (index < body.length()) {
            int lineEnd = body.indexOf('\n', index);
            if (lineEnd < 0) {
                break;
            }
            boolean blankLine = isBlankLine(body, index, lineEnd);
            index = lineEnd + 1;
            if (blankLine) {
                events.add(SseEvent.parse(body.substring(start, index)));
                start = index;
            }
        }
        if (start < body.length()) {
            events.add(SseEvent.parse(body.substring(start)));
        }
        return events;
    }

    private static boolean isBlankLine(String body, int lineStart, int lineEnd) {
        int end = (lineEnd > lineStart && body.charAt(lineEnd - 1) == '\r') ? lineEnd - 1 : lineEnd;
        return end == lineStart;
    }

    /**
     * Outcome of decoding the body of an MCP response.
     */
    public static final class Decoded {

        private final String originalBody;
        private final JsonNode response;
        private final boolean eventStream;
        private final List<SseEvent> events;
        private final int responseIndex;

        private Decoded(
            String originalBody,
            JsonNode response,
            boolean eventStream,
            List<SseEvent> events,
            int responseIndex
        ) {
            this.originalBody = originalBody;
            this.response = response;
            this.eventStream = eventStream;
            this.events = events;
            this.responseIndex = responseIndex;
        }

        private static Decoded none(String originalBody) {
            return new Decoded(originalBody, null, false, null, -1);
        }

        /**
         * @return {@code true} when the body carries the JSON-RPC response of the request
         */
        public boolean hasResponse() {
            return response != null;
        }

        /**
         * @return the JSON-RPC 2.0 response matching the request id, {@code null} when not found
         */
        public JsonNode response() {
            return response;
        }

        /**
         * Rewrites the body of the response so that the matched JSON-RPC response is replaced by
         * the given document. In an event stream only the data of the matched event changes; all
         * other events are kept byte-for-byte. Without a matched response the original body is
         * returned unchanged.
         *
         * @param replacement new JSON-RPC response document
         * @return body with the response replaced, or the original body when there is nothing to replace
         */
        public String encode(JsonNode replacement) {
            if ((response == null) || (replacement == null)) {
                return originalBody;
            }
            String json = replacement.toString();
            if (!eventStream) {
                return json;
            }
            StringBuilder result = new StringBuilder();
            for (int i = 0; i < events.size(); i++) {
                SseEvent event = events.get(i);
                result.append((i == responseIndex) ? event.withData(json) : event.raw());
            }
            return result.toString();
        }

    }

    /**
     * One Server-Sent Events event of the stream.
     */
    private static final class SseEvent {

        private final String raw;
        private final String data;

        private SseEvent(String raw, String data) {
            this.raw = raw;
            this.data = data;
        }

        static SseEvent parse(String raw) {
            List<String> dataLines = new ArrayList<>();
            for (String line : raw.split("\n", -1)) {
                String cleaned = stripCarriageReturn(line);
                if (cleaned.startsWith(DATA_FIELD)) {
                    dataLines.add(fieldValue(cleaned.substring(DATA_FIELD.length())));
                }
            }
            String data = dataLines.isEmpty() ? null : String.join("\n", dataLines);
            return new SseEvent(raw, data);
        }

        private static String stripCarriageReturn(String line) {
            return line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
        }

        private static String fieldValue(String value) {
            return value.startsWith(" ") ? value.substring(1) : value;
        }

        String raw() {
            return raw;
        }

        String data() {
            return data;
        }

        /**
         * Rebuilds this event with its data lines replaced by a single data line carrying the
         * given JSON. Other fields (event name, id, comments) and line separators are preserved.
         */
        String withData(String json) {
            String separator = raw.contains("\r\n") ? "\r\n" : "\n";
            boolean endsWithNewline = raw.endsWith("\n");
            String content = raw;
            if (endsWithNewline) {
                content = content.substring(0, content.length() - (raw.endsWith("\r\n") ? 2 : 1));
            }
            String[] lines = content.split("\n", -1);
            List<String> rebuilt = new ArrayList<>();
            boolean dataWritten = false;
            for (String line : lines) {
                String cleaned = stripCarriageReturn(line);
                if (cleaned.startsWith(DATA_FIELD)) {
                    if (!dataWritten) {
                        rebuilt.add(DATA_FIELD + " " + json);
                        dataWritten = true;
                    }
                } else {
                    rebuilt.add(cleaned);
                }
            }
            if (!dataWritten) {
                rebuilt.add(DATA_FIELD + " " + json);
            }
            String joined = String.join(separator, rebuilt);
            return endsWithNewline ? joined + separator : joined;
        }

    }

}
