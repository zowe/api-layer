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

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Parity test between the frozen #5166 reference launcher and the Java loader derivations
 * (AC 4 of #5168, design Q9).
 *
 * <p>Each fixture is flattened into {@code ZWE_*} variables the way zwe does
 * (zowe-install-packaging {@code bin/libs/configmgr.ts} {@code getZoweConfigEnv} and
 * {@code bin/utils/ObjUtils.ts} {@code Flattener}): paths joined with {@code _}, every character
 * outside {@code [a-zA-Z0-9]} replaced with {@code _}, arrays kept both joined with {@code ,} and
 * as {@code _<n>} entries, {@code components.apiml.*} copied to {@code ZWE_configs_*} and the legacy
 * component namespaces kept as {@code ZWE_components_<name>_*}. HA instances are flattened after
 * deep-merging the instance overrides into the base configuration, as {@code makeHaConfig} does,
 * and {@code ZWE_haInstance_hostname}, {@code ZWE_DISCOVERY_SERVICES_LIST} and
 * {@code ZWE_ALLOWED_DOMAINS} are filled in from the merged configuration as zwe computes them.</p>
 *
 * <p>The frozen launcher is run under {@code /bin/sh} with a mock {@code java} that records the
 * {@code -D} arguments. The Java side runs the loader post-processor and ConfigData on a
 * {@link StandardEnvironment}, plus any system properties the loader sets during the call. A
 * difference fails unless the property is listed in {@code config-parity/exceptions.txt}
 * ({@code <property> <fixture|*> <reason>}) or classified {@code launcher} in the checked-in
 * JVM system-property classification (design Q7). Entries of the exceptions file that match no
 * actual difference fail as stale.</p>
 *
 * <p>The thin launcher ({@code apiml-package/src/main/resources/bin/start.sh} of this branch,
 * S3a) is run with the same flattened fixture environment and the same mock {@code java}. Its
 * {@code -D} arguments are compared with the reference launcher for every property classified
 * {@code launcher} in {@code jvm-system-properties.txt}, and the test asserts that the thin
 * launcher passes no other {@code -D} property (design Q2: no configuration property from
 * the launcher).</p>
 *
 * <p>The parity fixtures run on Linux only, where both the reference launcher
 * ({@code uname} != {@code OS/390}, {@code start.sh:174-177}) and the loader
 * ({@code os.name} != {@code z/OS}) omit the {@code zos} Spring profile, so the z/OS
 * branch of {@code spring.profiles.active} cannot be covered here; it is covered by
 * {@code ZoweYamlLoggingDerivationTest} with an injected {@code os.name}.</p>
 */
@DisabledOnOs(OS.WINDOWS)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ZoweYamlConfigParityTest {

    private static final String FIXTURES = "config-parity/fixtures/";
    private static final String REFERENCE = "config-parity/reference/";
    private static final String EXCEPTIONS = "config-parity/exceptions.txt";
    private static final String REFERENCE_COMMIT = "861094c1717dba3ab632d72e37c072e756a0579e";
    private static final String THIN_START = "apiml-package/src/main/resources/bin/start.sh";
    private static final String THIN_COMMON_SCRIPTS = "scripts/apiml-common-scripts.sh";
    private static final String THIN_PARSE_JVM_ARGS = "scripts/parse_jvm_args.sh";

    private static final List<String> FIXTURE_NAMES = List.of(
        "minimal",
        "saf-keyring-jceracfks",
        "attls",
        "ha",
        "debug-logger-levels",
        "full",
        "arrays",
        "arrays-legacy-gateway"
    );

    private static final List<String> CASE_NAMES = List.of(
        "minimal",
        "saf-keyring-jceracfks",
        "attls",
        "ha-ha1",
        "ha-ha2",
        "debug-logger-levels",
        "full",
        "arrays",
        "arrays-legacy-gateway"
    );

    private static final Map<String, String> REFERENCE_CHECKSUMS = Map.of(
        "start.sh", "ae83bac1affb4e7cfa6586856fb83fdcb53cb3cb50bf8aaefb45fcf5eb4d1dd5",
        "apiml-common-scripts.sh", "a26515b94dd2610e5c869c51fd828fc0eff3f98db3e4798dda444ce4107e7d59",
        "parse_jvm_args.sh", "e1ef2c555587bf97f4819556bde76f65388310e852790c1596c0cc1465f9ea9b"
    );

    private Path workDir;
    private Path referenceRoot;
    private Path referenceBin;
    private Path thinRoot;
    private Path mockBin;
    private final Map<String, CaseResult> results = new LinkedHashMap<>();

    @BeforeAll
    void runParityForAllFixtures() throws Exception {
        workDir = Files.createTempDirectory("zowe-yaml-config-parity-");
        prepareReference();
        prepareThinLauncher();
        for (String fixtureName : FIXTURE_NAMES) {
            Map<String, Object> fixture = loadYamlResource(FIXTURES + fixtureName + ".yaml");
            Path baseFile = writeYaml(workDir.resolve("fixture-" + fixtureName + ".yaml"), fixture);
            Object haInstances = fixture.get("haInstances");
            if (haInstances instanceof Map<?, ?> instances && !instances.isEmpty()) {
                for (Object key : instances.keySet()) {
                    String instance = String.valueOf(key);
                    Map<?, ?> instanceData = (Map<?, ?>) instances.get(key);
                    Map<String, Object> effective = mergeHaInstance(fixture, instanceData);
                    effective.remove("hostname");
                    effective.remove("sysname");
                    Path effectiveFile = writeYaml(
                        workDir.resolve("fixture-" + fixtureName + "-" + instance + "-merged.yaml"), effective);
                    Map<String, String> env = flattenEffective(effective, String.valueOf(instanceData.get("hostname")));
                    env.put("ZWE_HA_INSTANCE_CONFIG", effectiveFile.toString());
                    env.put("ZWE_CLI_PARAMETER_CONFIG", baseFile.toString());
                    String caseName = fixtureName + "-" + instance;
                    results.put(caseName, runCase(caseName, effectiveFile, env));
                }
            } else {
                List<String> externalDomains = asStringList(get(fixture, "zowe", "externalDomains"));
                String hostname = externalDomains.isEmpty() ? "localhost" : externalDomains.get(0);
                Map<String, String> env = flattenEffective(fixture, hostname);
                env.put("ZWE_CLI_PARAMETER_CONFIG", baseFile.toString());
                results.put(fixtureName, runCase(fixtureName, baseFile, env));
            }
        }
    }

    @AfterAll
    void cleanUp() throws IOException {
        if (workDir != null) {
            try (var paths = Files.walk(workDir)) {
                paths.sorted((a, b) -> b.compareTo(a)).forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (IOException ignored) {
                        // best effort cleanup of a temp directory
                    }
                });
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "minimal",
        "saf-keyring-jceracfks",
        "attls",
        "ha-ha1",
        "ha-ha2",
        "debug-logger-levels",
        "full",
        "arrays",
        "arrays-legacy-gateway"
    })
    void givenFixture_whenReferenceLauncherAndJavaLoaderRun_thenEveryDifferenceIsCovered(String caseName) throws Exception {
        CaseResult result = results.get(caseName);
        assertNotNull(result, "Missing parity case " + caseName);

        Map<String, String> exceptions = loadExceptions();
        List<String> unexplained = new ArrayList<>();
        for (Map.Entry<String, Diff> entry : result.differences().entrySet()) {
            String property = entry.getKey();
            boolean covered = exceptions.containsKey(property + " " + caseName)
                || exceptions.containsKey(property + " *");
            if (!covered) {
                Diff diff = entry.getValue();
                unexplained.add(property + " [reference=" + display(property, diff.reference())
                    + ", java=" + display(property, diff.java()) + "]");
            }
        }
        assertTrue(unexplained.isEmpty(),
            "Uncovered parity differences for fixture " + caseName + ":\n" + String.join("\n", unexplained));
    }

    @Test
    void givenExceptionsFile_whenComparedWithAllFixtures_thenEveryEntryMatchesADifference() throws Exception {
        Map<String, String> exceptions = loadExceptions();
        assertFalse(exceptions.isEmpty(), "Expected documented exceptions");
        List<String> stale = new ArrayList<>();
        for (Map.Entry<String, String> entry : exceptions.entrySet()) {
            String[] parts = entry.getKey().split(" ", 2);
            String property = parts[0];
            String scope = parts[1];
            boolean matched;
            if ("*".equals(scope)) {
                matched = results.values().stream().anyMatch(c -> c.differences().containsKey(property));
            } else {
                CaseResult result = results.get(scope);
                matched = result != null && result.differences().containsKey(property);
            }
            if (!matched) {
                stale.add(entry.getKey() + " -> " + entry.getValue());
            }
        }
        assertTrue(stale.isEmpty(), "Stale entries in " + EXCEPTIONS + ":\n" + String.join("\n", stale));
    }

    @Test
    void givenJvmSystemPropertyClassification_whenCheckedAgainstFrozenLauncher_thenEveryEntryHasEvidenceAndIsPassed() {
        Map<String, ZoweYamlJvmSystemProperties.Entry> entries = ZoweYamlJvmSystemProperties.entries();
        String start = readResourceString(REFERENCE + "start.sh");
        String common = readResourceString(REFERENCE + "apiml-common-scripts.sh");
        Set<String> javaProperties = new LinkedHashSet<>();
        for (ZoweYamlJvmSystemProperties.Entry entry : entries.values()) {
            assertFalse(entry.evidence().isBlank(),
                "Classification entry needs evidence: " + entry.property());
            assertTrue(start.contains("-D" + entry.property()) || common.contains("-D" + entry.property()),
                "Classification entry has no matching -D option in the frozen reference launcher: "
                    + entry.property());
            if (entry.target() == ZoweYamlJvmSystemProperties.Target.JAVA) {
                javaProperties.add(entry.property());
            }
        }
        assertEquals(new LinkedHashSet<>(List.of(
            "jgroups.bind.address",
            "jgroups.bind.port",
            "jgroups.keyExchange.port",
            "jgroups.keyExchange.socketTimeout",
            "jgroups.tcp.diag.enabled",
            "jgroups.thread.virtual",
            "org.infinispan.threads.virtual")), javaProperties,
            "The Java-classified set is the JGroups/Infinispan group read at caching-service startup");
    }

    @Test
    void givenLauncherClassifiedProperties_whenFixturesRun_thenTheyAreNotComparedWithTheJavaLoader() {
        Map<String, String> launcherProperties = launcherClassifiedProperties();
        assertFalse(launcherProperties.isEmpty(), "Expected launcher-classified JVM system properties");
        for (CaseResult result : results.values()) {
            for (String property : launcherProperties.keySet()) {
                assertFalse(result.differences().containsKey(property),
                    "Launcher-classified property must be skipped for fixture " + result.name() + ": " + property);
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "minimal",
        "saf-keyring-jceracfks",
        "attls",
        "ha-ha1",
        "ha-ha2",
        "debug-logger-levels",
        "full",
        "arrays",
        "arrays-legacy-gateway"
    })
    void givenThinLauncher_whenRunWithTheSameFixtureEnvironment_thenItsJvmLevelPropertiesMatchTheReference(
        String caseName) {
        CaseResult result = results.get(caseName);
        assertNotNull(result, "Missing parity case " + caseName);

        Map<String, String> launcherProperties = launcherClassifiedProperties();
        Set<String> expectedThinProperties = new LinkedHashSet<>(launcherProperties.keySet());
        expectedThinProperties.remove("java.security.properties"); // only passed with the override switch on
        assertEquals(expectedThinProperties, new LinkedHashSet<>(result.thinLauncher().keySet()),
            "The thin launcher must pass exactly the launcher-classified JVM system properties for fixture "
                + caseName + " (design Q2: no configuration property from the launcher)");

        List<String> differences = new ArrayList<>();
        for (String property : launcherProperties.keySet()) {
            String referenceValue = result.reference().get(property);
            if (referenceValue == null) {
                continue; // the reference launcher does not pass it for this fixture
            }
            String thinValue = result.thinLauncher().get(property);
            if (!Objects.equals(referenceValue, thinValue)) {
                differences.add(property + " [reference=" + display(property, referenceValue)
                    + ", thin=" + display(property, thinValue) + "]");
            }
        }
        assertTrue(differences.isEmpty(),
            "The thin launcher differs from the reference launcher for fixture " + caseName + ":\n"
                + String.join("\n", differences));
    }

    @Test
    void givenLauncherClassifiedProperties_whenListingThem_thenTheThinLauncherSetIsKnown() {
        Map<String, String> launcherProperties = launcherClassifiedProperties();
        assertEquals(new LinkedHashSet<>(List.of(
            "file.encoding",
            "ibm.serversocket.recover",
            "java.io.tmpdir",
            "java.library.path",
            "java.protocol.handler.pkgs",
            "javax.net.debug",
            "jdk.tls.client.cipherSuites",
            "loader.path",
            "java.security.properties")), new LinkedHashSet<>(launcherProperties.keySet()),
            "The launcher-classified set is the JVM-level group that stays in start.sh (design Q7)");
    }

    private static Map<String, String> launcherClassifiedProperties() {
        Map<String, String> launcherProperties = new LinkedHashMap<>();
        for (ZoweYamlJvmSystemProperties.Entry entry : ZoweYamlJvmSystemProperties.entries().values()) {
            if (entry.target() == ZoweYamlJvmSystemProperties.Target.LAUNCHER) {
                launcherProperties.put(entry.property(), entry.evidence());
            }
        }
        return launcherProperties;
    }

    @Test
    void givenFrozenReferenceResources_whenHashing_thenTheyAreByteIdenticalToTheReferenceCommit() throws Exception {
        for (Map.Entry<String, String> entry : REFERENCE_CHECKSUMS.entrySet()) {
            try (InputStream stream = resource(REFERENCE + entry.getKey())) {
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                String actual = HexFormat.of().formatHex(digest.digest(stream.readAllBytes()));
                assertEquals(entry.getValue(), actual,
                    "Frozen reference file " + entry.getKey() + " must not be edited (source: git show "
                        + REFERENCE_COMMIT + ")");
            }
        }
        assertTrue(Files.isRegularFile(Path.of(resourcePath(REFERENCE + "README.md"))),
            "The never-edit README must be next to the frozen reference files");
    }

    @Test
    void givenFixtures_whenListingCases_thenAllRequiredScenariosArePresent() {
        assertEquals(new LinkedHashSet<>(CASE_NAMES), new LinkedHashSet<>(results.keySet()));
        assertTrue(results.containsKey("ha-ha1") && results.containsKey("ha-ha2"),
            "Both HA instances must be checked");
        assertEquals("zosmf", results.get("ha-ha1").reference().get("apiml.security.auth.provider"));
        assertEquals("saf", results.get("ha-ha2").reference().get("apiml.security.auth.provider"));
        assertEquals("https://ha.example.com:7554", results.get("ha-ha1").reference().get("apiml.service.externalUrl"));
        assertEquals("https://ha.example.com:7555", results.get("ha-ha2").reference().get("apiml.service.externalUrl"));
        assertTrue(FIXTURE_NAMES.size() >= 5, "At least five fixtures are required by AC 4");
    }

    private CaseResult runCase(String caseName, Path mergedFile, Map<String, String> env) throws Exception {
        Map<String, String> referenceArguments = runReferenceLauncher(caseName, env);
        Map<String, String> thinArguments = runThinLauncher(caseName, env);
        Map<String, String> effectiveValues = runJavaLoader(mergedFile, env, referenceArguments.keySet());
        Map<String, Diff> differences = new LinkedHashMap<>();
        Map<String, ZoweYamlJvmSystemProperties.Entry> jvmProperties = ZoweYamlJvmSystemProperties.entries();
        for (Map.Entry<String, String> entry : referenceArguments.entrySet()) {
            String property = entry.getKey();
            ZoweYamlJvmSystemProperties.Entry jvmProperty = jvmProperties.get(property);
            if (jvmProperty != null && jvmProperty.target() == ZoweYamlJvmSystemProperties.Target.LAUNCHER) {
                continue; // stays in the thin launcher (design Q7), compared thin launcher vs reference
            }
            String javaValue = effectiveValues.get(property);
            if (!Objects.equals(entry.getValue(), javaValue)) {
                differences.put(property, new Diff(entry.getValue(), javaValue));
            }
        }
        return new CaseResult(caseName, new LinkedHashMap<>(referenceArguments),
            new LinkedHashMap<>(thinArguments), differences);
    }

    private Map<String, String> runReferenceLauncher(String caseName, Map<String, String> fixtureEnv) throws Exception {
        Path argsFile = workDir.resolve("java-arguments-" + caseName + ".txt");
        Path stdoutFile = workDir.resolve("reference-" + caseName + ".out");
        Path stderrFile = workDir.resolve("reference-" + caseName + ".err");

        ProcessBuilder builder = new ProcessBuilder("/bin/sh", referenceRoot.resolve("start.sh").toString());
        builder.directory(referenceRoot.toFile());
        builder.redirectOutput(stdoutFile.toFile());
        builder.redirectError(stderrFile.toFile());
        Map<String, String> processEnv = builder.environment();
        processEnv.clear();
        processEnv.put("PATH", referenceBin + ":/usr/bin:/bin");
        processEnv.put("HOME", workDir.toString());
        processEnv.put("JAVA_ARGUMENTS_FILE", argsFile.toString());
        processEnv.put("LAUNCH_COMPONENT", referenceRoot.toString());
        processEnv.putAll(fixtureEnv);

        Process process = builder.start();
        boolean finished = process.waitFor(60, TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
            fail("Reference launcher timed out for fixture " + caseName);
        }
        assertEquals(0, process.exitValue(), "Reference launcher failed for fixture " + caseName
            + "\nstdout:\n" + readIfExists(stdoutFile) + "\nstderr:\n" + readIfExists(stderrFile));
        assertTrue(Files.isRegularFile(argsFile), "Mock java did not run for fixture " + caseName);
        Map<String, String> properties = parseJavaArguments(argsFile);
        assertFalse(properties.isEmpty(), "Reference launcher produced no -D properties for " + caseName);
        return properties;
    }

    /**
     * Runs the thin launcher of this branch (S3a) with the same flattened fixture environment
     * and the same mock {@code java} as the reference launcher.
     */
    private Map<String, String> runThinLauncher(String caseName, Map<String, String> fixtureEnv) throws Exception {
        Path argsFile = workDir.resolve("thin-java-arguments-" + caseName + ".txt");
        Path stdoutFile = workDir.resolve("thin-" + caseName + ".out");
        Path stderrFile = workDir.resolve("thin-" + caseName + ".err");

        ProcessBuilder builder = new ProcessBuilder("/bin/sh", thinRoot.resolve("start.sh").toString());
        builder.directory(thinRoot.toFile());
        builder.redirectOutput(stdoutFile.toFile());
        builder.redirectError(stderrFile.toFile());
        Map<String, String> processEnv = builder.environment();
        processEnv.clear();
        processEnv.put("PATH", mockBin + ":/usr/bin:/bin");
        processEnv.put("HOME", workDir.toString());
        processEnv.put("JAVA_ARGUMENTS_FILE", argsFile.toString());
        processEnv.put("LAUNCH_COMPONENT", thinRoot.toString());
        processEnv.putAll(fixtureEnv);

        Process process = builder.start();
        boolean finished = process.waitFor(60, TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
            fail("Thin launcher timed out for fixture " + caseName);
        }
        assertEquals(0, process.exitValue(), "Thin launcher failed for fixture " + caseName
            + "\nstdout:\n" + readIfExists(stdoutFile) + "\nstderr:\n" + readIfExists(stderrFile));
        assertTrue(Files.isRegularFile(argsFile), "Mock java did not run for the thin launcher, fixture " + caseName);
        Map<String, String> properties = parseJavaArguments(argsFile);
        assertFalse(properties.isEmpty(), "Thin launcher produced no -D properties for " + caseName);
        return properties;
    }

    private static Map<String, String> parseJavaArguments(Path argsFile) throws IOException {
        Map<String, String> properties = new LinkedHashMap<>();
        for (String line : Files.readAllLines(argsFile, StandardCharsets.UTF_8)) {
            if (!line.startsWith("-D")) {
                continue;
            }
            String body = line.substring(2);
            int separator = body.indexOf('=');
            String name = separator < 0 ? body : body.substring(0, separator);
            String value = separator < 0 ? "" : body.substring(separator + 1);
            properties.put(name, value); // JVM last -D occurrence wins
        }
        return properties;
    }

    private Map<String, String> runJavaLoader(Path mergedFile, Map<String, String> fixtureEnv,
                                              Set<String> referenceProperties) {
        Properties before = new Properties();
        before.putAll(System.getProperties());
        // The loader sets the Java-classified JVM properties (design Q7) with System.setProperty.
        // Other tests in the same JVM leave these properties behind: any @AcceptanceTest that boots
        // the caching layer runs InfinispanConfig.configureClusterProperties
        // (caching-service .../InfinispanConfig.java) which sets jgroups.bind.port, bind.address,
        // keyExchange.port, keyExchange.socketTimeout and tcp.diag.enabled. Clear the classified
        // properties first, so a value the loader sets that happens to equal the leftover value is
        // still observed as set by the loader and the result does not depend on test order.
        List<String> javaClassifiedProperties = javaClassifiedProperties();
        for (String property : javaClassifiedProperties) {
            System.clearProperty(property);
        }
        StandardEnvironment environment = new StandardEnvironment();
        Map<String, Object> systemProperties = new LinkedHashMap<>();
        environment.getPropertySources().replace("systemProperties",
            new MapPropertySource("systemProperties", systemProperties));
        environment.getPropertySources().replace("systemEnvironment",
            new SystemEnvironmentPropertySource("systemEnvironment",
                new LinkedHashMap<String, Object>(fixtureEnv)));
        try {
            new ZoweYamlEnvironmentPostProcessor(fixtureEnv::get)
                .postProcessEnvironment(environment, new SpringApplication());
            copyChangedSystemProperties(before, systemProperties);
            for (String property : javaClassifiedProperties) {
                String value = System.getProperty(property);
                if (value != null) {
                    systemProperties.put(property, value);
                }
            }
            ConfigDataEnvironmentPostProcessor.applyTo(environment);
            Map<String, String> effective = new LinkedHashMap<>();
            for (String property : referenceProperties) {
                effective.put(property, environment.getProperty(property));
            }
            return effective;
        } finally {
            restoreSystemProperties(before);
        }
    }

    private static List<String> javaClassifiedProperties() {
        List<String> properties = new ArrayList<>();
        for (ZoweYamlJvmSystemProperties.Entry entry : ZoweYamlJvmSystemProperties.entries().values()) {
            if (entry.target() == ZoweYamlJvmSystemProperties.Target.JAVA) {
                properties.add(entry.property());
            }
        }
        return properties;
    }

    private static void copyChangedSystemProperties(Properties before, Map<String, Object> target) {
        Properties current = System.getProperties();
        for (String key : current.stringPropertyNames()) {
            String value = current.getProperty(key);
            if (!Objects.equals(before.getProperty(key), value)) {
                target.put(key, value);
            }
        }
    }

    private static void restoreSystemProperties(Properties before) {
        Properties current = System.getProperties();
        for (String key : new ArrayList<>(current.stringPropertyNames())) {
            if (!before.containsKey(key)) {
                current.remove(key);
            } else if (!Objects.equals(before.getProperty(key), current.getProperty(key))) {
                current.setProperty(key, before.getProperty(key));
            }
        }
        for (String key : before.stringPropertyNames()) {
            if (!current.containsKey(key)) {
                current.setProperty(key, before.getProperty(key));
            }
        }
    }

    private void prepareReference() throws Exception {
        referenceRoot = Files.createDirectories(workDir.resolve("reference-run"));
        referenceBin = Files.createDirectories(workDir.resolve("mock-bin"));
        Path scripts = Files.createDirectories(referenceRoot.resolve("scripts"));
        copyResource(REFERENCE + "start.sh", referenceRoot.resolve("start.sh"));
        copyResource(REFERENCE + "apiml-common-scripts.sh", scripts.resolve("apiml-common-scripts.sh"));
        copyResource(REFERENCE + "parse_jvm_args.sh", scripts.resolve("parse_jvm_args.sh"));
        Path mockJava = referenceBin.resolve("java");
        Files.writeString(mockJava, "#!/bin/sh\nprintf '%s\\n' \"$@\" > \"$JAVA_ARGUMENTS_FILE\"\n",
            StandardCharsets.UTF_8);
        assertTrue(mockJava.toFile().setExecutable(true), "Cannot make mock java executable");
        mockBin = referenceBin;
    }

    /**
     * Copies the thin launcher of this branch into a run directory so it can be executed the way
     * the package runs it: {@code start.sh} with {@code scripts/} next to it, started through
     * {@code LAUNCH_COMPONENT}.
     */
    private void prepareThinLauncher() throws IOException {
        Path repositoryRoot = repositoryRoot();
        thinRoot = Files.createDirectories(workDir.resolve("thin-run"));
        Path scripts = Files.createDirectories(thinRoot.resolve("scripts"));
        Files.copy(repositoryRoot.resolve(THIN_START), thinRoot.resolve("start.sh"));
        Files.copy(repositoryRoot.resolve(THIN_COMMON_SCRIPTS), scripts.resolve("apiml-common-scripts.sh"));
        Files.copy(repositoryRoot.resolve(THIN_PARSE_JVM_ARGS), scripts.resolve("parse_jvm_args.sh"));
    }

    private static Path repositoryRoot() {
        return ZoweYamlDerivationTestSupport.repositoryRoot();
    }

    private Map<String, String> flattenEffective(Map<String, Object> effective, String hostname) {
        Map<String, String> flattened = new LinkedHashMap<>();
        flattenNode(effective, true, "ZWE_", flattened);
        Map<String, String> sanitized = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : flattened.entrySet()) {
            String key = entry.getKey().replaceAll("[^a-zA-Z0-9]", "_");
            if (entry.getValue() != null) {
                sanitized.put(key, entry.getValue());
            }
        }
        // component configs: every ZWE_components_apiml_* value is also exported as ZWE_configs_*
        Map<String, String> configs = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : sanitized.entrySet()) {
            if (entry.getKey().startsWith("ZWE_components_apiml_")) {
                configs.put("ZWE_configs_" + entry.getKey().substring("ZWE_components_apiml_".length()),
                    entry.getValue());
            }
        }
        sanitized.putAll(configs);
        sanitized.put("ZWE_haInstance_hostname", hostname == null ? "localhost" : hostname);
        sanitized.put("ZWE_DISCOVERY_SERVICES_LIST", discoveryServicesList(effective));
        sanitized.put("ZWE_ALLOWED_DOMAINS", allowedDomains(effective));
        return sanitized;
    }

    private static void flattenNode(Object node, boolean first, String keyPrefix, Map<String, String> result) {
        if (node instanceof List<?> list) {
            result.put(keyPrefix, list.stream()
                .map(value -> value == null ? "" : String.valueOf(value))
                .collect(Collectors.joining(",")));
            for (int i = 0; i < list.size(); i++) {
                flattenNode(list.get(i), false, keyPrefix + (first ? "" : "_") + i, result);
            }
        } else if (node instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                flattenNode(entry.getValue(), false,
                    keyPrefix + (first ? "" : "_") + entry.getKey(), result);
            }
        } else if (node != null) {
            result.put(keyPrefix, String.valueOf(node));
        }
    }

    private static String discoveryServicesList(Map<String, Object> config) {
        Map<?, ?> haInstances = asMap(config.get("haInstances"));
        if (haInstances != null && !haInstances.isEmpty()) {
            List<String> urls = new ArrayList<>();
            Map<?, ?> baseDiscovery = asMap(get(config, "components", "discovery"));
            for (Object key : haInstances.keySet()) {
                Map<?, ?> instance = asMap(haInstances.get(key));
                Object hostname = instance.get("hostname");
                if (hostname == null || String.valueOf(hostname).isEmpty()) {
                    if (haInstances.size() == 1) {
                        return discoveryServicesListNonHa(config);
                    }
                    throw new IllegalStateException("HA instance " + key + " has no hostname");
                }
                Map<?, ?> instanceDiscovery = asMap(get(instance, "components", "discovery"));
                Object enabled = instanceDiscovery != null && instanceDiscovery.get("enabled") != null
                    ? instanceDiscovery.get("enabled")
                    : (baseDiscovery == null ? null : baseDiscovery.get("enabled"));
                if (!Boolean.TRUE.equals(enabled)) {
                    continue;
                }
                Object port = instanceDiscovery != null && instanceDiscovery.get("port") != null
                    ? instanceDiscovery.get("port")
                    : (baseDiscovery == null ? null : baseDiscovery.get("port"));
                if (port == null) {
                    throw new IllegalStateException("Missing discovery port for HA instance " + key);
                }
                String url = "https://" + hostname + ":" + port + "/eureka/";
                if (!urls.contains(url)) {
                    urls.add(url);
                }
            }
            return String.join(",", urls);
        }
        return discoveryServicesListNonHa(config);
    }

    private static String discoveryServicesListNonHa(Map<String, Object> config) {
        Map<?, ?> discovery = asMap(get(config, "components", "discovery"));
        if (discovery == null || !Boolean.TRUE.equals(discovery.get("enabled"))) {
            return "";
        }
        Object port = discovery.get("port");
        if (port == null) {
            throw new IllegalStateException("Missing components.discovery.port");
        }
        List<String> urls = new ArrayList<>();
        for (String domain : asStringList(get(config, "zowe", "externalDomains"))) {
            String url = "https://" + domain + ":" + port + "/eureka/";
            if (!urls.contains(url)) {
                urls.add(url);
            }
        }
        return String.join(",", urls);
    }

    private static String allowedDomains(Map<String, Object> config) {
        Set<String> defaults = new LinkedHashSet<>();
        Map<?, ?> haInstances = asMap(config.get("haInstances"));
        if (haInstances != null) {
            for (Object key : haInstances.keySet()) {
                Map<?, ?> instance = asMap(haInstances.get(key));
                Object hostname = instance.get("hostname");
                if (hostname == null || String.valueOf(hostname).isEmpty()) {
                    throw new IllegalStateException("HA instance " + key + " has no hostname");
                }
                defaults.add(String.valueOf(hostname));
            }
        }
        defaults.addAll(asStringList(get(config, "zowe", "externalDomains")));
        Object zosmfHost = get(config, "zOSMF", "host");
        if (zosmfHost != null && !String.valueOf(zosmfHost).isEmpty()) {
            defaults.add(String.valueOf(zosmfHost));
        }
        defaults.addAll(asStringList(get(config, "zowe", "network", "server", "listenAddresses")));
        Set<String> combined = new LinkedHashSet<>();
        for (String entry : defaults) {
            combined.add(entry.trim());
        }
        for (String entry : asStringList(get(config, "zowe", "network", "allowedDomains"))) {
            combined.add(entry.trim());
        }
        combined.removeIf(entry -> entry.isEmpty() || entry.startsWith(",") || entry.endsWith(","));
        return String.join(",", combined);
    }

    private Map<String, Object> mergeHaInstance(Map<String, Object> base, Map<?, ?> instance) {
        Object merged = merge(instance, base);
        Map<String, Object> result = new LinkedHashMap<>();
        if (merged instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                result.put(String.valueOf(entry.getKey()), deepCopy(entry.getValue()));
            }
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private static Object merge(Object overrides, Object base) {
        if (base instanceof List<?> baseList) {
            if (overrides instanceof List<?> overrideList) {
                return deepCopy(overrideList); // mergeArrays = false
            }
            return deepCopy(overrides);
        }
        if (base instanceof Map<?, ?> baseMap) {
            if (!(overrides instanceof Map<?, ?> overrideMap)) {
                return deepCopy(overrides);
            }
            Map<String, Object> result = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : baseMap.entrySet()) {
                String key = String.valueOf(entry.getKey());
                if (!overrideMap.containsKey(entry.getKey())) {
                    result.put(key, deepCopy(entry.getValue()));
                } else {
                    result.put(key, merge(overrideMap.get(entry.getKey()), entry.getValue()));
                }
            }
            for (Map.Entry<?, ?> entry : overrideMap.entrySet()) {
                String key = String.valueOf(entry.getKey());
                if (!baseMap.containsKey(entry.getKey())) {
                    result.put(key, deepCopy(entry.getValue()));
                }
            }
            return result;
        }
        return deepCopy(overrides);
    }

    private static Object deepCopy(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                copy.put(String.valueOf(entry.getKey()), deepCopy(entry.getValue()));
            }
            return copy;
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>();
            for (Object item : list) {
                copy.add(deepCopy(item));
            }
            return copy;
        }
        return value;
    }

    private static Map<?, ?> asMap(Object value) {
        return value instanceof Map<?, ?> map ? map : null;
    }

    private static List<String> asStringList(Object value) {
        if (value instanceof List<?> list) {
            return list.stream().map(String::valueOf).collect(Collectors.toList());
        }
        if (value == null) {
            return new ArrayList<>();
        }
        return new ArrayList<>(List.of(String.valueOf(value)));
    }

    private static Object get(Object node, String... path) {
        Object current = node;
        for (String part : path) {
            if (!(current instanceof Map<?, ?> map)) {
                return null;
            }
            current = map.get(part);
        }
        return current;
    }

    private Map<String, String> loadExceptions() throws IOException {
        Map<String, String> exceptions = new LinkedHashMap<>();
        for (String raw : readLines(EXCEPTIONS)) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String[] parts = line.split("\\s+", 3);
            assertTrue(parts.length == 3 && !parts[2].trim().isEmpty(),
                "Invalid exception entry (expected <property> <fixture|*> <reason>): " + line);
            String key = parts[0] + " " + parts[1];
            assertFalse(exceptions.containsKey(key), "Duplicate exception entry: " + key);
            exceptions.put(key, parts[2].trim());
        }
        return exceptions;
    }

    private static List<String> readLines(String resource) throws IOException {
        try (InputStream stream = resource(resource)) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8).lines().collect(Collectors.toList());
        }
    }

    private static String readResourceString(String resource) {
        return String.join("\n", readLinesUnchecked(resource));
    }

    private static List<String> readLinesUnchecked(String resource) {
        try {
            return readLines(resource);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read " + resource, e);
        }
    }

    private Map<String, Object> loadYamlResource(String resource) throws IOException {
        try (InputStream stream = resource(resource);
             Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            Object loaded = new Yaml().load(reader);
            assertTrue(loaded instanceof Map<?, ?>, "Fixture must be a YAML mapping: " + resource);
            Map<String, Object> result = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) loaded).entrySet()) {
                result.put(String.valueOf(entry.getKey()), entry.getValue());
            }
            return result;
        }
    }

    private Path writeYaml(Path path, Map<String, Object> content) throws IOException {
        Files.writeString(path, new Yaml().dump(content), StandardCharsets.UTF_8);
        return path;
    }

    private void copyResource(String resource, Path target) throws IOException {
        try (InputStream stream = resource(resource)) {
            Files.copy(stream, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static InputStream resource(String name) {
        InputStream stream = ZoweYamlConfigParityTest.class.getClassLoader().getResourceAsStream(name);
        assertNotNull(stream, "Missing test resource " + name);
        return stream;
    }

    private static String resourcePath(String name) {
        return Objects.requireNonNull(ZoweYamlConfigParityTest.class.getClassLoader().getResource(name),
            "Missing test resource " + name).getPath();
    }

    private static String readIfExists(Path path) {
        try {
            return Files.exists(path) ? Files.readString(path, StandardCharsets.UTF_8) : "";
        } catch (IOException e) {
            return "<unreadable: " + e.getMessage() + ">";
        }
    }

    private static String display(String property, String value) {
        if (property.toLowerCase().contains("password")) {
            return "<redacted>";
        }
        return value == null ? "<null>" : "'" + value + "'";
    }

    private record Diff(String reference, String java) {
    }

    private record CaseResult(String name, Map<String, String> reference, Map<String, String> thinLauncher,
                              Map<String, Diff> differences) {
    }

}
