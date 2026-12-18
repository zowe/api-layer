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

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The pure redaction of the arguments of an MCP {@code tools/call} written to the audit line
 * (decision G3 of #5108): sensitive keys at any depth, credentials in values of ordinary keys,
 * truncation of long values, the cap of the whole JSON and non-object arguments.
 */
class McpArgumentRedactorTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String JWT = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ1c2VyMSJ9.c2lnbmF0dXJlLXNlY3JldA";

    private static McpArgumentRedactor redactor() {
        return new McpArgumentRedactor(McpAuditProperties.defaults());
    }

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String repeat(char character, int count) {
        return String.valueOf(character).repeat(count);
    }

    @Test
    void givenSensitiveKeysAtDepthThree_whenRedact_thenEveryVariantIsMasked() {
        JsonNode arguments = json("{"
            + "\"config\":{\"nested\":{\"api_key\":\"key-1\",\"Api-Key\":\"key-2\",\"clientSecret\":\"secret-1\","
            + "\"password\":\"pass-1\",\"passwd\":\"pass-2\",\"pwd\":\"pass-3\",\"secret\":\"secret-2\","
            + "\"token\":\"token-1\",\"authorization\":\"auth-1\",\"cookie\":\"cookie-1\",\"credential\":\"cred-1\","
            + "\"credentials\":\"cred-2\",\"passphrase\":\"phrase-1\",\"pin\":\"1234\",\"privateKey\":\"pk-1\","
            + "\"name\":\"visible\"}}}");

        String redacted = redactor().redact(arguments);

        for (String value : List.of("key-1", "key-2", "secret-1", "pass-1", "pass-2", "pass-3", "secret-2",
            "token-1", "auth-1", "cookie-1", "cred-1", "cred-2", "phrase-1", "1234", "pk-1")) {
            assertFalse(redacted.contains(value), "value '" + value + "' leaked: " + redacted);
        }
        assertTrue(redacted.contains("\"name\":\"visible\""), redacted);
        assertTrue(redacted.contains("\"api_key\":\"***\""), redacted);
        assertTrue(redacted.contains("\"Api-Key\":\"***\""), redacted);
        assertTrue(redacted.contains("\"clientSecret\":\"***\""), redacted);
        assertTrue(redacted.contains("\"privateKey\":\"***\""), redacted);
    }

    @Test
    void givenArraysOfObjects_whenRedact_thenSensitiveKeysOfEveryElementAreMasked() {
        JsonNode arguments = json("{\"users\":[{\"name\":\"one\",\"token\":\"token-1\"},"
            + "{\"name\":\"two\",\"credentials\":{\"password\":\"pass-1\"}}],"
            + "\"matrix\":[[{\"secret\":\"secret-1\"}]],\"labels\":[\"token-2\",\"plain\"]}");

        String redacted = redactor().redact(arguments);

        assertFalse(redacted.contains("token-1"), redacted);
        assertFalse(redacted.contains("pass-1"), redacted);
        assertFalse(redacted.contains("secret-1"), redacted);
        assertTrue(redacted.contains("{\"name\":\"one\",\"token\":\"***\"}"), redacted);
        assertTrue(redacted.contains("[[{\"secret\":\"***\"}]]"), redacted);
        assertTrue(redacted.contains("\"labels\":[\"token-2\",\"plain\"]"), redacted);
    }

    @Test
    void givenCredentialValuesInOrdinaryKeys_whenRedact_thenValuesAreMasked() {
        JsonNode arguments = json("{\"note\":\"" + JWT + "\",\"header\":\"Bearer abc.def.ghi\","
            + "\"basic\":\"Basic dXNlcjpwYXNz\",\"nested\":{\"list\":[\"Bearer xyz\"]},\"plain\":\"hello\"}");

        String redacted = redactor().redact(arguments);

        assertFalse(redacted.contains(JWT), redacted);
        assertFalse(redacted.contains("abc.def.ghi"), redacted);
        assertFalse(redacted.contains("dXNlcjpwYXNz"), redacted);
        assertFalse(redacted.contains("Bearer xyz"), redacted);
        assertTrue(redacted.contains("\"note\":\"***\""), redacted);
        assertTrue(redacted.contains("\"header\":\"***\""), redacted);
        assertTrue(redacted.contains("\"basic\":\"***\""), redacted);
        assertTrue(redacted.contains("\"plain\":\"hello\""), redacted);
    }

    @Test
    void givenLongValue_whenRedact_thenValueIsTruncatedWithMarker() {
        JsonNode arguments = json("{\"text\":\"" + repeat('a', 300) + "\"}");

        String redacted = redactor().redact(arguments);

        assertTrue(redacted.contains("\"text\":\"" + repeat('a', 256) + "...(+44 chars)\""), redacted);
    }

    @Test
    void givenValueOfMaxValueLength_whenRedact_thenValueIsNotTruncated() {
        JsonNode arguments = json("{\"text\":\"" + repeat('a', 256) + "\"}");

        assertEquals("{\"text\":\"" + repeat('a', 256) + "\"}", redactor().redact(arguments));
    }

    @Test
    void givenArgumentsOverMaxLength_whenRedact_thenJsonIsCappedWithMarker() {
        StringBuilder many = new StringBuilder("{");
        for (int i = 0; i < 40; i++) {
            if (i > 0) {
                many.append(',');
            }
            many.append("\"key").append(i).append("\":\"").append(repeat('b', 200)).append('"');
        }
        many.append('}');
        JsonNode arguments = json(many.toString());
        int maxLength = McpAuditProperties.DEFAULT_MAX_LENGTH;
        String full = new McpArgumentRedactor(McpAuditProperties.defaults().getRedactKeys(), 256, Integer.MAX_VALUE)
            .redact(arguments);

        String capped = redactor().redact(arguments);

        assertEquals(full.substring(0, maxLength) + "...(+" + (full.length() - maxLength) + " chars)", capped);
        assertTrue(full.length() > maxLength, "the test arguments must exceed the cap: " + full.length());
    }

    @Test
    void givenNonObjectArguments_whenRedact_thenOnlyTheTypeIsKept() {
        McpArgumentRedactor redactor = redactor();

        assertEquals("{\"type\":\"array\"}", redactor.redact(json("[1,2,3]")));
        assertEquals("{\"type\":\"string\"}", redactor.redact(json("\"text\"")));
        assertEquals("{\"type\":\"number\"}", redactor.redact(json("42")));
        assertEquals("{\"type\":\"boolean\"}", redactor.redact(json("true")));
        assertEquals("{\"type\":\"null\"}", redactor.redact(json("null")));
        assertEquals("{\"type\":\"missing\"}", redactor.redact(null));
    }

    @Test
    void givenEmptyObject_whenRedact_thenEmptyJsonIsKept() {
        assertEquals("{}", redactor().redact(json("{}")));
    }

    @Test
    void givenCustomRedactKeys_whenRedact_thenOnlyTheConfiguredKeysAreMasked() {
        McpArgumentRedactor redactor = new McpArgumentRedactor(List.of("Session-Id", "Pin"), 256, 4096);

        String redacted = redactor.redact(json("{\"session_id\":\"s-1\",\"pin\":\"9999\",\"password\":\"kept\"}"));

        assertTrue(redacted.contains("\"session_id\":\"***\""), redacted);
        assertTrue(redacted.contains("\"pin\":\"***\""), redacted);
        assertTrue(redacted.contains("\"password\":\"kept\""), redacted);
    }

}
