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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Generates {@code CHANGED-KEYS.md}, the list of configuration keys whose override path
 * changed with #5168 (story AC 8, design D1).
 *
 * <p>The file is generated from checked-in sources only: the zowe.yaml key alias table
 * ({@code zowe-yaml-key-aliases.json}, itself generated from the reference launcher), the
 * {@code apiml-config.json} schema and the thin launcher (for the keys it still reads from
 * {@code ZWE_configs_*}). {@code ZoweYamlChangedKeysTest} asserts that the checked-in file
 * matches this generator's output. To regenerate the file run {@code main} with the alias
 * table, the schema, the thin start.sh and the output path as arguments.</p>
 */
public final class ZoweYamlChangedKeysGenerator {

    public static final String OUTPUT = "apiml-package/src/test/resources/config-parity/CHANGED-KEYS.md";
    public static final String ALIAS_TABLE = "apiml/src/main/resources/org/zowe/apiml/config/zowe-yaml-key-aliases.json";
    public static final String SCHEMA = "apiml-package/src/main/resources/schemas/apiml-config.json";
    public static final String THIN_LAUNCHER = "apiml-package/src/main/resources/bin/start.sh";

    private static final String CONFIGS = ZoweYamlKeyAliases.CONFIGS_NAMESPACE;
    private static final Pattern CONFIGS_VARIABLE = Pattern.compile("ZWE_configs_[A-Za-z0-9_]+");

    /**
     * Keys the launcher reads that come from the shared Zowe component base schema rather than
     * from {@code apiml-config.json} (reference start.sh:157-160: ZWE_configs_certificate_* and
     * ZWE_zowe_certificate_* come from zowe.certificate.*, the others from the base schema).
     */
    private static final Map<String, String> BASE_SCHEMA_KEYS = Map.of(
        "ZWE_configs_zowe_network_client_tls_ciphers", "zowe.network.client.tls.ciphers",
        "ZWE_configs_zowe_network_server_tls_ciphers", "zowe.network.server.tls.ciphers");

    private ZoweYamlChangedKeysGenerator() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length < 3) {
            throw new IllegalArgumentException("Usage: ZoweYamlChangedKeysGenerator <zowe-yaml-key-aliases.json>"
                + " <apiml-config.json> <start.sh> [output]");
        }
        String markdown = generate(Path.of(args[0]), Path.of(args[1]), Path.of(args[2]));
        if (args.length >= 4) {
            Files.writeString(Path.of(args[3]), markdown, StandardCharsets.UTF_8);
        } else {
            System.out.print(markdown);
        }
    }

    public static String generate(Path aliasesJson, Path schemaJson, Path thinLauncher) throws IOException {
        JsonNode table = new ObjectMapper().readTree(Files.readString(aliasesJson, StandardCharsets.UTF_8));
        List<String> schemaLeaves = ZoweYamlKeyAliasTableGenerator.schemaLeaves(schemaJson);

        Map<String, Set<String>> configsAliases = new TreeMap<>();
        Map<String, String> deprecated = new TreeMap<>();
        for (JsonNode node : table.get("aliases")) {
            if (!CONFIGS.equals(node.get("namespace").asText())) {
                continue;
            }
            String sourceKey = node.get("sourceKey").asText();
            configsAliases.computeIfAbsent(sourceKey, key -> new TreeSet<>()).add(node.get("springKey").asText());
            if (node.path("deprecated").asBoolean(false)) {
                deprecated.put(sourceKey, node.path("replacementKey").asText());
            }
        }
        Set<LegacyKey> legacyKeys = new TreeSet<>();
        for (JsonNode node : table.get("legacySources")) {
            legacyKeys.add(new LegacyKey(node.get("namespace").asText(), node.get("sourceKey").asText()));
        }

        Set<String> keys = new TreeSet<>(schemaLeaves);
        keys.addAll(configsAliases.keySet());
        Map<String, String> keysByVariable = new TreeMap<>();
        for (String key : keys) {
            keysByVariable.put(configsVariable(key), key);
        }
        for (String key : deprecated.keySet()) {
            keysByVariable.put(configsVariable(key), key);
        }
        keysByVariable.putAll(BASE_SCHEMA_KEYS);

        StringBuilder markdown = new StringBuilder();
        markdown.append("# Configuration keys whose override path changed (#5168)\n\n");
        markdown.append("Generated by `").append(ZoweYamlChangedKeysGenerator.class.getSimpleName())
            .append("` from the checked-in zowe.yaml key alias table\n")
            .append("(`").append(ALIAS_TABLE).append("`, generated from the reference launcher ")
            .append(ZoweYamlKeyAliasTableGenerator.REFERENCE).append("),\n")
            .append("the schema (`").append(SCHEMA).append("`) and the thin launcher (`")
            .append(THIN_LAUNCHER).append("`).\n")
            .append("Do not edit by hand; regenerate it with `ZoweYamlChangedKeysGenerator.main`.\n\n");
        markdown.append("API ML reads `components.apiml` from the merged `zowe.yaml` that zwe writes\n")
            .append("(`ZWE_HA_INSTANCE_CONFIG`, or `ZWE_CLI_PARAMETER_CONFIG`). A value supplied through a\n")
            .append("`ZWE_configs_*` variable - for example in `zowe.environments`, where zwe exports the\n")
            .append("flattened `components.apiml` keys - is no longer read for configuration. Set the Spring\n")
            .append("environment variable in `zowe.environments` instead. The Spring environment variable name\n")
            .append("is the Spring property name in upper case with `.` and `-` replaced by `_`.\n\n");
        markdown.append("The file lists ").append(keys.size()).append(" keys, ")
            .append(deprecated.size()).append(" deprecated paths under `components.apiml` and ")
            .append(legacyKeys.size()).append(" keys of the legacy component namespaces.\n\n");

        markdown.append("## 1. Override path changed (breaking)\n\n");
        markdown.append("| zowe.yaml key | variable no longer read | Spring environment variable | Spring property |\n");
        markdown.append("|---|---|---|---|\n");
        for (String key : keys) {
            for (String springKey : configsAliases.getOrDefault(key, Set.of(key))) {
                markdown.append("| `components.apiml.").append(key).append("` | `")
                    .append(configsVariable(key)).append("` | `").append(environmentVariable(springKey))
                    .append("` | `").append(springKey).append("` |\n");
            }
        }
        markdown.append('\n');

        markdown.append("## 2. Deprecated keys\n\n");
        markdown.append("### 2.1 Deprecated paths under components.apiml (#5166)\n\n")
            .append("Each key logs one warning when it supplies a value; move it to the replacement key.\n\n");
        markdown.append("| deprecated zowe.yaml key | variable | replacement key | Spring environment variable |\n");
        markdown.append("|---|---|---|---|\n");
        for (Map.Entry<String, String> entry : deprecated.entrySet()) {
            String key = entry.getKey();
            String replacement = entry.getValue();
            markdown.append("| `components.apiml.").append(key).append("` | `").append(configsVariable(key))
                .append("` | `components.apiml.").append(replacement).append("` | `")
                .append(environmentVariables(configsAliases, replacement)).append("` |\n");
        }
        markdown.append('\n');

        markdown.append("### 2.2 Legacy component namespaces\n\n")
            .append("Each key logs one warning when it supplies a value; move it to `components.apiml`.\n\n");
        markdown.append("| deprecated zowe.yaml key | variable | replacement key | Spring environment variable |\n");
        markdown.append("|---|---|---|---|\n");
        for (LegacyKey legacyKey : legacyKeys) {
            markdown.append("| `components.").append(legacyKey.namespace()).append('.')
                .append(legacyKey.sourceKey()).append("` | `")
                .append(legacyVariable(legacyKey.namespace(), legacyKey.sourceKey()))
                .append("` | `components.apiml.").append(legacyKey.sourceKey()).append("` | `")
                .append(environmentVariables(configsAliases, legacyKey.sourceKey())).append("` |\n");
        }
        markdown.append('\n');

        markdown.append("## 3. Keys the launcher still reads from ZWE_configs_*\n\n")
            .append("JVM-level options are fixed before the JVM starts and stay in the launcher (design Q7\n")
            .append("launcher classification), so the thin `start.sh` still reads these variables - including\n")
            .append("their deprecated namespace fallbacks, which `start.sh` lists in its header:\n\n");
        markdown.append("| zowe.yaml key | variable still read | JVM option |\n");
        markdown.append("|---|---|---|\n");
        for (Map.Entry<String, String> entry : launcherReads(thinLauncher, keysByVariable).entrySet()) {
            markdown.append("| `components.apiml.").append(entry.getKey()).append("` | `")
                .append(entry.getValue()).append("` | `").append(jvmOption(entry.getKey())).append("` |\n");
        }
        return markdown.toString();
    }

    private static Map<String, String> launcherReads(Path thinLauncher, Map<String, String> keysByVariable)
        throws IOException {
        Map<String, String> reads = new TreeMap<>();
        for (String line : Files.readAllLines(thinLauncher, StandardCharsets.UTF_8)) {
            if (line.trim().startsWith("#")) {
                continue;
            }
            Matcher matcher = CONFIGS_VARIABLE.matcher(line);
            while (matcher.find()) {
                String variable = matcher.group();
                String key = keysByVariable.get(variable);
                if (key == null) {
                    throw new IllegalStateException("The launcher reads " + variable
                        + ", which is not a key of the alias table or the schema");
                }
                reads.put(key, variable);
            }
        }
        return reads;
    }

    private static String jvmOption(String key) {
        switch (key) {
            case "heap.init":
                return "-Xms";
            case "heap.max":
                return "-Xmx";
            case "sslDebug":
                return "-Djavax.net.debug";
            case "zowe.network.client.tls.ciphers":
            case "zowe.network.server.tls.ciphers":
                return "-Djdk.tls.client.cipherSuites";
            default:
                throw new IllegalStateException("Unknown launcher-read key " + key
                    + "; add its JVM option to ZoweYamlChangedKeysGenerator.jvmOption");
        }
    }

    private static String configsVariable(String key) {
        return "ZWE_configs_" + key.replace('.', '_').replace('-', '_');
    }

    private static String legacyVariable(String namespace, String sourceKey) {
        return "ZWE_components_" + namespace.replace('-', '_') + "_" + sourceKey.replace('.', '_').replace('-', '_');
    }

    private static String environmentVariables(Map<String, Set<String>> configsAliases, String key) {
        List<String> variables = new ArrayList<>();
        for (String springKey : configsAliases.getOrDefault(key, Set.of(key))) {
            variables.add(environmentVariable(springKey));
        }
        return String.join("`, `", variables);
    }

    private static String environmentVariable(String springKey) {
        return springKey.toUpperCase(Locale.ROOT).replace('.', '_').replace('-', '_');
    }

    private record LegacyKey(String namespace, String sourceKey) implements Comparable<LegacyKey> {

        @Override
        public int compareTo(LegacyKey other) {
            int namespaceOrder = namespace.compareTo(other.namespace);
            return namespaceOrder != 0 ? namespaceOrder : sourceKey.compareTo(other.sourceKey);
        }

    }

}
