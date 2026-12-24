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
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.FileSystemResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Replaces the #5166 shell drift check (design Q11 of #5168).
 *
 * <p>Every leaf of {@code apiml-config.json} (after the Q5 alias table) must bind to a property
 * read by API ML. A leaf is bound when any of its candidate Spring property names (the leaf
 * itself and its {@code components.apiml} aliases) is read by:</p>
 * <ul>
 *   <li>a {@code @ConfigurationProperties} prefix and one of the class fields (relaxed binding);</li>
 *   <li>a {@code ${...}} placeholder in the main Java sources (covers {@code @Value} and other
 *       annotation placeholders);</li>
 *   <li>a {@code getProperty} / {@code getRequiredProperty} key in the main Java sources;</li>
 *   <li>a key of a packaged {@code application*.yml};</li>
 * </ul>
 * or when a Java derivation reads the leaf from the merged file (the {@code ZoweYaml*Derivation}
 * classes). Leaves that are deliberately JVM-level launcher options are listed in the checked-in
 * allowlist with a reason each.
 */
final class ZoweYamlBindingCheck {

    static final String SCHEMA = "apiml-package/src/main/resources/schemas/apiml-config.json";
    static final String ALLOWLIST = "apiml/src/test/resources/org/zowe/apiml/config/binding-allowlist.txt";

    private static final String DERIVATION_DIRECTORY = "apiml/src/main/java/org/zowe/apiml/config";

    private static final Pattern CLASS_DECLARATION = Pattern.compile("\\bclass\\s+([A-Za-z_][A-Za-z0-9_]*)");
    private static final Pattern CONFIGURATION_PROPERTIES =
        Pattern.compile("@ConfigurationProperties\\s*\\(([^)]*)\\)");
    private static final Pattern QUOTED = Pattern.compile("\"([^\"]*)\"");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{\\s*([A-Za-z0-9_.\\-\\[\\]]+)");
    private static final Pattern CONSTANT =
        Pattern.compile("(?:static\\s+final|final\\s+static)\\s+String\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*=\\s*\"([^\"]*)\"\\s*;");
    private static final Pattern GET_PROPERTY = Pattern.compile(
        "\\.(?:getProperty|getRequiredProperty)\\(\\s*(?:\"([^\"]+)\"(?=\\s*[,)])|([A-Za-z_][A-Za-z0-9_]*)(?=\\s*[,)]))");
    private static final Pattern GET_PROPERTY_SUFFIX = Pattern.compile(
        "\\.(?:getProperty|getRequiredProperty)\\(\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*\\+\\s*\"([^\"]*)\"");
    private static final Pattern PROJECT_DEPENDENCY = Pattern.compile("project\\(\\s*['\"]:([A-Za-z0-9_-]+)['\"]\\s*\\)");
    private static final Pattern MODIFIERS =
        Pattern.compile("^(?:(?:private|protected|public|static|final|transient|volatile)\\s+)+");
    private static final Pattern METHOD_RETURN =
        Pattern.compile("([A-Z][A-Za-z0-9_.]*)\\s+[a-z][A-Za-z0-9_]*\\s*\\([^)]*\\)");

    private static final Pattern DERIVATION_CONTEXT_READ = Pattern.compile(
        "context\\.(?:configs|zowe|gateway|discovery|cachingService|apiCatalog)(?:List)?\\(\\s*"
            + "(?:\"([^\"]+)\"|([A-Za-z_][A-Za-z0-9_]*))");
    private static final Pattern DERIVATION_HELPER_READ =
        Pattern.compile("(?:configOrDefault|storageOrDefault)\\(\\s*\"([^\"]+)\"");
    private static final Pattern DERIVATION_PUT_URL =
        Pattern.compile("putUrl\\([^,]+,[^,]+,\\s*\"([^\"]+)\"");
    private static final Pattern DERIVATION_PREFIX = Pattern.compile("\"([A-Za-z0-9_]+_)\"\\s*\\+");

    private static final Set<String> SCALAR_TYPES = Set.of(
        "String", "char", "boolean", "byte", "short", "int", "long", "float", "double",
        "Character", "Boolean", "Byte", "Short", "Integer", "Long", "Float", "Double",
        "BigInteger", "BigDecimal", "Duration", "URI", "URL");

    private static final Set<String> COLLECTION_TYPES = Set.of(
        "Map", "HashMap", "LinkedHashMap", "TreeMap", "List", "ArrayList", "LinkedList",
        "Set", "HashSet", "LinkedHashSet", "TreeSet", "Collection", "Iterable");

    private ZoweYamlBindingCheck() {
    }

    static List<String> check(Path repositoryRoot, Path schemaPath, Path allowlistPath) throws IOException {
        BindingIndex index = BindingIndex.forRepository(repositoryRoot);
        List<String> leaves = schemaLeaves(schemaPath);
        Set<String> leafSet = new LinkedHashSet<>(leaves);

        Map<String, String> allowlist = new LinkedHashMap<>();
        List<String> problems = parseAllowlist(allowlistPath, allowlist);

        ZoweYamlKeyAliases aliases = ZoweYamlKeyAliases.load();

        for (String leaf : leaves) {
            List<String> candidates = new ArrayList<>();
            candidates.add(leaf);
            for (ZoweYamlKeyAliases.Alias alias : aliases.aliasesForNamespace(ZoweYamlKeyAliases.CONFIGS_NAMESPACE)) {
                if (alias.sourceKey().equals(leaf)) {
                    candidates.add(alias.springKey());
                }
            }
            boolean bound = index.isDerivedRead(leaf)
                || candidates.stream().anyMatch(index::isRead)
                || candidates.stream().anyMatch(index::isConfigurationProperty);
            if (bound) {
                if (allowlist.containsKey(leaf)) {
                    problems.add("Allowlist entry " + leaf + " is stale: the schema key now binds to a property read by API ML; remove it from " + ALLOWLIST);
                }
            } else if (!allowlist.containsKey(leaf)) {
                problems.add("Schema key " + leaf + " has no binding to a property read by API ML"
                    + " (checked @ConfigurationProperties prefixes and fields, ${...} placeholders,"
                    + " getProperty/getRequiredProperty keys, packaged application*.yml keys and the merged-file derivations);"
                    + " add the binding or an allowlist entry with a reason in " + ALLOWLIST);
            }
        }

        for (String entry : allowlist.keySet()) {
            if (!leafSet.contains(entry)) {
                problems.add("Allowlist key " + entry + " is not a leaf of " + SCHEMA);
            }
        }
        return problems;
    }

    static List<String> schemaLeaves(Path schemaPath) throws IOException {
        JsonNode schema = new ObjectMapper().readTree(Files.readString(schemaPath, StandardCharsets.UTF_8));
        JsonNode definitions = schema.get("$defs");
        List<String> leaves = new ArrayList<>();
        walkSchema(schema, definitions, new ArrayList<>(), leaves);
        return leaves;
    }

    private static void walkSchema(JsonNode node, JsonNode definitions, List<String> path, List<String> leaves) {
        JsonNode resolved = resolveRef(node, definitions);
        if (!resolved.isObject()) {
            return;
        }
        JsonNode properties = resolved.get("properties");
        if (properties != null && properties.isObject() && properties.size() > 0) {
            properties.fieldNames().forEachRemaining(key -> {
                List<String> childPath = new ArrayList<>(path);
                childPath.add(key);
                walkSchema(properties.get(key), definitions, childPath, leaves);
            });
            return;
        }
        for (String combiner : List.of("allOf", "anyOf", "oneOf")) {
            JsonNode alternatives = resolved.get(combiner);
            if (alternatives != null && alternatives.isArray()) {
                boolean found = false;
                for (JsonNode alternative : alternatives) {
                    JsonNode candidate = resolveRef(alternative, definitions);
                    if (candidate.isObject() && candidate.has("properties") && candidate.get("properties").isObject()) {
                        found = true;
                        walkSchema(candidate, definitions, path, leaves);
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

    private static JsonNode resolveRef(JsonNode node, JsonNode definitions) {
        JsonNode current = node;
        Set<String> seen = new HashSet<>();
        while (current != null && current.isObject() && current.get("$ref") != null && current.get("$ref").isTextual()) {
            String ref = current.get("$ref").asText();
            if (!ref.startsWith("#/$defs/") || definitions == null) {
                break;
            }
            String name = ref.substring("#/$defs/".length());
            if (!seen.add(name) || !definitions.has(name)) {
                break;
            }
            current = definitions.get(name);
        }
        return current;
    }

    private static List<String> parseAllowlist(Path allowlistPath, Map<String, String> allowlist) throws IOException {
        List<String> problems = new ArrayList<>();
        if (!Files.isRegularFile(allowlistPath)) {
            problems.add("Allowlist file " + allowlistPath + " does not exist");
            return problems;
        }
        int lineNumber = 0;
        for (String raw : Files.readAllLines(allowlistPath, StandardCharsets.UTF_8)) {
            lineNumber++;
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String[] parts = line.split("\\s+", 2);
            String key = parts[0];
            String reason = parts.length > 1 ? parts[1].trim() : "";
            if (reason.isEmpty()) {
                problems.add(allowlistPath + ":" + lineNumber + ": allowlist entry " + key + " has no reason");
            }
            if (allowlist.containsKey(key)) {
                problems.add(allowlistPath + ":" + lineNumber + ": duplicate allowlist entry " + key);
                continue;
            }
            allowlist.put(key, reason);
        }
        return problems;
    }

    private static String canonical(String key) {
        String[] segments = key.split("\\.");
        StringBuilder result = new StringBuilder();
        for (String segment : segments) {
            if (!result.isEmpty()) {
                result.append('.');
            }
            int bracket = segment.indexOf('[');
            String base = bracket >= 0 ? segment.substring(0, bracket) : segment;
            String suffix = bracket >= 0 ? segment.substring(bracket) : "";
            String kebab = base.replaceAll("(\\d|[a-z])([A-Z])", "$1-$2").toLowerCase(Locale.ROOT);
            result.append(kebab).append(suffix);
        }
        return result.toString();
    }

    private static void addKey(Set<String> keys, String key) {
        if (key == null || key.isBlank()) {
            return;
        }
        keys.add(key);
        String canonical = canonical(key);
        keys.add(canonical);
        keys.add(canonical.replaceAll("\\[\\d+\\]", ""));
    }

    private static String sanitize(String key) {
        return key.replaceAll("[^A-Za-z0-9]", "_");
    }

    /**
     * Masks comments, string and char literals with spaces, keeping the string length so that
     * offsets are identical to the original source.
     */
    private static String maskJava(String text) {
        char[] out = text.toCharArray();
        int length = text.length();
        int i = 0;
        while (i < length) {
            char c = text.charAt(i);
            if (c == '/' && i + 1 < length && text.charAt(i + 1) == '/') {
                while (i < length && text.charAt(i) != '\n') {
                    out[i++] = ' ';
                }
            } else if (c == '/' && i + 1 < length && text.charAt(i + 1) == '*') {
                out[i++] = ' ';
                out[i++] = ' ';
                while (i < length && !(text.charAt(i) == '*' && i + 1 < length && text.charAt(i + 1) == '/')) {
                    if (text.charAt(i) != '\n') {
                        out[i] = ' ';
                    }
                    i++;
                }
                if (i + 1 < length) {
                    out[i++] = ' ';
                    out[i++] = ' ';
                }
            } else if (c == '"' && i + 2 < length && text.charAt(i + 1) == '"' && text.charAt(i + 2) == '"') {
                out[i++] = ' ';
                out[i++] = ' ';
                out[i++] = ' ';
                while (i < length && !(text.charAt(i) == '"' && i + 2 < length
                    && text.charAt(i + 1) == '"' && text.charAt(i + 2) == '"')) {
                    if (text.charAt(i) != '\n') {
                        out[i] = ' ';
                    }
                    i++;
                }
                if (i + 2 < length) {
                    out[i++] = ' ';
                    out[i++] = ' ';
                    out[i++] = ' ';
                }
            } else if (c == '"') {
                out[i++] = ' ';
                while (i < length) {
                    char d = text.charAt(i);
                    if (d == '\\') {
                        out[i++] = ' ';
                        if (i < length) {
                            out[i++] = ' ';
                        }
                        continue;
                    }
                    out[i++] = ' ';
                    if (d == '"') {
                        break;
                    }
                }
            } else if (c == '\'') {
                out[i++] = ' ';
                while (i < length) {
                    char d = text.charAt(i);
                    if (d == '\\') {
                        out[i++] = ' ';
                        if (i < length) {
                            out[i++] = ' ';
                        }
                        continue;
                    }
                    out[i++] = ' ';
                    if (d == '\'') {
                        break;
                    }
                }
            } else {
                i++;
            }
        }
        return new String(out);
    }

    private static int matchingBrace(String masked, int openIndex) {
        int depth = 0;
        for (int i = openIndex; i < masked.length(); i++) {
            char c = masked.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return masked.length() - 1;
    }

    private static List<Field> parseFields(String maskedBody) {
        List<Field> fields = new ArrayList<>();
        int segmentStart = 0;
        int i = 0;
        while (i < maskedBody.length()) {
            char c = maskedBody.charAt(i);
            if (c == '{') {
                int close = matchingBrace(maskedBody, i);
                i = close + 1;
                segmentStart = i;
                continue;
            }
            if (c == ';') {
                addField(fields, maskedBody.substring(segmentStart, i));
                segmentStart = i + 1;
            }
            i++;
        }
        return fields;
    }

    private static void addField(List<Field> fields, String segment) {
        String declaration = segment.trim();
        if (declaration.isEmpty()) {
            return;
        }
        while (declaration.startsWith("@")) {
            declaration = declaration.replaceFirst("^@[A-Za-z0-9_.]+(?:\\s*\\([^)]*\\))?\\s*", "");
        }
        int equals = declaration.indexOf('=');
        if (equals >= 0) {
            declaration = declaration.substring(0, equals);
        }
        if (declaration.contains("(")) {
            return;
        }
        Matcher modifiers = MODIFIERS.matcher(declaration);
        if (modifiers.find()) {
            String matched = modifiers.group();
            if (matched.contains("static")) {
                return;
            }
            declaration = declaration.substring(matched.length());
        }
        declaration = declaration.trim();
        Field field = parseField(declaration);
        if (field != null) {
            fields.add(field);
        }
    }

    /**
     * Parses a field declaration of the form {@code <type> <name>}, where the type may contain
     * spaces and generic arguments (for example {@code Map<String, String> cache}). Parsed by
     * hand rather than with a regular expression so the scan is linear.
     *
     * @return the field, or null when the declaration is not {@code <type> <name>}
     */
    private static Field parseField(String declaration) {
        int nameStart = declaration.length();
        while (nameStart > 0 && isIdentifierPart(declaration.charAt(nameStart - 1))) {
            nameStart--;
        }
        if (nameStart == declaration.length() || !isIdentifierStart(declaration.charAt(nameStart))) {
            return null;
        }
        int typeEnd = nameStart;
        while (typeEnd > 0 && isWhitespace(declaration.charAt(typeEnd - 1))) {
            typeEnd--;
        }
        if (typeEnd == nameStart || typeEnd == 0) {
            return null;
        }
        return new Field(unbox(declaration.substring(0, typeEnd)), declaration.substring(nameStart));
    }

    private static boolean isIdentifierStart(char character) {
        return (character >= 'A' && character <= 'Z') || (character >= 'a' && character <= 'z')
            || character == '_';
    }

    private static boolean isIdentifierPart(char character) {
        return isIdentifierStart(character) || (character >= '0' && character <= '9');
    }

    private static boolean isWhitespace(char character) {
        return character == ' ' || character == '\t' || character == '\n' || character == '\r'
            || character == '\f' || character == '\u000B';
    }

    private static String unbox(String type) {
        return type.replaceAll("@[A-Za-z0-9_.]+(?:\\([^)]*\\))?\\s*", "").trim();
    }

    private static String simpleType(String type) {
        String raw = rawType(type);
        int dot = raw.lastIndexOf('.');
        return dot >= 0 ? raw.substring(dot + 1) : raw;
    }

    private static String rawType(String type) {
        String cleaned = type.trim();
        int generic = cleaned.indexOf('<');
        if (generic >= 0) {
            cleaned = cleaned.substring(0, generic);
        }
        cleaned = cleaned.replace("[]", "").trim();
        return cleaned;
    }

    private record Field(String type, String name) {
    }

    private record ClassBody(String file, String maskedBody, String declaration) {
    }

    private static final class BindingIndex {

        private static final Map<Path, BindingIndex> CACHE = new HashMap<>();

        private final Set<String> readKeys = new HashSet<>();
        private final Set<String> configurationPaths = new HashSet<>();
        private final Set<String> configurationOpenPaths = new HashSet<>();
        private final Set<String> derivationKeys = new HashSet<>();
        private final Set<String> derivationPrefixes = new HashSet<>();

        private BindingIndex() {
        }

        static synchronized BindingIndex forRepository(Path repositoryRoot) throws IOException {
            Path root = repositoryRoot.toAbsolutePath().normalize();
            BindingIndex cached = CACHE.get(root);
            if (cached == null) {
                cached = build(root);
                CACHE.put(root, cached);
            }
            return cached;
        }

        private static BindingIndex build(Path root) throws IOException {
            BindingIndex index = new BindingIndex();
            Set<String> modules = modulesPackagedIntoApiml(root);
            Map<String, List<ClassBody>> classes = new HashMap<>();

            List<Path> javaFiles = new ArrayList<>();
            List<Path> yamlFiles = new ArrayList<>();
            for (String module : modules) {
                Path moduleDirectory = root.resolve(module);
                Path javaDirectory = moduleDirectory.resolve("src/main/java");
                if (Files.isDirectory(javaDirectory)) {
                    try (Stream<Path> stream = Files.walk(javaDirectory)) {
                        stream.filter(Files::isRegularFile)
                            .filter(file -> file.toString().endsWith(".java"))
                            .sorted()
                            .forEach(javaFiles::add);
                    }
                }
                Path resourcesDirectory = moduleDirectory.resolve("src/main/resources");
                if (Files.isDirectory(resourcesDirectory)) {
                    try (Stream<Path> stream = Files.walk(resourcesDirectory)) {
                        stream.filter(Files::isRegularFile)
                            .filter(file -> {
                                String name = file.getFileName().toString();
                                return name.startsWith("application") && (name.endsWith(".yml") || name.endsWith(".yaml"));
                            })
                            .sorted()
                            .forEach(yamlFiles::add);
                    }
                }
            }

            Map<Path, String[]> maskedFiles = new HashMap<>();
            for (Path file : javaFiles) {
                String original = Files.readString(file, StandardCharsets.UTF_8);
                String masked = maskJava(original);
                maskedFiles.put(file, new String[] {original, masked});
                indexClassBodies(classes, file, masked);
            }

            for (Path file : javaFiles) {
                String[] texts = maskedFiles.get(file);
                String original = texts[0];
                String masked = texts[1];
                indexJavaFile(index, classes, file, original, masked);
            }

            for (Path yaml : yamlFiles) {
                YamlPropertiesFactoryBean factory = new YamlPropertiesFactoryBean();
                factory.setResources(new FileSystemResource(yaml));
                Properties properties = factory.getObject();
                if (properties != null) {
                    for (Object key : properties.keySet()) {
                        addKey(index.readKeys, String.valueOf(key));
                    }
                }
            }

            indexDerivations(root, index);
            return index;
        }

        private static void indexClassBodies(Map<String, List<ClassBody>> classes, Path file, String masked) {
            Matcher matcher = CLASS_DECLARATION.matcher(masked);
            while (matcher.find()) {
                int open = masked.indexOf('{', matcher.end());
                if (open < 0) {
                    continue;
                }
                int close = matchingBrace(masked, open);
                String declaration = masked.substring(matcher.end(), open).trim();
                String body = masked.substring(open + 1, close);
                classes.computeIfAbsent(matcher.group(1), key -> new ArrayList<>())
                    .add(new ClassBody(file.toString(), body, declaration));
            }
        }

        private static void indexJavaFile(BindingIndex index, Map<String, List<ClassBody>> classes,
                                          Path file, String original, String masked) {
            Matcher placeholders = PLACEHOLDER.matcher(original);
            while (placeholders.find()) {
                addKey(index.readKeys, placeholders.group(1));
            }

            Map<String, String> constants = new HashMap<>();
            Matcher constantMatcher = CONSTANT.matcher(original);
            while (constantMatcher.find()) {
                constants.put(constantMatcher.group(1), constantMatcher.group(2));
            }
            Matcher getProperty = GET_PROPERTY.matcher(original);
            while (getProperty.find()) {
                if (getProperty.group(1) != null) {
                    addKey(index.readKeys, getProperty.group(1));
                } else {
                    String value = constants.get(getProperty.group(2));
                    if (value != null) {
                        addKey(index.readKeys, value);
                    }
                }
            }
            Matcher suffix = GET_PROPERTY_SUFFIX.matcher(original);
            while (suffix.find()) {
                String value = constants.get(suffix.group(1));
                if (value != null) {
                    addKey(index.readKeys, value + suffix.group(2));
                }
            }

            Matcher configuration = CONFIGURATION_PROPERTIES.matcher(original);
            while (configuration.find()) {
                Matcher quoted = QUOTED.matcher(configuration.group(1));
                if (!quoted.find()) {
                    continue;
                }
                String prefix = quoted.group(1).trim();
                int open = masked.indexOf('{', configuration.end());
                if (prefix.isEmpty() || open < 0) {
                    continue;
                }
                String declaration = original.substring(configuration.end(), open);
                String className = null;
                Matcher classMatcher = CLASS_DECLARATION.matcher(masked.substring(configuration.end(), open));
                if (classMatcher.find()) {
                    className = classMatcher.group(1);
                } else {
                    Matcher method = METHOD_RETURN.matcher(declaration);
                    while (method.find()) {
                        className = method.group(1);
                    }
                }
                if (className == null) {
                    index.configurationOpenPaths.add(canonical(prefix));
                    continue;
                }
                index.collectConfigurationPaths(classes, prefix, className, file.toString(),
                    new ArrayDeque<>(), index.configurationPaths, index.configurationOpenPaths);
            }
        }

        private static void indexDerivations(Path root, BindingIndex index) throws IOException {
            Path directory = root.resolve(DERIVATION_DIRECTORY);
            if (!Files.isDirectory(directory)) {
                throw new IOException("Missing derivation directory " + directory);
            }
            List<Path> files = new ArrayList<>();
            try (Stream<Path> stream = Files.list(directory)) {
                stream.filter(Files::isRegularFile)
                    .filter(file -> {
                        String name = file.getFileName().toString();
                        return name.startsWith("ZoweYaml") && name.endsWith("Derivation.java");
                    })
                    .sorted()
                    .forEach(files::add);
            }
            for (Path file : files) {
                String source = Files.readString(file, StandardCharsets.UTF_8);
                Map<String, String> constants = stringConstants(source);
                Matcher contextRead = DERIVATION_CONTEXT_READ.matcher(source);
                while (contextRead.find()) {
                    addKey(index.derivationKeys, derivationReadKey(contextRead, constants));
                }
                Matcher helperRead = DERIVATION_HELPER_READ.matcher(source);
                while (helperRead.find()) {
                    String key = helperRead.group(1);
                    addKey(index.derivationKeys, key);
                    if (source.contains("storageOrDefault")) {
                        addKey(index.derivationKeys, "apiml_storage_" + key);
                        addKey(index.derivationKeys, "storage_" + key);
                    }
                }
                Matcher putUrl = DERIVATION_PUT_URL.matcher(source);
                while (putUrl.find()) {
                    addKey(index.derivationKeys, putUrl.group(1));
                }
                Matcher prefix = DERIVATION_PREFIX.matcher(source);
                while (prefix.find()) {
                    index.derivationPrefixes.add(prefix.group(1));
                }
            }
        }

        private static Map<String, String> stringConstants(String source) {
            Map<String, String> constants = new HashMap<>();
            Matcher constant = CONSTANT.matcher(source);
            while (constant.find()) {
                constants.put(constant.group(1), constant.group(2));
            }
            return constants;
        }

        /**
         * Resolves the key of a derivation context read, which is either a string literal or a
         * String constant declared in the same derivation file.
         */
        private static String derivationReadKey(Matcher contextRead, Map<String, String> constants) {
            if (contextRead.group(1) != null) {
                return contextRead.group(1);
            }
            return constants.get(contextRead.group(2));
        }

        private void collectConfigurationPaths(Map<String, List<ClassBody>> classes, String prefix,
                                               String className, String preferredFile, Deque<String> chain,
                                               Set<String> exact, Set<String> open) {
            String canonicalPrefix = canonical(prefix);
            ClassBody body = resolveClass(classes, className, preferredFile);
            if (body == null || chain.contains(className)) {
                open.add(canonicalPrefix);
                return;
            }
            if (body.declaration().contains("extends")) {
                open.add(canonicalPrefix);
                return;
            }
            chain.push(className);
            for (Field field : parseFields(body.maskedBody())) {
                String path = canonicalPrefix + "." + canonical(field.name());
                String simple = simpleType(field.type());
                if (COLLECTION_TYPES.contains(simple)) {
                    open.add(path);
                } else if (SCALAR_TYPES.contains(simple)) {
                    exact.add(path);
                } else if (resolveClass(classes, simple, body.file()) != null) {
                    collectConfigurationPaths(classes, path, simple, body.file(), chain, exact, open);
                } else {
                    open.add(path);
                }
            }
            chain.pop();
        }

        private static ClassBody resolveClass(Map<String, List<ClassBody>> classes, String name, String preferredFile) {
            List<ClassBody> candidates = classes.get(name);
            if (candidates == null || candidates.isEmpty()) {
                return null;
            }
            for (ClassBody candidate : candidates) {
                if (candidate.file().equals(preferredFile)) {
                    return candidate;
                }
            }
            return candidates.get(0);
        }

        private static Set<String> modulesPackagedIntoApiml(Path root) throws IOException {
            Set<String> modules = new TreeSet<>();
            Deque<String> queue = new ArrayDeque<>();
            queue.add("apiml");
            while (!queue.isEmpty()) {
                String module = queue.poll();
                if (!modules.add(module)) {
                    continue;
                }
                Path buildFile = root.resolve(module).resolve("build.gradle");
                if (!Files.isRegularFile(buildFile)) {
                    continue;
                }
                for (String line : Files.readAllLines(buildFile, StandardCharsets.UTF_8)) {
                    int comment = line.indexOf("//");
                    String code = comment >= 0 ? line.substring(0, comment) : line;
                    Matcher matcher = PROJECT_DEPENDENCY.matcher(code);
                    while (matcher.find()) {
                        if (code.substring(0, matcher.start()).toLowerCase(Locale.ROOT).contains("test")) {
                            continue;
                        }
                        queue.add(matcher.group(1));
                    }
                }
            }
            return modules;
        }

        boolean isRead(String key) {
            return variants(key).stream().anyMatch(readKeys::contains);
        }

        boolean isConfigurationProperty(String key) {
            for (String variant : variants(key)) {
                if (configurationPaths.contains(variant)) {
                    return true;
                }
                for (String open : configurationOpenPaths) {
                    if (variant.equals(open) || variant.startsWith(open + ".")) {
                        return true;
                    }
                }
            }
            return false;
        }

        boolean isDerivedRead(String leaf) {
            String key = sanitize(leaf);
            if (derivationKeys.contains(key)) {
                return true;
            }
            for (String prefix : derivationPrefixes) {
                if (key.startsWith(prefix)) {
                    return true;
                }
            }
            return false;
        }

        private static List<String> variants(String key) {
            Set<String> variants = new LinkedHashSet<>();
            variants.add(key);
            String canonical = canonical(key);
            variants.add(canonical);
            variants.add(canonical.replaceAll("\\[\\d+\\]", ""));
            return new ArrayList<>(variants);
        }
    }

}
