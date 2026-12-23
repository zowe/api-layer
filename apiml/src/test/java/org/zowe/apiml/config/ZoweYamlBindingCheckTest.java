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
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Story AC 6 (design Q11) of #5168: every leaf of apiml-config.json binds to a property read by
 * API ML, or is listed with a reason in the checked-in allowlist.
 */
class ZoweYamlBindingCheckTest {

    private static final String FIXTURES = "apiml/src/test/resources/org/zowe/apiml/config/binding/";

    @TempDir
    Path tempDir;

    private static Path repositoryRoot() {
        return ZoweYamlDerivationTestSupport.repositoryRoot();
    }

    private static Path schema(String name) {
        return repositoryRoot().resolve(FIXTURES + name);
    }

    private static Path realSchema() {
        return repositoryRoot().resolve(ZoweYamlBindingCheck.SCHEMA);
    }

    private static Path realAllowlist() {
        return repositoryRoot().resolve(ZoweYamlBindingCheck.ALLOWLIST);
    }

    private Path emptyAllowlist() throws Exception {
        Path file = tempDir.resolve("empty-allowlist.txt");
        Files.writeString(file, "# empty for the test\n", StandardCharsets.UTF_8);
        return file;
    }

    @Test
    void givenTheRealSchemaAndAllowlist_whenChecked_thenEveryLeafIsBoundOrAllowlisted() throws Exception {
        List<String> problems = ZoweYamlBindingCheck.check(repositoryRoot(), realSchema(), realAllowlist());

        assertTrue(problems.isEmpty(), "Binding check problems:\n" + String.join("\n", problems));
        List<String> leaves = ZoweYamlBindingCheck.schemaLeaves(realSchema());
        assertTrue(leaves.size() > 100, "The real schema must yield its leaves, got " + leaves.size());
        assertTrue(leaves.contains("apiml.security.auth.provider"), "Expected a known schema leaf in " + leaves.size());
    }

    @Test
    void givenTheCheckedInAllowlist_whenRead_thenEveryEntryNamesItsKeyAndReason() throws Exception {
        List<String> lines = Files.readAllLines(realAllowlist(), StandardCharsets.UTF_8);
        int entries = 0;
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            entries++;
            String[] parts = line.split("\\s+", 2);
            assertEquals(2, parts.length, "Allowlist entry without a reason: " + line);
            assertFalse(parts[1].isBlank(), "Allowlist entry without a reason: " + line);
        }
        assertTrue(entries > 0, "The binding-check allowlist must not be empty");
    }

    @Test
    void givenASchemaLeafWithNoBinding_whenChecked_thenItFailsNamingTheKey() throws Exception {
        List<String> problems = ZoweYamlBindingCheck.check(repositoryRoot(),
            schema("schema-unbound-leaf.json"), emptyAllowlist());

        assertEquals(1, problems.size(), "Problems:\n" + String.join("\n", problems));
        assertTrue(problems.get(0).contains("apiml.extraLeaf"), problems.get(0));
        assertTrue(problems.get(0).contains("has no binding"), problems.get(0));
    }

    @Test
    void givenASchemaLeafBoundByConfigurationPropertiesField_whenChecked_thenItPasses() throws Exception {
        List<String> problems = ZoweYamlBindingCheck.check(repositoryRoot(),
            schema("schema-configprops-field.json"), emptyAllowlist());

        assertTrue(problems.isEmpty(), "Binding check problems:\n" + String.join("\n", problems));
    }

    @Test
    void givenASchemaLeafUnderAConfigurationPropertiesPrefixThatIsNoField_whenChecked_thenItFailsNamingTheKey()
        throws Exception {
        List<String> problems = ZoweYamlBindingCheck.check(repositoryRoot(),
            schema("schema-configprops-unknown-field.json"), emptyAllowlist());

        assertEquals(1, problems.size(), "Problems:\n" + String.join("\n", problems));
        assertTrue(problems.get(0).contains("apiml.security.saf.notAField"), problems.get(0));
        assertTrue(problems.get(0).contains("has no binding"), problems.get(0));
    }

    @Test
    void givenASchemaLeafBoundByTheAliasTable_whenChecked_thenItPasses() throws Exception {
        List<String> problems = ZoweYamlBindingCheck.check(repositoryRoot(),
            schema("schema-alias-leaf.json"), emptyAllowlist());

        assertTrue(problems.isEmpty(), "Binding check problems:\n" + String.join("\n", problems));
    }

    @Test
    void givenASchemaLeafBoundByAPlaceholder_whenChecked_thenItPasses() throws Exception {
        List<String> problems = ZoweYamlBindingCheck.check(repositoryRoot(),
            schema("schema-placeholder-leaf.json"), emptyAllowlist());

        assertTrue(problems.isEmpty(), "Binding check problems:\n" + String.join("\n", problems));
    }

    @Test
    void givenAnAllowlistedUnboundLeafWithAReason_whenChecked_thenItPasses() throws Exception {
        Path allowlist = tempDir.resolve("allowlist.txt");
        Files.writeString(allowlist, "apiml.extraLeaf launcher-level option with a reason\n", StandardCharsets.UTF_8);

        List<String> problems = ZoweYamlBindingCheck.check(repositoryRoot(),
            schema("schema-unbound-leaf.json"), allowlist);

        assertTrue(problems.isEmpty(), "Binding check problems:\n" + String.join("\n", problems));
    }

    @Test
    void givenAnAllowlistEntryWithoutAReason_whenChecked_thenItFails() throws Exception {
        Path allowlist = tempDir.resolve("allowlist.txt");
        Files.writeString(allowlist, "apiml.extraLeaf\n", StandardCharsets.UTF_8);

        List<String> problems = ZoweYamlBindingCheck.check(repositoryRoot(),
            schema("schema-unbound-leaf.json"), allowlist);

        assertTrue(problems.stream().anyMatch(problem -> problem.contains("has no reason")), String.join("\n", problems));
        assertTrue(problems.stream().anyMatch(problem -> problem.contains("apiml.extraLeaf")), String.join("\n", problems));
    }

    @Test
    void givenAnAllowlistEntryForABoundLeaf_whenChecked_thenItFailsAsStale() throws Exception {
        Path allowlist = tempDir.resolve("allowlist.txt");
        Files.writeString(allowlist,
            "apiml.security.saf.serviceResourceClass no longer needed\n", StandardCharsets.UTF_8);

        List<String> problems = ZoweYamlBindingCheck.check(repositoryRoot(),
            schema("schema-configprops-field.json"), allowlist);

        assertTrue(problems.stream().anyMatch(problem ->
            problem.contains("apiml.security.saf.serviceResourceClass") && problem.contains("stale")),
            String.join("\n", problems));
    }

    @Test
    void givenAnAllowlistEntryForAnUnknownKey_whenChecked_thenItFails() throws Exception {
        Path allowlist = tempDir.resolve("allowlist.txt");
        Files.writeString(allowlist,
            "apiml.extraLeaf launcher-level option with a reason\napiml.doesNotExist unused entry\n",
            StandardCharsets.UTF_8);

        List<String> problems = ZoweYamlBindingCheck.check(repositoryRoot(),
            schema("schema-unbound-leaf.json"), allowlist);

        assertTrue(problems.stream().anyMatch(problem ->
            problem.contains("apiml.doesNotExist") && problem.contains("not a leaf")),
            String.join("\n", problems));
    }

    @Test
    void givenAMissingAllowlist_whenChecked_thenItFails() throws Exception {
        List<String> problems = ZoweYamlBindingCheck.check(repositoryRoot(),
            schema("schema-unbound-leaf.json"), tempDir.resolve("missing-allowlist.txt"));

        assertTrue(problems.stream().anyMatch(problem -> problem.contains("does not exist")),
            String.join("\n", problems));
    }

}
