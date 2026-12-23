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
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ZoweYamlKeyAliasTableTest {

    private static final String RESOURCE = "/org/zowe/apiml/config/zowe-yaml-key-aliases.json";
    private static final String REFERENCE_START_SH = "/org/zowe/apiml/config/reference/start.sh";
    private static final String REFERENCE_SCHEMA = "/org/zowe/apiml/config/reference/apiml-config.json";

    private static Path resourcePath(String name) throws Exception {
        return Path.of(ZoweYamlKeyAliasTableTest.class.getResource(name).toURI());
    }

    private JsonNode productionTable() throws Exception {
        try (InputStream stream = ZoweYamlKeyAliasTableTest.class.getResourceAsStream(RESOURCE)) {
            assertNotNull(stream, "The checked-in alias table resource must exist");
            return new ObjectMapper().readTree(stream);
        }
    }

    @Test
    void givenCheckedInAliasTable_whenComparedWithGeneratedTable_thenTheyMatchTheReferenceLauncher() throws Exception {
        JsonNode generated = ZoweYamlKeyAliasTableGenerator.generate(
            resourcePath(REFERENCE_START_SH), resourcePath(REFERENCE_SCHEMA));

        JsonNode checkedIn = productionTable();

        assertEquals(generated, checkedIn,
            "The checked-in alias table differs from the table generated from the reference launcher; regenerate it");
    }

    @Test
    void givenAliasTable_whenEntryIsChecked_thenItsReferenceLineAndVariableMatchTheLauncher() throws Exception {
        JsonNode table = productionTable();
        List<String> referenceLines = Files.readAllLines(resourcePath(REFERENCE_START_SH), StandardCharsets.UTF_8);
        int checkedEntries = 0;

        for (JsonNode alias : table.get("aliases")) {
            int line = alias.get("line").asInt();
            String springKey = alias.get("springKey").asText();
            String namespace = alias.get("namespace").asText();
            String sourceKey = alias.get("sourceKey").asText();
            String sourceLine = referenceLines.get(line - 1);

            assertTrue(sourceLine.contains("-D" + springKey + "="),
                "Line " + line + " must pass -D" + springKey + " but is: " + sourceLine);
            String variable = ZoweYamlKeyAliasTableGenerator.variableNameFor(namespace, sourceKey);
            assertTrue(lineSuppliesLineVariable(referenceLines, line, variable),
                "Line " + line + " must supply " + variable + " directly or through a shell variable, but is: " + sourceLine);
            checkedEntries++;
        }
        for (JsonNode legacy : table.get("legacySources")) {
            int line = legacy.get("line").asInt();
            String sourceLine = referenceLines.get(line - 1);
            String namespace = legacy.get("namespace").asText();
            String sourceKey = legacy.get("sourceKey").asText();
            String variable = ZoweYamlKeyAliasTableGenerator.variableNameFor(namespace, sourceKey);
            assertTrue(lineSuppliesLineVariable(referenceLines, line, variable),
                "Line " + line + " must supply " + variable + " directly or through a shell variable, but is: " + sourceLine);
            checkedEntries++;
        }

        assertTrue(checkedEntries > 0, "The alias table must not be empty");
    }

    private static boolean lineSuppliesLineVariable(List<String> referenceLines, int line, String variable) {
        String sourceLine = referenceLines.get(line - 1);
        if (sourceLine.contains(variable)) {
            return true;
        }
        java.util.regex.Matcher matcher = java.util.regex.Pattern
            .compile("\\$\\{([A-Za-z_][A-Za-z0-9_]*)").matcher(sourceLine);
        while (matcher.find()) {
            String shellVariable = matcher.group(1);
            for (int index = 0; index < line - 1; index++) {
                String candidate = referenceLines.get(index).trim();
                if (candidate.startsWith(shellVariable + "=")
                    && ZoweYamlKeyAliasTableGenerator.parseChain(candidate.substring(shellVariable.length() + 1))
                        .contains(variable)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Test
    void givenAliasTable_whenLookedUp_thenConfigAndLegacyKeysMapToSpringKeys() {
        ZoweYamlKeyAliases aliases = ZoweYamlKeyAliases.load();

        assertEquals(List.of("apiml.service.port"), springKeys(aliases, "configs", "port"));
        assertEquals(List.of("apiml.service.apimlId"), springKeys(aliases, "configs", "apimlId"));
        assertEquals(List.of("caching.storage.mode"), springKeys(aliases, "configs", "apiml.storage.mode"));
        assertEquals(List.of("apiml.gateway.cachePeriodSec"),
            springKeys(aliases, "configs", "apiml.gateway.registry.cachePeriodSec"));
        assertEquals(List.of("apiml.service.port"), springKeys(aliases, "gateway", "port"));
        assertEquals(List.of("caching.storage.mode"), springKeys(aliases, "caching-service", "storage.mode"));
        assertEquals(List.of("apiml.internal-discovery.port"), springKeys(aliases, "discovery", "port"));
    }

    @Test
    void givenDeprecatedPaths_whenLookedUp_thenTheyCarryTheReplacementPath() {
        ZoweYamlKeyAliases aliases = ZoweYamlKeyAliases.load();

        List<ZoweYamlKeyAliases.Alias> storageMode = aliases.aliasesFor("configs", "storage.mode");
        assertEquals(1, storageMode.size());
        assertEquals("caching.storage.mode", storageMode.get(0).springKey());
        assertTrue(storageMode.get(0).deprecated());
        assertEquals("apiml.storage.mode", storageMode.get(0).replacementKey());

        List<ZoweYamlKeyAliases.Alias> discoveryPort = aliases.aliasesFor("configs", "internal.discovery.port");
        assertEquals(1, discoveryPort.size());
        assertEquals("apiml.internal-discovery.port", discoveryPort.get(0).springKey());
        assertTrue(discoveryPort.get(0).deprecated());
        assertEquals("apiml.internal.discovery.port", discoveryPort.get(0).replacementKey());

        List<ZoweYamlKeyAliases.Alias> virtualThreads = aliases.aliasesFor("configs", "storage.infinispan.useVirtualThreads");
        assertEquals(2, virtualThreads.size());
        assertTrue(virtualThreads.stream().allMatch(ZoweYamlKeyAliases.Alias::deprecated));
        assertEquals(java.util.Set.of("org.infinispan.threads.virtual", "jgroups.thread.virtual"),
            virtualThreads.stream().map(ZoweYamlKeyAliases.Alias::springKey).collect(java.util.stream.Collectors.toSet()));
        assertTrue(virtualThreads.stream().allMatch(alias ->
            "apiml.storage.infinispan.useVirtualThreads".equals(alias.replacementKey())));
    }

    @Test
    void givenReferenceLauncherLegacyVariables_whenQueried_thenTheSpecificNamespaceIsKnown() {
        ZoweYamlKeyAliases aliases = ZoweYamlKeyAliases.load();

        assertEquals("apiml.security.domains.onlyWarn",
            aliases.legacySpringKeysFor("discovery", "apiml.security.domains.onlyWarn").iterator().next());
        assertTrue(aliases.legacyNamespacesForSpringKey("apiml.security.domains.onlyWarn").contains("discovery"));
        assertTrue(aliases.legacyNamespacesForSpringKey("apiml.catalog.hide.serviceInfo").contains("api-catalog"));
    }

    private static List<String> springKeys(ZoweYamlKeyAliases aliases, String namespace, String sourceKey) {
        return aliases.aliasesFor(namespace, sourceKey).stream()
            .map(ZoweYamlKeyAliases.Alias::springKey)
            .toList();
    }

}
