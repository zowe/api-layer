/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.functional.caching;

import com.jayway.jsonpath.JsonPath;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.apache.http.HttpHeaders;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.conn.ssl.NoopHostnameVerifier;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.util.EntityUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.springframework.http.MediaType;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.awaitility.Awaitility.await;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Black-box tests for issue #4400 - Infinispan HA configuration with the minimum of settings.
 *
 * <p>Every node is started via {@code apiml-package/src/main/resources/bin/start.sh} with the environment that
 * Zowe's configuration manager exports for a {@code zowe.yaml} with {@code haInstances} (flattened as
 * {@code ZWE_haInstances_<id>_*} plus {@code ZWE_haInstance_id} / {@code ZWE_haInstance_hostname} for the
 * current instance). No node is given {@code storage.infinispan.jgroups.host} or
 * {@code storage.infinispan.initialHosts} unless the scenario is about an explicit override.
 *
 * <p>Each HA instance gets its own loopback address (127.0.0.1, 127.0.0.2, ...) so that several "hosts" can share
 * the same JGroups ports on one Linux machine, exactly like separate LPARs sharing one {@code zowe.yaml}.
 *
 * <p>The observable signal is the Infinispan health detail of each node:
 * {@code components.infinispan.details.infinispan.cluster.{status,initialHosts,members}}.
 */
@Slf4j
@Tag("InfinispanJGroupStabilityTest")
@DisabledOnOs({OS.WINDOWS, OS.MAC}) // 127.0.0.2+ is routed to loopback only on Linux by default
class InfinispanHaAutoConfigurationTest {

    private static final int JGROUPS_PORT = 47600;
    private static final int KEY_EXCHANGE_PORT = 47601;
    private static final String COMPONENT = "apiml";

    private ExecutorService executorService;
    private final List<Node> started = new ArrayList<>();

    @BeforeEach
    void init() {
        executorService = Executors.newCachedThreadPool();
    }

    @AfterEach
    void shutdown() {
        started.forEach(Node::kill);
        started.clear();
        executorService.shutdownNow();
    }

    private static String peer(String address) {
        return address + "[" + JGROUPS_PORT + "]";
    }

    @Nested
    class GivenHaInstancesOnly {

        /**
         * AC1 + AC2: zowe.yaml defines haInstances and nothing about JGroups addresses. Each node must bind JGroups
         * to its own HA hostname and discover the other one.
         */
        @Test
        void whenTwoInstancesStart_thenClusterFormsWithoutJgroupsHostOrInitialHosts() {
            var topology = new Topology()
                .instance("lpar1", "127.0.0.1", 18000, true)
                .instance("lpar2", "127.0.0.2", 28000, true);

            var nodes = topology.startEnabled(Map.of());

            awaitMembers(nodes, 2);
            for (Node node : nodes) {
                var health = node.health();
                assertThat(node + " cluster status", health.clusterStatus(), is("UP"));
                assertThat(node + " initialHosts", health.initialHosts(),
                    containsInAnyOrder(peer("127.0.0.1"), peer("127.0.0.2")));
                assertThat(node + " members", health.members(), hasSize(2));
            }
        }

        /**
         * Gap: an HA instance that does not run the component must not become a JGroups peer. Today the derivation
         * takes every {@code ZWE_haInstances_*_hostname}, so the cluster waits for a peer that never comes and the
         * Infinispan health stays DOWN although every running node is connected.
         */
        @Test
        void whenOneInstanceHasComponentDisabled_thenItIsNotAPeerAndClusterIsUp() {
            var topology = new Topology()
                .instance("lpar1", "127.0.0.1", 18000, true)
                .instance("lpar2", "127.0.0.2", 28000, true)
                .instance("lpar3", "127.0.0.3", 38000, false);

            var nodes = topology.startEnabled(Map.of());

            awaitMembers(nodes, 2);
            for (Node node : nodes) {
                var health = node.health();
                assertThat(node + " initialHosts must list only instances running " + COMPONENT,
                    health.initialHosts(), containsInAnyOrder(peer("127.0.0.1"), peer("127.0.0.2")));
                assertThat(node + " cluster status", health.clusterStatus(), is("UP"));
            }
        }

    }

    @Nested
    class GivenExplicitConfiguration {

        /**
         * AC5: an explicit {@code initialHosts} in zowe.yaml wins over the derived value (no breaking change).
         * {@code lpar9} is a defined HA instance which is deliberately left out of the explicit list.
         */
        @Test
        void whenInitialHostsIsSet_thenExplicitValueWins() {
            var topology = new Topology()
                .instance("lpar1", "127.0.0.1", 18000, true)
                .instance("lpar2", "127.0.0.2", 28000, true)
                .instance("lpar9", "127.0.0.9", 38000, true);

            String explicit = peer("127.0.0.1") + "," + peer("127.0.0.2");
            var nodes = topology.start(List.of("lpar1", "lpar2"),
                Map.of("ZWE_configs_storage_infinispan_initialHosts", explicit));

            awaitMembers(nodes, 2);
            for (Node node : nodes) {
                var health = node.health();
                assertThat(node + " initialHosts", health.initialHosts(),
                    containsInAnyOrder(peer("127.0.0.1"), peer("127.0.0.2")));
                assertThat(node + " cluster status", health.clusterStatus(), is("UP"));
            }
        }

    }

    @Nested
    class GivenNoHaInstances {

        /**
         * AC3: a single instance without haInstances starts a healthy one-member cluster on its own hostname.
         */
        @Test
        void whenSingleInstanceStarts_thenItIsItsOwnOnlyPeer() {
            var node = new Node("single", "127.0.0.1", 18000);
            var env = new HashMap<String, String>();
            env.put("ZWE_haInstance_id", "single");
            env.put("ZWE_haInstance_hostname", "127.0.0.1");
            node.start(env);

            awaitMembers(List.of(node), 1);
            var health = node.health();
            assertThat("initialHosts", health.initialHosts(), containsInAnyOrder(peer("127.0.0.1")));
            assertThat("members", health.members(), hasSize(1));
            assertThat("cluster status", health.clusterStatus(), is("UP"));
        }

    }

    private void awaitMembers(List<Node> nodes, int expectedMembers) {
        await("cluster of " + expectedMembers + " member(s) on " + nodes)
            .pollDelay(20, TimeUnit.SECONDS)
            .pollInterval(5, TimeUnit.SECONDS)
            .timeout(4, TimeUnit.MINUTES)
            .until(() -> nodes.stream().allMatch(n -> {
                var health = n.health();
                return health != null && health.members().size() == expectedMembers;
            }));
    }

    /**
     * The {@code haInstances} section of one zowe.yaml shared by all nodes.
     */
    class Topology {

        private final Map<String, Node> instances = new LinkedHashMap<>();
        private final Map<String, Boolean> enabled = new LinkedHashMap<>();

        Topology instance(String id, String hostname, int basePort, boolean componentEnabled) {
            instances.put(id, new Node(id, hostname, basePort));
            enabled.put(id, componentEnabled);
            return this;
        }

        /**
         * Environment exported by configmgr for the whole zowe.yaml, identical on every instance.
         */
        Map<String, String> sharedEnv() {
            var env = new HashMap<String, String>();
            instances.forEach((id, node) -> {
                env.put("ZWE_haInstances_" + id + "_hostname", node.hostname);
                env.put("ZWE_haInstances_" + id + "_sysname", id.toUpperCase());
                if (!enabled.get(id)) {
                    env.put("ZWE_haInstances_" + id + "_components_" + COMPONENT + "_enabled", "false");
                }
            });
            env.put("ZWE_components_" + COMPONENT + "_enabled", "true");
            env.put("ZWE_DISCOVERY_SERVICES_LIST", instances.entrySet().stream()
                .filter(e -> enabled.get(e.getKey()))
                .map(e -> "https://localhost:" + (e.getValue().basePort + 1) + "/eureka/")
                .collect(Collectors.joining(",")));
            return env;
        }

        List<Node> startEnabled(Map<String, String> extraEnv) {
            return start(enabled.entrySet().stream().filter(Map.Entry::getValue).map(Map.Entry::getKey).toList(), extraEnv);
        }

        List<Node> start(List<String> ids, Map<String, String> extraEnv) {
            var nodes = ids.stream().map(instances::get).toList();
            for (Node node : nodes) {
                var env = sharedEnv();
                env.put("ZWE_haInstance_id", node.id);
                env.put("ZWE_haInstance_hostname", node.hostname);
                env.putAll(extraEnv);
                node.start(env);
            }
            return nodes;
        }

    }

    record Health(String clusterStatus, List<String> initialHosts, List<String> members) {
    }

    class Node {

        private final String id;
        private final String hostname;
        private final int basePort;

        private Process process;
        private volatile String pid;

        Node(String id, String hostname, int basePort) {
            this.id = id;
            this.hostname = hostname;
            this.basePort = basePort;
        }

        void start(Map<String, String> haEnv) {
            var env = new HashMap<String, String>();
            String javaHome = System.getProperty("java.home");
            env.put("ZWE_java_home", javaHome);
            env.put("JAVA_HOME", javaHome);
            env.put("logbackService", "ZWEAGW_" + id);
            env.put("LAUNCH_COMPONENT", "apiml/build/libs");
            env.put("CMMN_LB", "build/libs/api-layer-lite-lib-all.jar");

            env.put("ZWE_configs_port", String.valueOf(basePort + 25));
            env.put("ZWE_configs_internal_discovery_port", String.valueOf(basePort + 1));
            env.put("ZWE_configs_apiml_security_authorization_provider", "dummy");
            env.put("ZWE_configs_apiml_security_auth_provider", "saf");
            env.put("ZWE_configs_apiml_health_protected", "false");

            // the only Infinispan settings: storage mode and the ports shared by the whole cluster
            env.put("ZWE_configs_storage_mode", "infinispan");
            env.put("ZWE_configs_storage_infinispan_jgroups_port", String.valueOf(JGROUPS_PORT));
            env.put("ZWE_configs_storage_infinispan_jgroups_keyExchange_port", String.valueOf(KEY_EXCHANGE_PORT));

            env.put("ZWE_zowe_workspaceDirectory", Paths.get(".").toAbsolutePath().normalize().toString());
            env.put("ZWE_zowe_certificate_keystore_file", "keystore/service/service.keystore.p12");
            env.put("ZWE_zowe_certificate_keystore_password", "password");
            env.put("ZWE_zowe_certificate_keystore_alias", "localhost");
            env.put("ZWE_zowe_certificate_key_password", "password");
            env.put("ZWE_zowe_certificate_truststore_file", "keystore/service/service.truststore.p12");
            env.put("ZWE_zowe_certificate_truststore_password", "password");
            env.put("ZWE_ALLOWED_DOMAINS", "localhost:*,127.0.0.1:*,127.0.0.2:*,127.0.0.3:*,127.0.0.9:*,www.zowe.org,zowe.github.io");
            env.putAll(haEnv);

            log.info("Starting {} as HA instance {} ({}) with ports based on {}", COMPONENT, id, hostname, basePort);
            var builder = new ProcessBuilder("apiml-package/src/main/resources/bin/start.sh");
            // start from a clean environment so no ZWE_* variable of the build machine leaks into the scenario
            builder.environment().keySet().removeIf(k -> k.startsWith("ZWE_") || k.startsWith("CACHING_") || k.startsWith("JGROUPS_"));
            builder.environment().putAll(env);
            builder.directory(new File("../"));
            builder.redirectErrorStream(true);
            try {
                process = builder.start();
                started.add(this);
                readLogs(process);
            } catch (IOException e) {
                fail(e);
            }
        }

        private void readLogs(Process p) {
            executorService.submit(() -> {
                try (InputStream in = p.getInputStream();
                     BufferedReader reader = new BufferedReader(new InputStreamReader(in))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.startsWith("pid=")) {
                            pid = line.substring("pid=".length()).trim();
                        }
                        log.info("[{}] {}", id, line);
                    }
                } catch (IOException e) {
                    log.debug("Log stream of {} closed: {}", id, e.getMessage());
                }
            });
        }

        void kill() {
            try {
                if (StringUtils.isNotBlank(pid)) {
                    new ProcessBuilder("kill", "-9", pid).start().waitFor(10, TimeUnit.SECONDS);
                }
                if (process != null) {
                    process.destroyForcibly().waitFor(30, TimeUnit.SECONDS);
                }
            } catch (IOException | InterruptedException e) {
                log.warn("Cannot stop {}", id, e);
            }
        }

        Health health() {
            var request = new HttpGet("https://localhost:" + (basePort + 25) + "/application/health");
            request.addHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE);
            var config = RequestConfig.custom()
                .setConnectTimeout(5_000).setConnectionRequestTimeout(5_000).setSocketTimeout(5_000).build();
            try (CloseableHttpClient client = HttpClients.custom()
                .setDefaultRequestConfig(config)
                .setSSLContext(JGroupStabilityTest.ignoreSslContext())
                .setSSLHostnameVerifier(new NoopHostnameVerifier())
                .build()) {
                String json = EntityUtils.toString(client.execute(request).getEntity());
                var doc = JsonPath.parse(json);
                String prefix = "$.components.infinispan.details.infinispan.cluster.";
                List<String> initialHosts = doc.read(prefix + "initialHosts");
                List<String> members = doc.read(prefix + "members");
                Health health = new Health(doc.read(prefix + "status", String.class), initialHosts, members);
                log.info("{}: {}", this, health);
                return health;
            } catch (Exception e) {
                log.debug("{} health not available yet: {}", this, e.getMessage());
                return null;
            }
        }

        @Override
        public String toString() {
            return id + "@" + hostname;
        }

    }

}
