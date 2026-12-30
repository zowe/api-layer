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

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Pure redaction of the arguments of an MCP {@code tools/call} before they are written to the
 * audit line (decision G3 of #5108).
 * <p>
 * The redaction never throws and never returns a part of a masked value:
 * <ul>
 * <li>the value of an object key that matches one of the configured keys is replaced with
 * {@value #REDACTED}. Matching is case-insensitive and ignores {@code -} and {@code _}, so
 * {@code api_key}, {@code Api-Key} and {@code apikey} all match the key {@code apikey}. Keys of
 * objects at any depth are matched, including objects nested in arrays;</li>
 * <li>a string value that looks like a JSON Web Token (three base64url segments separated by
 * {@code .}) or that starts with {@code Bearer } or {@code Basic } (compared case-insensitively,
 * as the HTTP authentication scheme is) is replaced with {@value #REDACTED}, whatever the key
 * is;</li>
 * <li>a longer string value is cut to {@code maxValueLength} characters and followed by the
 * {@code ...(+N chars)} marker, where N is the number of characters left out;</li>
 * <li>the whole JSON is cut to {@code maxLength} characters and followed by the same marker when
 * it is longer than the cap;</li>
 * <li>arguments that are not a JSON object are logged as {@code {"type":"<json type>"}} only; an
 * absent value (no {@code params.arguments}) is {@code {"type":"missing"}}.</li>
 * </ul>
 */
public final class McpArgumentRedactor {

    /**
     * Replacement of a masked value.
     */
    public static final String REDACTED = "***";

    /**
     * Field holding the JSON type of arguments that are not an object.
     */
    public static final String FIELD_TYPE = "type";

    /**
     * JSON type of arguments the request does not carry at all.
     */
    public static final String TYPE_MISSING = "missing";

    /**
     * Start of the marker of a truncated value: {@code ...(+N chars)}.
     */
    public static final String TRUNCATION_MARKER_PREFIX = "...(+";

    /**
     * End of the marker of a truncated value: {@code ...(+N chars)}.
     */
    public static final String TRUNCATION_MARKER_SUFFIX = " chars)";

    private static final Pattern JWT = Pattern.compile("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+");
    private static final String BEARER_PREFIX = "bearer ";
    private static final String BASIC_PREFIX = "basic ";
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final Set<String> redactKeys;
    private final int maxValueLength;
    private final int maxLength;

    public McpArgumentRedactor(McpAuditProperties properties) {
        this(properties.getRedactKeys(), properties.getMaxValueLength(), properties.getMaxLength());
    }

    /**
     * @param redactKeys     keys whose values are masked, matched case-insensitively and ignoring
     *                       {@code -} and {@code _}
     * @param maxValueLength longest string value kept; a longer value is truncated with a marker
     * @param maxLength      cap of the whole redacted JSON; a longer JSON is truncated with a marker
     */
    public McpArgumentRedactor(List<String> redactKeys, int maxValueLength, int maxLength) {
        this.redactKeys = redactKeys.stream()
            .map(McpArgumentRedactor::normalizeKey)
            .filter(key -> !key.isEmpty())
            .collect(Collectors.toUnmodifiableSet());
        this.maxValueLength = maxValueLength;
        this.maxLength = maxLength;
    }

    /**
     * Redacts the arguments of one {@code tools/call} request.
     *
     * @param arguments value of {@code params.arguments}, {@code null} when the request carries
     *                  none
     * @return the redacted arguments as JSON text, never longer than the configured caps except
     *     for the appended truncation marker
     */
    public String redact(JsonNode arguments) {
        if (arguments == null) {
            return typeOnly(TYPE_MISSING);
        }
        if (!arguments.isObject()) {
            return typeOnly(arguments.getNodeType().name().toLowerCase(Locale.ROOT));
        }
        return cap(redacted(arguments).toString());
    }

    private static String typeOnly(String type) {
        ObjectNode node = NODES.objectNode();
        node.put(FIELD_TYPE, type);
        return node.toString();
    }

    private JsonNode redacted(JsonNode node) {
        if (node.isObject()) {
            ObjectNode object = NODES.objectNode();
            node.fields().forEachRemaining(field -> object.set(field.getKey(),
                redactKeys.contains(normalizeKey(field.getKey())) ? NODES.textNode(REDACTED) : redacted(field.getValue())));
            return object;
        }
        if (node.isArray()) {
            ArrayNode array = NODES.arrayNode();
            node.forEach(element -> array.add(redacted(element)));
            return array;
        }
        if (node.isTextual()) {
            return NODES.textNode(redactValue(node.asText()));
        }
        return node;
    }

    private String redactValue(String value) {
        return isCredential(value) ? REDACTED : truncate(value);
    }

    private static boolean isCredential(String value) {
        if (JWT.matcher(value).matches()) {
            return true;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        return lower.startsWith(BEARER_PREFIX) || lower.startsWith(BASIC_PREFIX);
    }

    private String truncate(String value) {
        return (value.length() <= maxValueLength) ? value : cut(value, maxValueLength);
    }

    private String cap(String json) {
        return (json.length() <= maxLength) ? json : cut(json, maxLength);
    }

    private static String cut(String value, int keep) {
        return value.substring(0, keep) + TRUNCATION_MARKER_PREFIX + (value.length() - keep)
            + TRUNCATION_MARKER_SUFFIX;
    }

    private static String normalizeKey(String key) {
        return ((key == null) ? "" : key).toLowerCase(Locale.ROOT).replace("-", "").replace("_", "").trim();
    }

}
