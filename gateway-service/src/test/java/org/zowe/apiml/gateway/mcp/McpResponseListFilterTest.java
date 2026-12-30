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

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpResponseListFilterTest {

    private static final String LIST_FIELD = "tools";
    private static final String NAME_FIELD = "name";

    private final ObjectMapper objectMapper = new ObjectMapper();

    private JsonNode json(String text) {
        try {
            return objectMapper.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static McpResponseListFilter.Outcome filter(JsonNode response, Predicate<String> allowed) {
        return McpResponseListFilter.filter(response, LIST_FIELD, NAME_FIELD, allowed);
    }

    private static final String MIXED = "{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"tools\":["
        + "{\"name\":\"weather\",\"title\":\"Weather\"},{\"name\":\"admin\",\"title\":\"Admin\"}],"
        + "\"nextCursor\":\"c1\",\"_meta\":{\"page\":2}}}";

    @Test
    void givenAllToolsAllowed_whenFiltered_thenOutcomeIsUnchanged() {
        JsonNode response = json(MIXED);
        List<String> asked = new ArrayList<>();

        McpResponseListFilter.Outcome outcome = filter(response, name -> {
            asked.add(name);
            return true;
        });

        assertTrue(outcome.isUnchanged());
        assertFalse(outcome.isRewritten());
        assertFalse(outcome.isUndecodable());
        assertNull(outcome.response());
        assertEquals(List.of("weather", "admin"), asked);
    }

    @Test
    void givenDeniedTool_whenFiltered_thenEntryIsRemovedAndEveryOtherFieldIsKept() {
        JsonNode response = json(MIXED);

        McpResponseListFilter.Outcome outcome = filter(response, "weather"::equals);

        assertTrue(outcome.isRewritten());
        JsonNode rewritten = outcome.response();
        assertEquals("2.0", rewritten.get("jsonrpc").asText());
        assertEquals(7, rewritten.get("id").asInt());
        JsonNode result = rewritten.get("result");
        assertEquals(1, result.get("tools").size());
        assertEquals("weather", result.get("tools").get(0).get("name").asText());
        assertEquals("Weather", result.get("tools").get(0).get("title").asText());
        assertEquals("c1", result.get("nextCursor").asText());
        assertEquals(2, result.get("_meta").get("page").asInt());
        assertEquals(2, response.get("result").get("tools").size(), "input document must not be modified");
    }

    @Test
    void givenEmptyToolsArray_whenFiltered_thenOutcomeIsUnchanged() {
        JsonNode response = json("{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"tools\":[]}}");

        McpResponseListFilter.Outcome outcome = filter(response, name -> true);

        assertTrue(outcome.isUnchanged());
    }

    @Test
    void givenDuplicateToolNames_whenFiltered_thenDecisionIsAskedOncePerName() {
        JsonNode response = json("{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"tools\":["
            + "{\"name\":\"weather\"},{\"name\":\"weather\"},{\"name\":\"admin\"}]}}");
        List<String> asked = new ArrayList<>();

        McpResponseListFilter.Outcome outcome = filter(response, name -> {
            asked.add(name);
            return "weather".equals(name);
        });

        assertTrue(outcome.isRewritten());
        assertEquals(2, outcome.response().get("result").get("tools").size());
        assertEquals(List.of("weather", "admin"), asked);
    }

    @Test
    void givenEntryWithoutUsableName_whenFiltered_thenEntryIsRemovedWithoutDecision() {
        JsonNode response = json("{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"tools\":["
            + "{\"name\":\"weather\"},{\"title\":\"nameless\"},{\"name\":7},{\"name\":\" \"},\"text\"]}}");
        List<String> asked = new ArrayList<>();

        McpResponseListFilter.Outcome outcome = filter(response, name -> {
            asked.add(name);
            return true;
        });

        assertTrue(outcome.isRewritten());
        JsonNode tools = outcome.response().get("result").get("tools");
        assertEquals(1, tools.size());
        assertEquals("weather", tools.get(0).get("name").asText());
        assertEquals(List.of("weather"), asked);
    }

    @Test
    void givenServerErrorResponse_whenFiltered_thenOutcomeIsUnchangedWithoutDecision() {
        JsonNode response = json("{\"jsonrpc\":\"2.0\",\"id\":7,\"error\":{\"code\":-32601,\"message\":\"nope\"}}");

        McpResponseListFilter.Outcome outcome = filter(response, name -> {
            throw new AssertionError("must not be asked");
        });

        assertTrue(outcome.isUnchanged());
    }

    @Test
    void givenErrorAndResult_whenFiltered_thenOutcomeIsUndecodable() {
        JsonNode response = json("{\"jsonrpc\":\"2.0\",\"id\":7,\"error\":{\"code\":-32601,\"message\":\"nope\"},"
            + "\"result\":{\"tools\":[{\"name\":\"weather\"}]}}");

        assertTrue(filter(response, name -> true).isUndecodable());
    }

    @Test
    void givenResultWithoutListArray_whenFiltered_thenOutcomeIsUndecodable() {
        assertTrue(filter(json("{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{}}"), name -> true).isUndecodable());
        assertTrue(filter(json("{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"tools\":{}}}"), name -> true)
            .isUndecodable());
        assertTrue(filter(json("{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":[]}"), name -> true).isUndecodable());
        assertTrue(filter(json("{\"jsonrpc\":\"2.0\",\"id\":7}"), name -> true).isUndecodable());
    }

    @Test
    void givenDocumentThatIsNotAnObject_whenFiltered_thenOutcomeIsUndecodable() {
        assertTrue(filter(null, name -> true).isUndecodable());
        assertTrue(filter(json("[]"), name -> true).isUndecodable());
    }

    @Test
    void givenDecisionThrows_whenFiltered_thenExceptionPropagatesToTheCaller() {
        JsonNode response = json(MIXED);
        Predicate<String> allowed = name -> {
            throw new IllegalStateException("decision failed");
        };

        IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> filter(response, allowed));
        assertEquals("decision failed", thrown.getMessage());
    }

}
