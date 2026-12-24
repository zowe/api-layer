/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Generates the zowe.yaml key alias table from the frozen reference launcher and schema.
 *
 * <p>The generator is the single source of the checked-in resource
 * {@code apiml/src/main/resources/org/zowe/apiml/config/zowe-yaml-key-aliases.json}; the unit test
 * {@code ZoweYamlKeyAliasTableTest} asserts that the resource matches this generator's output.
 * To regenerate the resource run {@code main} with the reference start.sh, the reference
 * apiml-config.json and the output path as arguments.</p>
 */
public final class ZoweYamlKeyAliasTableGenerator {

    public static final String REFERENCE = "apiml-package/src/main/resources/bin/start.sh@861094c1717dba3ab632d72e37c072e756a0579e";

    private static final Pattern D_OPTION = Pattern.compile("-D([A-Za-z0-9_][A-Za-z0-9_.\\-]*)=");
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private ZoweYamlKeyAliasTableGenerator() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length < 2) {
            throw new IllegalArgumentException("Usage: ZoweYamlKeyAliasTableGenerator <reference-start.sh> <reference-apiml-config.json> [output]");
        }
        ObjectMapper mapper = new ObjectMapper();
        JsonNode table = generate(Path.of(args[0]), Path.of(args[1]));
        String json = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(table) + "\n";
        if (args.length >= 3) {
            Files.writeString(Path.of(args[2]), json, StandardCharsets.UTF_8);
        } else {
            System.out.print(json);
        }
    }

    /**
     * @return every leaf of the apiml-config.json schema as a dotted path relative to
     *         {@code components.apiml}, the same paths the alias table maps.
     */
    static List<String> schemaLeaves(Path schemaJson) throws IOException {
        JsonNode schema = new ObjectMapper().readTree(Files.readString(schemaJson, StandardCharsets.UTF_8));
        return flattenSchema(schema);
    }

    public static JsonNode generate(Path startSh, Path schemaJson) throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        JsonNode schema = mapper.readTree(Files.readString(schemaJson, StandardCharsets.UTF_8));
        Map<String, String> configsVariableToPath = configsVariableToPath(schema);

        List<String> lines = Files.readAllLines(startSh, StandardCharsets.UTF_8);
        Map<String, List<String>> shellVariables = new LinkedHashMap<>();
        Pattern assignment = Pattern.compile("^([A-Za-z_][A-Za-z0-9_]*)=(.*)$");
        List<Alias> aliases = new ArrayList<>();
        List<LegacySource> legacySources = new ArrayList<>();
        Set<String> aliasKeys = new HashSet<>();
        Set<String> legacyKeys = new HashSet<>();

        for (int index = 0; index < lines.size(); index++) {
            String line = lines.get(index);
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            Matcher assignmentMatcher = assignment.matcher(trimmed);
            if (assignmentMatcher.matches() && !assignmentMatcher.group(1).startsWith("ZWE_")) {
                List<String> assignedChain = parseChain(assignmentMatcher.group(2));
                if (!assignedChain.isEmpty()) {
                    shellVariables.put(assignmentMatcher.group(1), assignedChain);
                }
            }
            Matcher matcher = D_OPTION.matcher(line);
            while (matcher.find()) {
                String springKey = matcher.group(1);
                String valueExpression = line.substring(matcher.end()).trim();
                int nextOption = valueExpression.indexOf(" -D");
                if (nextOption >= 0) {
                    valueExpression = valueExpression.substring(0, nextOption).trim();
                }
                if (valueExpression.endsWith("\\")) {
                    valueExpression = valueExpression.substring(0, valueExpression.length() - 1).trim();
                }
                List<String> chain = expandShellVariables(parseChain(valueExpression), shellVariables);
                if (chain.isEmpty()) {
                    continue;
                }
                int lineNumber = index + 1;
                for (int depth = 0; depth < chain.size(); depth++) {
                    String variable = chain.get(depth);
                    if (variable.startsWith("ZWE_configs_")) {
                        String sourcePath = configsVariableToPath.get(variable);
                        if (sourcePath == null) {
                            throw new IllegalStateException("Cannot resolve " + variable + " at " + startSh + ":" + lineNumber);
                        }
                        boolean deprecated = sourcePath.startsWith("storage.") || "internal.discovery.port".equals(sourcePath);
                        if (!sourcePath.equals(springKey)) {
                            addAlias(aliases, aliasKeys, new Alias("configs", sourcePath, springKey, lineNumber,
                                depth, deprecated, deprecated ? "apiml." + sourcePath : null));
                        }
                    } else if (variable.startsWith("ZWE_components_")) {
                        String namespace = legacyNamespace(variable);
                        String suffix = variable.substring(legacyPrefix(variable).length());
                        String sourcePath = configsVariableToPath.get("ZWE_configs_" + suffix);
                        if (sourcePath == null) {
                            throw new IllegalStateException("Cannot resolve " + variable + " at " + startSh + ":" + lineNumber);
                        }
                        addLegacySource(legacySources, legacyKeys,
                            new LegacySource(namespace, sourcePath, springKey, lineNumber));
                        if (!sourcePath.equals(springKey)) {
                            addAlias(aliases, aliasKeys, new Alias(namespace, sourcePath, springKey, lineNumber,
                                depth, false, null));
                        }
                    }
                }
            }
        }

        ObjectMapper output = new ObjectMapper();
        ObjectNode root = output.createObjectNode();
        root.put("reference", REFERENCE);
        ArrayNode aliasesNode = root.putArray("aliases");
        for (Alias alias : aliases) {
            ObjectNode node = aliasesNode.addObject();
            node.put("namespace", alias.namespace());
            node.put("sourceKey", alias.sourceKey());
            node.put("springKey", alias.springKey());
            node.put("line", alias.line());
            node.put("fallbackDepth", alias.fallbackDepth());
            node.put("deprecated", alias.deprecated());
            if (alias.replacementKey() != null) {
                node.put("replacementKey", alias.replacementKey());
            }
        }
        ArrayNode legacyNode = root.putArray("legacySources");
        for (LegacySource legacySource : legacySources) {
            ObjectNode node = legacyNode.addObject();
            node.put("namespace", legacySource.namespace());
            node.put("sourceKey", legacySource.sourceKey());
            node.put("springKey", legacySource.springKey());
            node.put("line", legacySource.line());
        }
        return root;
    }

    private static List<String> expandShellVariables(List<String> chain, Map<String, List<String>> shellVariables) {
        List<String> expanded = new ArrayList<>();
        for (String variable : chain) {
            if (!variable.startsWith("ZWE_configs_") && !variable.startsWith("ZWE_components_")
                && shellVariables.containsKey(variable)) {
                expanded.addAll(shellVariables.get(variable));
            } else {
                expanded.add(variable);
            }
        }
        return expanded;
    }

    static String variableNameFor(String namespace, String sourceKey) {
        String path = sourceKey.replace('.', '_').replace('-', '_');
        if ("configs".equals(namespace)) {
            return "ZWE_configs_" + path;
        }
        return "ZWE_components_" + namespace.replace('-', '_') + "_" + path;
    }

    private static void addAlias(List<Alias> aliases, Set<String> seen, Alias alias) {
        String key = alias.namespace() + "|" + alias.sourceKey() + "|" + alias.springKey();
        if (seen.add(key)) {
            aliases.add(alias);
        }
    }

    private static void addLegacySource(List<LegacySource> sources, Set<String> seen, LegacySource source) {
        String key = source.namespace() + "|" + source.sourceKey() + "|" + source.springKey();
        if (seen.add(key)) {
            sources.add(source);
        }
    }

    private static String legacyPrefix(String variable) {
        if (variable.startsWith("ZWE_components_caching_service_")) {
            return "ZWE_components_caching_service_";
        }
        if (variable.startsWith("ZWE_components_api_catalog_")) {
            return "ZWE_components_api_catalog_";
        }
        if (variable.startsWith("ZWE_components_gateway_")) {
            return "ZWE_components_gateway_";
        }
        if (variable.startsWith("ZWE_components_discovery_")) {
            return "ZWE_components_discovery_";
        }
        throw new IllegalStateException("Unknown legacy component variable " + variable);
    }

    private static String legacyNamespace(String variable) {
        String prefix = legacyPrefix(variable);
        if (prefix.contains("caching_service")) {
            return "caching-service";
        }
        if (prefix.contains("api_catalog")) {
            return "api-catalog";
        }
        if (prefix.contains("gateway")) {
            return "gateway";
        }
        return "discovery";
    }

    private static Map<String, String> configsVariableToPath(JsonNode schema) {
        Map<String, String> result = new LinkedHashMap<>();
        for (String leaf : flattenSchema(schema)) {
            result.put("ZWE_configs_" + variableName(leaf), leaf);
            if (leaf.startsWith("apiml.")) {
                String deprecated = leaf.substring("apiml.".length());
                result.put("ZWE_configs_" + variableName(deprecated), deprecated);
            }
        }
        result.put("ZWE_configs_zowe_network_server_listenAddresses", "zowe.network.server.listenAddresses");
        result.put("ZWE_configs_internal_discovery_address", "internal.discovery.address");
        return result;
    }

    private static String variableName(String path) {
        return path.replace('.', '_').replace('-', '_');
    }

    private static List<String> flattenSchema(JsonNode schema) {
        List<String> leaves = new ArrayList<>();
        JsonNode defsNode = schema.get("$defs");
        Map<String, JsonNode> defs = new LinkedHashMap<>();
        if (defsNode != null && defsNode.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = defsNode.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                defs.put(field.getKey(), field.getValue());
            }
        }
        walkSchema(schema, new ArrayList<>(), defs, leaves);
        return leaves;
    }

    private static JsonNode resolve(JsonNode node, Map<String, JsonNode> defs) {
        Set<String> seen = new HashSet<>();
        JsonNode current = node;
        while (current != null && current.isObject() && current.has("$ref") && current.get("$ref").isTextual()) {
            String ref = current.get("$ref").asText();
            if (!ref.startsWith("#/$defs/")) {
                break;
            }
            String name = ref.substring("#/$defs/".length());
            if (!seen.add(name) || !defs.containsKey(name)) {
                break;
            }
            current = defs.get(name);
        }
        return current;
    }

    private static void walkSchema(JsonNode node, List<String> path, Map<String, JsonNode> defs, List<String> leaves) {
        JsonNode resolved = resolve(node, defs);
        if (resolved == null || !resolved.isObject()) {
            return;
        }
        JsonNode properties = resolved.get("properties");
        if (properties != null && properties.isObject() && properties.size() > 0) {
            Iterator<Map.Entry<String, JsonNode>> fields = properties.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                List<String> next = new ArrayList<>(path);
                next.add(field.getKey());
                walkSchema(field.getValue(), next, defs, leaves);
            }
            return;
        }
        for (String combiner : List.of("allOf", "anyOf", "oneOf")) {
            JsonNode alternatives = resolved.get(combiner);
            if (alternatives != null && alternatives.isArray()) {
                boolean found = false;
                for (JsonNode alternative : alternatives) {
                    JsonNode resolvedAlternative = resolve(alternative, defs);
                    if (resolvedAlternative != null && resolvedAlternative.isObject()
                        && resolvedAlternative.has("properties") && resolvedAlternative.get("properties").isObject()) {
                        found = true;
                        walkSchema(resolvedAlternative, path, defs, leaves);
                    }
                }
                if (found) {
                    return;
                }
            }
        }
        if (!path.isEmpty()) {
            leaves.add(String.join(".", path));
        }
    }

    static List<String> parseChain(String expression) {
        String current = expression.trim();
        if (current.startsWith("\"") && current.endsWith("\"") && current.length() >= 2) {
            current = current.substring(1, current.length() - 1).trim();
        } else if (current.endsWith("\"")) {
            current = current.substring(0, current.length() - 1).trim();
        } else if (current.startsWith("\"")) {
            current = current.substring(1).trim();
        }
        List<String> variables = new ArrayList<>();
        while (true) {
            int close = expressionEnd(current);
            if (close < 0) {
                break;
            }
            String inner = current.substring(2, close);
            int separator = findTopLevelDefault(inner);
            if (separator < 0) {
                String name = inner.trim();
                if (IDENTIFIER.matcher(name).matches()) {
                    variables.add(name);
                }
                break;
            }
            String name = inner.substring(0, separator).trim();
            if (IDENTIFIER.matcher(name).matches()) {
                variables.add(name);
            }
            String rest = inner.substring(separator + 2).trim();
            if (rest.startsWith("\"") && rest.endsWith("\"") && rest.length() >= 2) {
                rest = rest.substring(1, rest.length() - 1).trim();
            } else if (rest.endsWith("\"")) {
                rest = rest.substring(0, rest.length() - 1).trim();
            }
            current = rest;
            if (expressionEnd(current) < 0) {
                break;
            }
        }
        return variables;
    }

    private static int expressionEnd(String expression) {
        if (!expression.startsWith("${")) {
            return -1;
        }
        int close = matchingCloseBrace(expression);
        if (close < 0) {
            return -1;
        }
        for (int index = close + 1; index < expression.length(); index++) {
            char trailing = expression.charAt(index);
            if (trailing != '}' && trailing != '"' && !Character.isWhitespace(trailing)) {
                return -1;
            }
        }
        return close;
    }

    private static int matchingCloseBrace(String expression) {
        int depth = 0;
        for (int index = 0; index < expression.length(); index++) {
            char character = expression.charAt(index);
            if (character == '{') {
                depth++;
            } else if (character == '}') {
                depth--;
                if (depth == 0) {
                    return index;
                }
            }
        }
        return -1;
    }

    private static int findTopLevelDefault(String inner) {
        int depth = 0;
        for (int index = 0; index < inner.length(); index++) {
            char character = inner.charAt(index);
            if (character == '{') {
                depth++;
            } else if (character == '}') {
                depth--;
            } else if (depth == 0 && character == ':' && index + 1 < inner.length() && inner.charAt(index + 1) == '-') {
                return index;
            }
        }
        return -1;
    }

    record Alias(String namespace, String sourceKey, String springKey, int line, int fallbackDepth,
                 boolean deprecated, String replacementKey) {
    }

    record LegacySource(String namespace, String sourceKey, String springKey, int line) {
    }

}
