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

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Condition of a policy rule (decision G5 of #5108): one operator applied to the value at a JSON
 * Pointer (RFC 6901) of the arguments of a {@code tools/call} (or the params of another method).
 * <p>
 * The value at the pointer is compared as text (strings, numbers and booleans in their JSON text
 * form) and capped at {@value McpPolicyGlob#MAX_COMPARE_LENGTH} characters. A pointer that does
 * not resolve, resolves through a value that is not an object or an array, or resolves to JSON
 * {@code null} counts as absent. {@code equals} and {@code prefix} compare exactly, {@code glob}
 * ignores case and {@code absent} requires the pointer not to resolve.
 */
public final class McpPolicyCondition {

    /**
     * Operator applied to the value at the pointer.
     */
    public enum Operator {

        /**
         * The value at the pointer equals the value of the condition.
         */
        EQUALS,

        /**
         * The value at the pointer matches the glob of the condition, ignoring case.
         */
        GLOB,

        /**
         * The value at the pointer starts with the value of the condition.
         */
        PREFIX,

        /**
         * The pointer does not resolve to a value.
         */
        ABSENT

    }

    private final Operator operator;
    private final String pointer;
    private final List<String> segments;
    private final String value;

    /**
     * @param operator operator applied to the value at the pointer
     * @param pointer  JSON Pointer into the arguments or params, {@code ""} for the whole document
     * @param value    value of the condition, {@code null} when the operator is {@link Operator#ABSENT}
     */
    public McpPolicyCondition(Operator operator, String pointer, String value) {
        this.operator = Objects.requireNonNull(operator, "operator");
        this.pointer = Objects.requireNonNull(pointer, "pointer");
        this.segments = pointerSegments(pointer);
        if (operator == Operator.ABSENT) {
            if (value != null) {
                throw new IllegalArgumentException("The 'absent' operator takes no value");
            }
            this.value = null;
        } else {
            this.value = Objects.requireNonNull(value, "value");
        }
    }

    /**
     * Splits a JSON Pointer into its unescaped segments, so that the pointer is validated when
     * the policy is loaded and never again while a request is evaluated.
     *
     * @param pointer JSON Pointer, empty for the whole document
     * @return reference tokens of the pointer
     * @throws IllegalArgumentException when the pointer is not a valid JSON Pointer
     */
    static List<String> pointerSegments(String pointer) {
        if (pointer.isEmpty()) {
            return List.of();
        }
        if (pointer.charAt(0) != '/') {
            throw new IllegalArgumentException("JSON Pointer '" + pointer + "' must be empty or start with '/'");
        }
        List<String> segments = new ArrayList<>();
        int start = 1;
        for (int i = 1; i <= pointer.length(); i++) {
            if ((i < pointer.length()) && (pointer.charAt(i) != '/')) {
                continue;
            }
            segments.add(unescape(pointer.substring(start, i), pointer));
            start = i + 1;
        }
        return List.copyOf(segments);
    }

    private static String unescape(String token, String pointer) {
        if (token.indexOf('~') < 0) {
            return token;
        }
        StringBuilder unescaped = new StringBuilder(token.length());
        int index = 0;
        while (index < token.length()) {
            char character = token.charAt(index);
            if (character != '~') {
                unescaped.append(character);
                index += 1;
                continue;
            }
            if (index + 1 >= token.length()) {
                throw new IllegalArgumentException("JSON Pointer '" + pointer + "' ends with '~'");
            }
            char escaped = token.charAt(index + 1);
            if (escaped == '0') {
                unescaped.append('~');
            } else if (escaped == '1') {
                unescaped.append('/');
            } else {
                throw new IllegalArgumentException("JSON Pointer '" + pointer
                    + "' contains an invalid escape '~" + escaped + "'");
            }
            index += 2;
        }
        return unescaped.toString();
    }

    /**
     * @return operator applied to the value at the pointer
     */
    public Operator operator() {
        return operator;
    }

    /**
     * @return JSON Pointer into the arguments or params as written in the policy
     */
    public String pointer() {
        return pointer;
    }

    /**
     * @return value of the condition, {@code null} for {@link Operator#ABSENT}
     */
    public String value() {
        return value;
    }

    /**
     * @return {@code true} when the condition requires the pointer not to resolve
     */
    public boolean isAbsent() {
        return operator == Operator.ABSENT;
    }

    /**
     * Evaluates the condition against the arguments of a {@code tools/call} or the params of
     * another MCP method. Pure: no I/O and no state.
     *
     * @param document arguments or params of the call, {@code null} treated as an empty object
     * @return {@code true} when the condition holds
     */
    public boolean matches(JsonNode document) {
        JsonNode node = resolve(document);
        if (operator == Operator.ABSENT) {
            return node == null;
        }
        if ((node == null) || !(node.isTextual() || node.isNumber() || node.isBoolean())) {
            return false;
        }
        String text = McpPolicyGlob.limit(node.asText());
        switch (operator) {
            case EQUALS:
                return text.equals(value);
            case GLOB:
                return McpPolicyGlob.matches(value, text);
            case PREFIX:
                return text.startsWith(value);
            default:
                return false;
        }
    }

    private JsonNode resolve(JsonNode document) {
        if (document == null) {
            return null;
        }
        JsonNode current = document;
        for (String segment : segments) {
            if (current.isObject()) {
                current = current.get(segment);
            } else if (current.isArray()) {
                current = element(current, segment);
            } else {
                return null;
            }
            if (current == null) {
                return null;
            }
        }
        return (current.isNull() || current.isMissingNode()) ? null : current;
    }

    private static JsonNode element(JsonNode array, String segment) {
        if (segment.isEmpty() || (segment.length() > 9) || ((segment.length() > 1) && (segment.charAt(0) == '0'))) {
            return null;
        }
        for (int i = 0; i < segment.length(); i++) {
            char character = segment.charAt(i);
            if ((character < '0') || (character > '9')) {
                return null;
            }
        }
        int index = Integer.parseInt(segment);
        return (index < array.size()) ? array.get(index) : null;
    }

}
