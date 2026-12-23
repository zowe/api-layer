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
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Key alias table generated from the reference launcher's {@code -D} lines.
 *
 * <p>Every entry maps a zowe.yaml key path under a namespace (the main
 * {@code components.apiml} namespace, referred to as {@code configs}, or one of the legacy
 * component namespaces) to the Spring property name the reference launcher passes for it.
 * Entries carry the line of the reference {@code start.sh} they were generated from.</p>
 */
public final class ZoweYamlKeyAliases {

    public static final String CONFIGS_NAMESPACE = "configs";

    private static final String RESOURCE = "/org/zowe/apiml/config/zowe-yaml-key-aliases.json";
    private static final Comparator<Alias> ALIAS_ORDER = Comparator
        .comparing(Alias::deprecated)
        .thenComparingInt(Alias::fallbackDepth)
        .thenComparingInt(Alias::line)
        .thenComparing(Alias::springKey);

    private final List<Alias> aliases;
    private final List<LegacySource> legacySources;
    private final Map<String, Map<String, List<Alias>>> aliasesByNamespace;
    private final Map<String, Map<String, Set<String>>> legacySpringKeysByNamespace;
    private final Map<String, Set<String>> legacyNamespacesBySpringKey;

    private ZoweYamlKeyAliases(List<Alias> aliases, List<LegacySource> legacySources) {
        this.aliases = List.copyOf(aliases);
        this.legacySources = List.copyOf(legacySources);

        Map<String, Map<String, List<Alias>>> byNamespace = new LinkedHashMap<>();
        for (Alias alias : this.aliases) {
            byNamespace.computeIfAbsent(alias.namespace(), key -> new LinkedHashMap<>())
                .computeIfAbsent(alias.sourceKey(), key -> new ArrayList<>())
                .add(alias);
        }
        for (Map<String, List<Alias>> values : byNamespace.values()) {
            for (List<Alias> list : values.values()) {
                list.sort(ALIAS_ORDER);
            }
        }
        this.aliasesByNamespace = byNamespace;

        Map<String, Map<String, Set<String>>> legacyByNamespace = new LinkedHashMap<>();
        Map<String, Set<String>> legacyBySpringKey = new LinkedHashMap<>();
        for (LegacySource source : this.legacySources) {
            legacyByNamespace.computeIfAbsent(source.namespace(), key -> new LinkedHashMap<>())
                .computeIfAbsent(source.sourceKey(), key -> new TreeSet<>())
                .add(source.springKey());
            legacyBySpringKey.computeIfAbsent(source.springKey(), key -> new LinkedHashSet<>())
                .add(source.namespace());
        }
        this.legacySpringKeysByNamespace = legacyByNamespace;
        this.legacyNamespacesBySpringKey = legacyBySpringKey;
    }

    public static ZoweYamlKeyAliases load() {
        try (InputStream stream = ZoweYamlKeyAliases.class.getResourceAsStream(RESOURCE)) {
            if (stream == null) {
                throw new IllegalStateException("Missing key alias table resource " + RESOURCE);
            }
            return fromJson(new ObjectMapper().readTree(stream));
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read the key alias table resource " + RESOURCE, e);
        }
    }

    static ZoweYamlKeyAliases fromJson(JsonNode root) {
        List<Alias> aliases = new ArrayList<>();
        JsonNode aliasesNode = root.get("aliases");
        if (aliasesNode != null && aliasesNode.isArray()) {
            for (JsonNode node : aliasesNode) {
                aliases.add(new Alias(
                    node.get("namespace").asText(),
                    node.get("sourceKey").asText(),
                    node.get("springKey").asText(),
                    node.get("line").asInt(),
                    node.has("fallbackDepth") ? node.get("fallbackDepth").asInt() : 0,
                    node.has("deprecated") && node.get("deprecated").asBoolean(),
                    node.hasNonNull("replacementKey") ? node.get("replacementKey").asText() : null
                ));
            }
        }
        List<LegacySource> legacySources = new ArrayList<>();
        JsonNode legacyNode = root.get("legacySources");
        if (legacyNode != null && legacyNode.isArray()) {
            for (JsonNode node : legacyNode) {
                legacySources.add(new LegacySource(
                    node.get("namespace").asText(),
                    node.get("sourceKey").asText(),
                    node.get("springKey").asText(),
                    node.get("line").asInt()
                ));
            }
        }
        return new ZoweYamlKeyAliases(aliases, legacySources);
    }

    public List<Alias> aliasesFor(String namespace, String sourceKey) {
        Map<String, List<Alias>> bySource = aliasesByNamespace.get(namespace);
        if (bySource == null) {
            return Collections.emptyList();
        }
        List<Alias> found = bySource.get(sourceKey);
        return found == null ? Collections.emptyList() : Collections.unmodifiableList(found);
    }

    public List<Alias> aliasesForNamespace(String namespace) {
        Map<String, List<Alias>> bySource = aliasesByNamespace.get(namespace);
        if (bySource == null) {
            return Collections.emptyList();
        }
        List<Alias> all = new ArrayList<>();
        for (List<Alias> list : bySource.values()) {
            all.addAll(list);
        }
        all.sort(ALIAS_ORDER);
        return Collections.unmodifiableList(all);
    }

    /**
     * @return the Spring property names the reference launcher reads from this legacy namespace
     *         key, empty when the reference launcher does not explicitly read the key from that
     *         namespace.
     */
    public Set<String> legacySpringKeysFor(String namespace, String sourceKey) {
        Map<String, Set<String>> bySource = legacySpringKeysByNamespace.get(namespace);
        if (bySource == null) {
            return Collections.emptySet();
        }
        Set<String> keys = bySource.get(sourceKey);
        return keys == null ? Collections.emptySet() : Collections.unmodifiableSet(keys);
    }

    /**
     * @return the legacy namespaces the reference launcher reads for the Spring property, empty
     *         when the property is not read from any legacy namespace.
     */
    public Set<String> legacyNamespacesForSpringKey(String springKey) {
        Set<String> namespaces = legacyNamespacesBySpringKey.get(springKey);
        return namespaces == null ? Collections.emptySet() : Collections.unmodifiableSet(namespaces);
    }

    public List<Alias> allAliases() {
        return aliases;
    }

    public List<LegacySource> allLegacySources() {
        return legacySources;
    }

    public record Alias(String namespace, String sourceKey, String springKey, int line,
                        int fallbackDepth, boolean deprecated, String replacementKey) {
    }

    public record LegacySource(String namespace, String sourceKey, String springKey, int line) {
    }

}
