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
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.commons.lang3.StringUtils;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Filters the entries of the list result ({@code tools}, {@code resources} or {@code prompts}) of
 * a decoded MCP response by a per-target access decision, and classifies the responses the Gateway
 * must not relay unfiltered.
 * <p>
 * An entry is kept only when the decision allows its name; every other entry (including an entry
 * without a usable name, which cannot be authorized) is removed, so any unexpected shape fails
 * closed. All fields other than the filtered list, for example {@code nextCursor}, are kept. The
 * decision of a target is consulted at most once per call, even when the list repeats a name.
 */
public final class McpResponseListFilter {

    private McpResponseListFilter() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * Filters the list of a JSON-RPC 2.0 response carrying a result.
     *
     * @param response  matched JSON-RPC 2.0 response document
     * @param listField field of the result object carrying the array of entries
     * @param nameField field of an entry carrying the name of the target
     * @param allowed   access decision of a target name
     * @return outcome of the filtering: unchanged, rewritten, or undecodable (fail closed)
     */
    public static Outcome filter(
        JsonNode response,
        String listField,
        String nameField,
        Predicate<String> allowed
    ) {
        if ((response == null) || !response.isObject()) {
            return Outcome.undecodable();
        }
        if (response.has(McpJsonRpc.FIELD_ERROR)) {
            // an error response of the server carries no list to filter; both an error and a
            // result is no valid JSON-RPC 2.0 response and must not be relayed
            return response.has(McpJsonRpc.FIELD_RESULT) ? Outcome.undecodable() : Outcome.unchanged();
        }
        JsonNode result = response.get(McpJsonRpc.FIELD_RESULT);
        if ((result == null) || !result.isObject()) {
            return Outcome.undecodable();
        }
        JsonNode entries = result.get(listField);
        if ((entries == null) || !entries.isArray()) {
            return Outcome.undecodable();
        }

        Map<String, Boolean> decisions = new HashMap<>();
        ArrayNode kept = JsonNodeFactory.instance.arrayNode();
        int removed = 0;
        for (JsonNode entry : entries) {
            String name = nameOf(entry, nameField);
            boolean permitted = (name != null) && decisions.computeIfAbsent(name, allowed::test);
            if (permitted) {
                kept.add(entry);
            } else {
                removed++;
            }
        }
        if (removed == 0) {
            return Outcome.unchanged();
        }
        JsonNode rewritten = response.deepCopy();
        ((ObjectNode) rewritten.get(McpJsonRpc.FIELD_RESULT)).set(listField, kept);
        return Outcome.rewritten(rewritten);
    }

    private static String nameOf(JsonNode entry, String nameField) {
        if ((entry == null) || !entry.isObject()) {
            return null;
        }
        JsonNode name = entry.get(nameField);
        if ((name == null) || !name.isTextual() || StringUtils.isBlank(name.asText())) {
            return null;
        }
        return name.asText();
    }

    /**
     * Outcome of filtering a JSON-RPC response.
     *
     * @param status   kind of the outcome
     * @param response rewritten response document, {@code null} unless the status is
     *                 {@link Status#REWRITTEN}
     */
    public record Outcome(Status status, JsonNode response) {

        /**
         * Kind of the outcome of filtering a JSON-RPC response.
         */
        public enum Status {
            /** The response is kept as it is: every entry is allowed or there is nothing to filter. */
            UNCHANGED,
            /** At least one entry was removed; the rewritten document must be relayed instead. */
            REWRITTEN,
            /** The response has no usable list result and must not be relayed unfiltered. */
            UNDECODABLE
        }

        static Outcome unchanged() {
            return new Outcome(Status.UNCHANGED, null);
        }

        static Outcome rewritten(JsonNode response) {
            return new Outcome(Status.REWRITTEN, response);
        }

        static Outcome undecodable() {
            return new Outcome(Status.UNDECODABLE, null);
        }

        /**
         * @return {@code true} when the response is kept as it is
         */
        public boolean isUnchanged() {
            return status == Status.UNCHANGED;
        }

        /**
         * @return {@code true} when entries were removed and the rewritten response must be relayed
         */
        public boolean isRewritten() {
            return status == Status.REWRITTEN;
        }

        /**
         * @return {@code true} when the response must not be relayed unfiltered (fail closed)
         */
        public boolean isUndecodable() {
            return status == Status.UNDECODABLE;
        }

    }

}
