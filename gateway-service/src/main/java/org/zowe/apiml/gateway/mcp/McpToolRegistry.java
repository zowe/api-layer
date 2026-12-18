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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * In-memory registry of the tools of the MCP-enabled services, keyed by the lower-case service id.
 * <p>
 * The registry is fed only from the unfiltered {@code result} of successful {@code tools/list}
 * responses. Paginated listings are merged by their cursors: the first page is stored without a
 * cursor and every following page under the cursor its request carried, so a snapshot is obtained
 * by following {@code nextCursor} from the first page. Re-listing the first page replaces the
 * previous listing of the service (and a tool entry of the same name on re-list).
 */
@Component
public class McpToolRegistry {

    /**
     * Field of a {@code tools/list} result carrying the array of tools.
     */
    public static final String FIELD_TOOLS = "tools";

    /**
     * Field of a tool entry carrying its name.
     */
    public static final String FIELD_NAME = "name";

    private static final String FIELD_TITLE = "title";
    private static final String FIELD_DESCRIPTION = "description";
    private static final String FIELD_INPUT_SCHEMA = "inputSchema";
    private static final String FIELD_OUTPUT_SCHEMA = "outputSchema";
    private static final String FIELD_ANNOTATIONS = "annotations";
    private static final String FIELD_NEXT_CURSOR = "nextCursor";
    private static final String FIRST_PAGE = "";
    private static final List<String> DEFINITION_FIELDS = List.of(FIELD_NAME, FIELD_TITLE, FIELD_DESCRIPTION,
        FIELD_INPUT_SCHEMA, FIELD_OUTPUT_SCHEMA, FIELD_ANNOTATIONS);

    private final ObjectMapper objectMapper;
    private final Map<String, ServiceTools> services = new HashMap<>();

    public McpToolRegistry(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * Records one page of a successful {@code tools/list} response.
     *
     * @param serviceId     service id of the MCP-enabled service, stored in lower case
     * @param requestCursor cursor the request of this page carried, {@code null} for the first page
     * @param result        the {@code result} object of the JSON-RPC response
     * @return {@code true} when the result carried a {@code tools} array and the page was stored
     */
    public synchronized boolean recordPage(String serviceId, String requestCursor, JsonNode result) {
        if (StringUtils.isBlank(serviceId) || (result == null) || !result.isObject()) {
            return false;
        }
        JsonNode toolsNode = result.get(FIELD_TOOLS);
        if ((toolsNode == null) || !toolsNode.isArray()) {
            return false;
        }

        Instant now = Instant.now();
        Map<String, McpTool> tools = new LinkedHashMap<>();
        for (JsonNode toolNode : toolsNode) {
            McpTool tool = parseTool(toolNode, now);
            if (tool != null) {
                tools.put(tool.name(), tool);
            }
        }
        String nextCursor = textOrNull(result.get(FIELD_NEXT_CURSOR));
        if (StringUtils.isBlank(nextCursor)) {
            nextCursor = null;
        }

        String serviceKey = serviceId.toLowerCase(Locale.ROOT);
        ServiceTools service = services.computeIfAbsent(serviceKey, key -> new ServiceTools());
        service.pages.put(cursorKey(requestCursor), new Page(tools, nextCursor));
        return true;
    }

    /**
     * @param serviceId service id of the MCP-enabled service, matched case-insensitively
     * @return unmodifiable snapshot of the tools of the service, keyed by tool name
     */
    public synchronized Map<String, McpTool> getTools(String serviceId) {
        if (StringUtils.isBlank(serviceId)) {
            return Map.of();
        }
        ServiceTools service = services.get(serviceId.toLowerCase(Locale.ROOT));
        if (service == null) {
            return Map.of();
        }
        Page first = service.pages.get(FIRST_PAGE);
        if (first == null) {
            return Map.of();
        }

        Map<String, McpTool> merged = new LinkedHashMap<>();
        Set<String> visited = new HashSet<>();
        String key = FIRST_PAGE;
        Page page = first;
        while ((page != null) && visited.add(key)) {
            merged.putAll(page.tools());
            if (page.nextCursor() == null) {
                break;
            }
            key = page.nextCursor();
            page = service.pages.get(key);
        }
        return Collections.unmodifiableMap(merged);
    }

    /**
     * @return unmodifiable snapshot of the tools of every service the registry recorded, keyed
     *     by the lower-case service ID, each service's tools keyed by tool name
     */
    public synchronized Map<String, Map<String, McpTool>> getServices() {
        Map<String, Map<String, McpTool>> snapshot = new LinkedHashMap<>();
        for (String serviceId : services.keySet()) {
            Map<String, McpTool> tools = getTools(serviceId);
            if (!tools.isEmpty()) {
                snapshot.put(serviceId, tools);
            }
        }
        return Collections.unmodifiableMap(snapshot);
    }

    private static String cursorKey(String requestCursor) {
        return StringUtils.isBlank(requestCursor) ? FIRST_PAGE : requestCursor;
    }

    private McpTool parseTool(JsonNode node, Instant now) {
        if ((node == null) || !node.isObject()) {
            return null;
        }
        JsonNode nameNode = node.get(FIELD_NAME);
        if ((nameNode == null) || !nameNode.isTextual() || StringUtils.isBlank(nameNode.asText())) {
            return null;
        }
        JsonNode schemaNode = node.get(FIELD_INPUT_SCHEMA);
        return new McpTool(
            nameNode.asText(),
            textOrNull(node.get(FIELD_TITLE)),
            textOrNull(node.get(FIELD_DESCRIPTION)),
            (schemaNode == null) ? null : schemaNode.deepCopy(),
            sha256(canonicalJson(schemaNode)),
            sha256(canonicalJson(definition(node))),
            now
        );
    }

    /**
     * Builds the definition of a tool the Gateway pins (decision G2 of #5108): the {@code name},
     * {@code title}, {@code description}, {@code inputSchema}, {@code outputSchema} and
     * {@code annotations} of the tool as listed. A field the server does not declare is
     * {@code null}, so that the hash covers the whole definition the client sees and not only the
     * input schema (the tool-poisoning vector).
     *
     * @param node tool entry of a {@code tools/list} result
     * @return JSON object with the six fields of the definition
     */
    private static JsonNode definition(JsonNode node) {
        ObjectNode definition = JsonNodeFactory.instance.objectNode();
        for (String field : DEFINITION_FIELDS) {
            JsonNode value = node.get(field);
            definition.set(field, (value == null) ? NullNode.getInstance() : value);
        }
        return definition;
    }

    private static String textOrNull(JsonNode node) {
        return ((node == null) || !node.isTextual()) ? null : node.asText();
    }

    /**
     * Serializes a JSON document canonically: object fields are sorted by name, arrays keep their
     * order and no insignificant whitespace is emitted.
     */
    private String canonicalJson(JsonNode node) {
        if ((node == null) || node.isNull() || node.isMissingNode()) {
            return "null";
        }
        if (node.isObject()) {
            List<String> names = new ArrayList<>();
            node.fieldNames().forEachRemaining(names::add);
            Collections.sort(names);
            StringBuilder result = new StringBuilder("{");
            boolean first = true;
            for (String name : names) {
                if (!first) {
                    result.append(',');
                }
                first = false;
                result.append(quote(name)).append(':').append(canonicalJson(node.get(name)));
            }
            return result.append('}').toString();
        }
        if (node.isArray()) {
            StringBuilder result = new StringBuilder("[");
            for (int i = 0; i < node.size(); i++) {
                if (i > 0) {
                    result.append(',');
                }
                result.append(canonicalJson(node.get(i)));
            }
            return result.append(']').toString();
        }
        return node.toString();
    }

    private String quote(String value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize a JSON field name", e);
        }
    }

    private static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private record Page(Map<String, McpTool> tools, String nextCursor) {
    }

    private static final class ServiceTools {

        private final Map<String, Page> pages = new HashMap<>();

    }

}
