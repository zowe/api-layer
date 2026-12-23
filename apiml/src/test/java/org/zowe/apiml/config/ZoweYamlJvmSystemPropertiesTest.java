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

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ZoweYamlJvmSystemPropertiesTest {

    private static final Set<String> JAVA_CLASSIFIED = Set.of(
        "jgroups.bind.address",
        "jgroups.bind.port",
        "jgroups.keyExchange.port",
        "jgroups.keyExchange.socketTimeout",
        "jgroups.tcp.diag.enabled",
        "jgroups.thread.virtual",
        "org.infinispan.threads.virtual");

    private static final Set<String> LAUNCHER_CLASSIFIED = Set.of(
        "file.encoding",
        "ibm.serversocket.recover",
        "java.io.tmpdir",
        "java.library.path",
        "java.protocol.handler.pkgs",
        "javax.net.debug",
        "jdk.tls.client.cipherSuites",
        "loader.path",
        "java.security.properties");

    @Test
    void givenClassificationFile_whenLoaded_thenEveryEntryHasEvidenceAndExpectedClassification() {
        Map<String, ZoweYamlJvmSystemProperties.Entry> entries = ZoweYamlJvmSystemProperties.entries();
        Set<String> java = new LinkedHashSet<>();
        Set<String> launcher = new LinkedHashSet<>();
        for (ZoweYamlJvmSystemProperties.Entry entry : entries.values()) {
            assertFalse(entry.evidence().isBlank(), "Evidence missing for " + entry.property());
            if (entry.target() == ZoweYamlJvmSystemProperties.Target.JAVA) {
                java.add(entry.property());
            } else {
                launcher.add(entry.property());
            }
        }
        assertEquals(JAVA_CLASSIFIED, java);
        assertEquals(LAUNCHER_CLASSIFIED, launcher);
        assertEquals(16, entries.size());
    }

    @Test
    void givenJavaClassifiedProperty_whenApply_thenSystemPropertyIsSet() {
        String previous = System.getProperty("jgroups.bind.port");
        try {
            ZoweYamlJvmSystemProperties.apply(Map.of("jgroups.bind.port", "7699"));
            assertEquals("7699", System.getProperty("jgroups.bind.port"));
        } finally {
            restore("jgroups.bind.port", previous);
        }
    }

    @Test
    void givenLauncherClassifiedProperty_whenApply_thenSystemPropertyIsNotChanged() {
        String previous = System.getProperty("loader.path");
        try {
            System.clearProperty("loader.path");
            ZoweYamlJvmSystemProperties.apply(Map.of("loader.path", "/tmp/lib"));
            assertNull(System.getProperty("loader.path"));
        } finally {
            restore("loader.path", previous);
        }
    }

    @Test
    void givenUnclassifiedProperty_whenApply_thenItFailsFast() {
        Map<String, String> unclassified = Map.of("my.unclassified.property", "x");
        IllegalStateException exception = assertThrows(IllegalStateException.class,
            () -> ZoweYamlJvmSystemProperties.apply(unclassified));
        assertTrue(exception.getMessage().contains("my.unclassified.property"), exception.getMessage());
    }

    @Test
    void givenMergedFileWithCachingSettings_whenApplied_thenEveryJavaClassifiedValueIsSet() {
        Map<String, Object> flattened = ZoweYamlDerivationTestSupport.flatten("""
            zowe:
              externalDomains:
                - myhost
            components:
              apiml:
                apiml:
                  storage:
                    infinispan:
                      useVirtualThreads: true
                      jgroups:
                        host: 10.1.2.3
                        port: 7602
                        keyExchange:
                          port: 7603
                          socketTimeout: 6000
                        tcp:
                          diag:
                            enabled: true
            """);
        Map<String, String> previous = new java.util.LinkedHashMap<>();
        for (String property : JAVA_CLASSIFIED) {
            previous.put(property, System.getProperty(property));
        }
        try {
            ZoweYamlDerivedProperties.applyJvmSystemProperties(flattened, name -> null);

            assertEquals("true", System.getProperty("org.infinispan.threads.virtual"));
            assertEquals("true", System.getProperty("jgroups.thread.virtual"));
            assertEquals("10.1.2.3", System.getProperty("jgroups.bind.address"));
            assertEquals("7602", System.getProperty("jgroups.bind.port"));
            assertEquals("7603", System.getProperty("jgroups.keyExchange.port"));
            assertEquals("6000", System.getProperty("jgroups.keyExchange.socketTimeout"));
            assertEquals("true", System.getProperty("jgroups.tcp.diag.enabled"));
        } finally {
            for (Map.Entry<String, String> entry : previous.entrySet()) {
                restore(entry.getKey(), entry.getValue());
            }
        }
    }

    private static void restore(String property, String previous) {
        if (previous == null) {
            System.clearProperty(property);
        } else {
            System.setProperty(property, previous);
        }
    }

}
