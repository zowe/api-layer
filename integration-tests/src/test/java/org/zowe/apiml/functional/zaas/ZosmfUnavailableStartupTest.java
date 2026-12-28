/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.functional.zaas;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Issue #5134: ZWEAG108E says "ZAAS is shutting down", but ZAAS keeps running.
 * <p>
 * The test starts ZAAS (standalone {@code zaas-package} and the {@code apiml} modulith) through the real
 * {@code start.sh}, with {@code zosmf} as the authentication provider and a z/OSMF service ID that is never
 * registered. {@code JwtSecurity} then waits for z/OSMF and, one minute later, logs ZWEAG108E. The test reads the
 * process output and checks:
 * <ul>
 *     <li>ZWEAG108E is logged with the configured service ID (control, passes today),</li>
 *     <li>ZAAS is still running and answering after the message (control, passes today),</li>
 *     <li>the logged text no longer says "ZAAS is shutting down" (fails until #5134 is fixed),</li>
 *     <li>the logged text is the text proposed in #5134 (fails until #5134 is fixed).</li>
 * </ul>
 * The reason and action of the message are not logged. They are read from the message catalog packaged in the
 * built ZAAS jar, because the docs site generates the error-code page from that catalog.
 * <p>
 * The test needs the built jars ({@code ./gradlew build -x test}) and a Unix-like system. It runs only in
 * {@code :integration-tests:runZosmfUnavailableStartupTest}; every other integration-test task excludes the tag.
 */
@Slf4j
@Tag("ZosmfUnavailableStartupTest")
@DisabledOnOs(OS.WINDOWS)
class ZosmfUnavailableStartupTest {

    static final String MISSING_ZOSMF_SERVICE_ID = "gh5134missingzosmf";
    static final String MESSAGE_ID = "ZWEAG108E";
    static final String MESSAGE_KEY = "org.zowe.apiml.security.zosmfInstanceNotFound";
    static final String EXPECTED_TEXT = "z/OSMF instance '" + MISSING_ZOSMF_SERVICE_ID + "' not found or incorrectly configured.";
    static final String CATALOG = "zaas-log-messages.yml";

    /**
     * JwtSecurity schedules the check one minute after it starts waiting, startup itself takes up to ~2 minutes on CI.
     */
    static final Duration MESSAGE_TIMEOUT = Duration.ofMinutes(5);
    /**
     * How long ZAAS has to stay up after ZWEAG108E is logged.
     */
    static final Duration STILL_RUNNING_AFTER = Duration.ofSeconds(30);

    private static final Pattern MESSAGE_PATTERN = Pattern.compile("(" + MESSAGE_ID + " .*)$");

    static Path repositoryRoot() {
        Path current = Paths.get("").toAbsolutePath().normalize();
        if (Files.exists(current.resolve("gradlew")) && Files.isDirectory(current.resolve("integration-tests"))) {
            return current;
        }
        return current.getParent();
    }

    /**
     * One ZAAS process started via start.sh. The output is kept in memory so the test can search the log.
     */
    static class ZaasProcess {

        private final boolean modulith;
        private final int port;
        private final List<String> lines = new CopyOnWriteArrayList<>();
        private final ExecutorService reader = Executors.newSingleThreadExecutor();
        private Process process;
        private volatile String pid;

        ZaasProcess(boolean modulith, int port) {
            this.modulith = modulith;
            this.port = port;
        }

        String name() {
            return modulith ? "apiml" : "zaas";
        }

        void start() {
            Path root = repositoryRoot();
            String javaHome = System.getProperty("java.home");

            Map<String, String> env = new HashMap<>();
            env.put("JAVA_HOME", javaHome);
            env.put("ZWE_java_home", javaHome);
            env.put("LAUNCH_COMPONENT", (modulith ? "apiml" : "zaas-service") + "/build/libs");
            env.put("CMMN_LB", "build/libs/api-layer-lite-lib-all.jar");
            env.put("logbackService", modulith ? "ZWEAGW1" : "ZWEAZS1");
            env.put("ZWE_haInstance_id", "localhost_gh5134_" + name());
            env.put("ZWE_haInstance_hostname", "localhost");
            env.put("ZWE_zowe_workspaceDirectory", root.resolve("integration-tests/build/gh5134-workspace").toString());
            env.put("ZWE_zowe_certificate_keystore_file", "keystore/service/service.keystore.p12");
            env.put("ZWE_zowe_certificate_keystore_password", "password");
            env.put("ZWE_zowe_certificate_keystore_alias", "localhost");
            env.put("ZWE_zowe_certificate_key_password", "password");
            env.put("ZWE_zowe_certificate_truststore_file", "keystore/service/service.truststore.p12");
            env.put("ZWE_zowe_certificate_truststore_password", "password");
            env.put("ZWE_ALLOWED_DOMAINS", "localhost:*");
            env.put("ZWE_configs_port", String.valueOf(port));
            env.put("ZWE_configs_apiml_health_protected", "false");
            env.put("ZWE_configs_heap_max", "384");
            // the scenario: z/OSMF is the authentication provider, but the configured instance is never registered
            env.put("ZWE_configs_apiml_security_auth_provider", "zosmf");
            env.put("ZWE_configs_apiml_security_auth_zosmf_serviceId", MISSING_ZOSMF_SERVICE_ID);
            // the default SAF (native) authorization needs z/OS, off-platform ZAAS would fail to start
            env.put("ZWE_configs_apiml_security_authorization_provider", "dummy");
            // modulith: the embedded Discovery Service; standalone: nothing listens there, z/OSMF can never be found
            env.put("ZWE_DISCOVERY_SERVICES_LIST", "https://localhost:" + (port + 1) + "/eureka/");
            if (modulith) {
                env.put("ZWE_configs_internal_discovery_port", String.valueOf(port + 1));
            }

            ProcessBuilder builder = new ProcessBuilder((modulith ? "apiml" : "zaas") + "-package/src/main/resources/bin/start.sh");
            builder.environment().keySet().removeIf(key -> key.startsWith("ZWE_components_gateway_apiml_security_auth"));
            builder.environment().putAll(env);
            builder.directory(root.toFile());
            builder.redirectErrorStream(true);
            try {
                log.info("Starting {} on port {} with z/OSMF service ID '{}'", name(), port, MISSING_ZOSMF_SERVICE_ID);
                process = builder.start();
            } catch (IOException e) {
                fail("Cannot start " + name() + " via start.sh", e);
            }
            reader.submit(this::readOutput);
        }

        private void readOutput() {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (pid == null && line.startsWith("pid=")) {
                        pid = line.substring("pid=".length()).trim();
                    }
                    lines.add(line);
                    log.info("[{}] {}", name(), line);
                }
            } catch (IOException e) {
                log.warn("Cannot read the output of {}", name(), e);
            }
        }

        Optional<String> messageLine() {
            return lines.stream().filter(line -> line.contains(MESSAGE_ID)).findFirst();
        }

        /**
         * @return message text after the message ID, e.g. "ZWEAG108E z/OSMF instance ..."
         */
        String loggedMessage() {
            String line = messageLine().orElseThrow(() -> new AssertionError(MESSAGE_ID + " was not logged by " + name()));
            Matcher matcher = MESSAGE_PATTERN.matcher(line);
            assertTrue(matcher.find(), "Unexpected log line format: " + line);
            return matcher.group(1).trim();
        }

        boolean javaProcessAlive() {
            return Optional.ofNullable(pid)
                .flatMap(p -> ProcessHandle.of(Long.parseLong(p)))
                .map(ProcessHandle::isAlive)
                .orElse(false);
        }

        /**
         * @return HTTP status of the health endpoint, -1 if ZAAS does not answer
         */
        int healthStatus() {
            try {
                HttpsURLConnection connection = (HttpsURLConnection) new URL("https://localhost:" + port + "/application/health").openConnection();
                connection.setSSLSocketFactory(trustAll().getSocketFactory());
                connection.setHostnameVerifier((host, session) -> true);
                connection.setConnectTimeout(5_000);
                connection.setReadTimeout(5_000);
                int status = connection.getResponseCode();
                connection.disconnect();
                return status;
            } catch (Exception e) {
                log.debug("Health check of {} failed: {}", name(), e.getMessage());
                return -1;
            }
        }

        void kill() {
            try {
                if (pid != null) {
                    new ProcessBuilder("kill", "-9", pid).inheritIO().start().waitFor(30, TimeUnit.SECONDS);
                }
                if (process != null) {
                    process.destroyForcibly().waitFor(30, TimeUnit.SECONDS);
                }
            } catch (IOException e) {
                log.warn("Cannot stop {}", name(), e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                reader.shutdownNow();
            }
        }

        private static SSLContext trustAll() throws Exception {
            X509TrustManager trustAllManager = new X509TrustManager() {
                @Override
                public void checkClientTrusted(X509Certificate[] chain, String authType) {
                    // test only, self-signed local certificates
                }

                @Override
                public void checkServerTrusted(X509Certificate[] chain, String authType) {
                    // test only, self-signed local certificates
                }

                @Override
                public X509Certificate[] getAcceptedIssuers() {
                    return new X509Certificate[0];
                }
            };
            TrustManager[] trustAll = {trustAllManager};
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, trustAll, new SecureRandom());
            return context;
        }
    }

    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    abstract static class RunningZaasWithoutZosmf {

        private ZaasProcess zaas;

        abstract boolean modulith();

        abstract int port();

        @BeforeAll
        void startAndWaitForTheMessage() {
            zaas = new ZaasProcess(modulith(), port());
            zaas.start();
            await("ZAAS logs " + MESSAGE_ID)
                .pollInterval(Duration.ofSeconds(2))
                .atMost(MESSAGE_TIMEOUT)
                .until(() -> zaas.messageLine().isPresent());
        }

        @AfterAll
        void stop() {
            if (zaas != null) {
                zaas.kill();
            }
        }

        @Test
        void givenZosmfNeverRegisters_thenZweag108eIsLoggedWithTheServiceId() {
            String message = zaas.loggedMessage();
            assertTrue(message.contains("'" + MISSING_ZOSMF_SERVICE_ID + "'"), "Unexpected message: " + message);
        }

        @Test
        void givenZweag108eWasLogged_thenZaasKeepsRunningAndAnswering() {
            await("ZAAS is still running " + STILL_RUNNING_AFTER.getSeconds() + "s after " + MESSAGE_ID)
                .pollDelay(STILL_RUNNING_AFTER)
                .atMost(STILL_RUNNING_AFTER.plusSeconds(60))
                .pollInterval(Duration.ofSeconds(2))
                .until(() -> zaas.healthStatus() > 0);
            assertTrue(zaas.javaProcessAlive(), "The ZAAS java process ended after " + MESSAGE_ID);
        }

        @Test
        void givenZaasKeepsRunning_thenZweag108eDoesNotSayZaasIsShuttingDown() {
            String message = zaas.loggedMessage();
            assertFalse(StringUtils.containsIgnoreCase(message, "shutting down"),
                MESSAGE_ID + " still claims a shutdown, but ZAAS keeps running: " + message);
        }

        @Test
        void givenZaasKeepsRunning_thenZweag108eHasTheProposedText() {
            assertEquals(MESSAGE_ID + " " + EXPECTED_TEXT, zaas.loggedMessage());
        }

    }

    @Nested
    class StandaloneZaas extends RunningZaasWithoutZosmf {

        @Override
        boolean modulith() {
            return false;
        }

        @Override
        int port() {
            return 18023;
        }

    }

    @Nested
    class Modulith extends RunningZaasWithoutZosmf {

        @Override
        boolean modulith() {
            return true;
        }

        @Override
        int port() {
            return 18010;
        }

    }

    /**
     * The reason and the action are not logged, the docs site generates them from the catalog in the shipped jar.
     */
    @Nested
    class ShippedMessageCatalog {

        private JsonNode messageFrom(String jar) throws IOException {
            File jarFile = repositoryRoot().resolve(jar).toFile();
            assertTrue(jarFile.isFile(), "Build the jar first: " + jarFile);
            byte[] catalog = findEntry(Files.newInputStream(jarFile.toPath()), CATALOG);
            assertNotNull(catalog, CATALOG + " is not packaged in " + jar);

            JsonNode root = new ObjectMapper(new YAMLFactory()).readTree(catalog);
            for (JsonNode message : root.path("messages")) {
                if (MESSAGE_KEY.equals(message.path("key").asText())) {
                    assertEquals("ZWEAG108", message.path("number").asText(), "The message number must not change");
                    return message;
                }
            }
            return fail(MESSAGE_KEY + " is missing in " + CATALOG + " of " + jar);
        }

        /**
         * Searches the jar and the jars nested in it (Spring Boot BOOT-INF/lib) for the entry.
         */
        private byte[] findEntry(InputStream jar, String name) throws IOException {
            try (ZipInputStream zip = new ZipInputStream(jar)) {
                ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    if (entry.getName().endsWith("/" + name) || entry.getName().equals(name)) {
                        return zip.readAllBytes();
                    }
                    if (entry.getName().endsWith(".jar") && entry.getName().contains("zaas")) {
                        byte[] nested = findEntry(new ByteArrayInputStream(zip.readAllBytes()), name);
                        if (nested != null) {
                            return nested;
                        }
                    }
                }
            }
            return null;
        }

        @ParameterizedTest(name = "{displayName} [{0}]")
        @ValueSource(strings = {"zaas-service/build/libs/zaas-service-lite.jar", "apiml/build/libs/apiml-lite.jar"})
        void reasonSaysWhenTheMessageIsLoggedAndThatZaasContinuesToRun(String jar) throws IOException {
            String reason = messageFrom(jar).path("reason").asText();
            assertTrue(StringUtils.containsIgnoreCase(reason, "one minute"), "Reason does not say when the message is logged: " + reason);
            assertTrue(StringUtils.containsIgnoreCase(reason, "continues to run"), "Reason does not say that ZAAS keeps running: " + reason);
        }

        @ParameterizedTest(name = "{displayName} [{0}]")
        @ValueSource(strings = {"zaas-service/build/libs/zaas-service-lite.jar", "apiml/build/libs/apiml-lite.jar"})
        void actionDoesNotRecommendTheUnusedJwtInitializerTimeout(String jar) throws IOException {
            String action = messageFrom(jar).path("action").asText();
            assertFalse(StringUtils.containsIgnoreCase(action, "jwtInitializerTimeout"),
                "Action still recommends jwtInitializerTimeout, which nothing reads: " + action);
            assertFalse(StringUtils.containsIgnoreCase(action, "default timeout is 5 minutes"),
                "Action still describes a 5 minute timeout, the check runs after one minute: " + action);
        }

        @ParameterizedTest(name = "{displayName} [{0}]")
        @ValueSource(strings = {"zaas-service/build/libs/zaas-service-lite.jar", "apiml/build/libs/apiml-lite.jar"})
        void actionListsTheZosmfChecks(String jar) throws IOException {
            String action = messageFrom(jar).path("action").asText();
            assertTrue(action.contains("/zosmf/info"), "Action does not ask to check /zosmf/info: " + action);
            assertTrue(action.contains("UP"), "Action does not ask to check the Discovery Service status UP: " + action);
            assertTrue(action.contains("zowe.yaml"), "Action does not point to the z/OSMF host and port in zowe.yaml: " + action);
            assertTrue(StringUtils.containsIgnoreCase(action, "certificate"), "Action does not mention the z/OSMF certificate trust: " + action);
        }

    }

}
