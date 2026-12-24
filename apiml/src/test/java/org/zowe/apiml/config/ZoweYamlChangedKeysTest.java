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

import org.junit.jupiter.api.Test;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks the checked-in CHANGED-KEYS.md (story AC 8) against its generator and proves that the
 * generated Spring environment variable names really resolve to the Spring property they claim.
 */
class ZoweYamlChangedKeysTest {

    private static final Pattern DECLARED_KEY_COUNT = Pattern.compile("The file lists (\\d+) keys");

    @Test
    void givenCheckedInChangedKeysFile_whenComparedWithTheGenerator_thenItIsCurrent() throws Exception {
        assertEquals(generated(), checkedIn(),
            ZoweYamlChangedKeysGenerator.OUTPUT + " is stale; regenerate it with "
                + ZoweYamlChangedKeysGenerator.class.getSimpleName() + ".main");
    }

    @Test
    void givenChangedKeysFile_whenSpotChecked_thenTheOverridePathsAndDeprecatedKeysAreNamed() throws Exception {
        String markdown = checkedIn();

        assertTrue(markdown.contains("| `components.apiml.apiml.security.auth.provider` | "
            + "`ZWE_configs_apiml_security_auth_provider` | `APIML_SECURITY_AUTH_PROVIDER` | "
            + "`apiml.security.auth.provider` |"), "the story example must be listed");
        assertTrue(markdown.contains("| `components.apiml.port` | `ZWE_configs_port` | "
            + "`APIML_SERVICE_PORT` | `apiml.service.port` |"), "a renamed key must be listed");
        assertTrue(markdown.contains("| `components.apiml.storage.mode` | `ZWE_configs_storage_mode` | "
            + "`components.apiml.apiml.storage.mode` | `CACHING_STORAGE_MODE` |"),
            "a #5166 deprecated path must be listed with its replacement");
        assertTrue(markdown.contains("| `components.gateway.port` | `ZWE_components_gateway_port` | "
            + "`components.apiml.port` | `APIML_SERVICE_PORT` |"),
            "a legacy namespace key must be listed with its replacement");
        assertTrue(markdown.contains("| `components.apiml.heap.init` | `ZWE_configs_heap_init` | `-Xms` |"),
            "a key the launcher still reads must be listed as such");
    }

    @Test
    void givenChangedKeysFile_whenCounted_thenEverySchemaLeafHasAnOverrideRow() throws Exception {
        List<String> rows = overrideRows(checkedIn());
        List<String> leaves = ZoweYamlKeyAliasTableGenerator.schemaLeaves(
            ZoweYamlDerivationTestSupport.repositoryRoot().resolve(ZoweYamlChangedKeysGenerator.SCHEMA));

        List<String> missing = new ArrayList<>();
        for (String leaf : leaves) {
            if (rows.stream().noneMatch(row -> row.startsWith("| `components.apiml." + leaf + "` |"))) {
                missing.add(leaf);
            }
        }
        assertTrue(missing.isEmpty(), "Schema leaves without an override row: " + missing);
        assertEquals(rows.size(), new java.util.LinkedHashSet<>(rows).size(), "Duplicate override rows");

        assertEquals(declaredKeys(checkedIn()), rows.stream()
            .map(row -> row.substring(0, row.indexOf("` | ")))
            .distinct().count(), "The declared key count must match the rows");
    }

    private static int declaredKeys(String markdown) {
        Matcher matcher = DECLARED_KEY_COUNT.matcher(markdown);
        assertTrue(matcher.find(), "CHANGED-KEYS.md must declare how many keys it lists");
        return Integer.parseInt(matcher.group(1));
    }

    @Test
    void givenGeneratedEnvironmentVariables_whenReadFromTheSpringEnvironment_thenTheyResolveTheProperty()
        throws Exception {
        Map<String, String> variableToProperty = new LinkedHashMap<>();
        for (String row : overrideRows(checkedIn())) {
            String[] cells = cells(row);
            for (String variable : cells[2].split(", ")) {
                variableToProperty.put(variable, cells[3]);
            }
        }
        assertFalse(variableToProperty.isEmpty(), "Expected override rows");

        List<String> unresolved = new ArrayList<>();
        for (Map.Entry<String, String> entry : variableToProperty.entrySet()) {
            StandardEnvironment environment = new StandardEnvironment();
            environment.getPropertySources().remove("systemEnvironment");
            environment.getPropertySources().addFirst(new SystemEnvironmentPropertySource("test",
                Map.of(entry.getKey(), "value")));
            if (!"value".equals(environment.getProperty(entry.getValue()))) {
                unresolved.add(entry.getKey() + " does not resolve " + entry.getValue());
            }
        }
        assertTrue(unresolved.isEmpty(), "Spring environment variables that do not resolve: " + unresolved);
    }

    private static List<String> overrideRows(String markdown) {
        List<String> rows = new ArrayList<>();
        boolean inSection = false;
        for (String line : markdown.split("\n")) {
            if (line.startsWith("## ")) {
                inSection = line.startsWith("## 1. ");
                continue;
            }
            if (inSection && line.startsWith("| `components.")) {
                rows.add(line);
            }
        }
        return rows;
    }

    private static String[] cells(String row) {
        String[] parts = row.split("\\|", -1);
        String[] cells = new String[parts.length - 2];
        for (int index = 1; index < parts.length - 1; index++) {
            cells[index - 1] = parts[index].trim().replace("`", "");
        }
        return cells;
    }

    private static String generated() throws Exception {
        Path root = ZoweYamlDerivationTestSupport.repositoryRoot();
        return ZoweYamlChangedKeysGenerator.generate(
            root.resolve(ZoweYamlChangedKeysGenerator.ALIAS_TABLE),
            root.resolve(ZoweYamlChangedKeysGenerator.SCHEMA),
            root.resolve(ZoweYamlChangedKeysGenerator.THIN_LAUNCHER));
    }

    private static String checkedIn() throws Exception {
        return ZoweYamlDerivationTestSupport.readRepositoryFile(ZoweYamlChangedKeysGenerator.OUTPUT);
    }

}
