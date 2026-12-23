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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ZoweYamlRuntimeEnvironmentAllowlistTest {

    @Test
    void givenAllowlistFile_whenLoaded_thenEveryEntryHasReaderAndReasonAndKnownRuntimeValuesAreListed() {
        ZoweYamlRuntimeEnvironmentAllowlist allowlist = ZoweYamlRuntimeEnvironmentAllowlist.load();

        assertEquals(11, allowlist.names().size());
        assertEquals(Set.of(
            ZoweYamlEnvironmentPostProcessor.HA_CONFIG_VARIABLE,
            ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE,
            "ZWE_haInstance_hostname",
            "ZWE_DISCOVERY_SERVICES_LIST",
            "ZWE_ALLOWED_DOMAINS",
            "ZWE_STATIC_DEFINITIONS_DIR"), allowlist.javaNames());
        assertEquals(Set.of(
            "ZWE_zowe_job_prefix",
            "ZWE_java_home",
            "ZWE_GATEWAY_SHARED_LIBS",
            "ZWE_DISCOVERY_SHARED_LIBS",
            "ZWE_GATEWAY_LIBRARY_PATH"), allowlist.launcherNames());
        for (String name : allowlist.names()) {
            assertFalse(allowlist.reason(name).isBlank(), "Reason missing for " + name);
        }
    }

    @Test
    void givenUnknownVariable_whenContextReadsEnvironment_thenItIsIgnoredWithoutCallingTheLookup() {
        AtomicBoolean called = new AtomicBoolean();
        ZoweYamlDerivationContext context = new ZoweYamlDerivationContext(Map.of(), name -> {
            called.set(true);
            return "value";
        });

        assertNull(context.env("ZWE_NOT_ALLOWED"));
        assertFalse(called.get());
    }

    @Test
    void givenAllowlistedVariable_whenContextReadsEnvironment_thenValueIsReturned() {
        ZoweYamlDerivationContext context = new ZoweYamlDerivationContext(Map.of(),
            name -> "ZWE_haInstance_hostname".equals(name) ? "myhost" : null);

        assertEquals("myhost", context.env("ZWE_haInstance_hostname"));
    }

    @Test
    void givenRichMergedFile_whenDerivingAndApplying_thenEveryEnvironmentLookupIsAllowlisted() {
        Map<String, String> environment = Map.of(
            "ZWE_haInstance_hostname", "myhost",
            "ZWE_DISCOVERY_SERVICES_LIST", "https://myhost:7553/eureka/",
            "ZWE_ALLOWED_DOMAINS", "myhost",
            "ZWE_STATIC_DEFINITIONS_DIR", "/static");
        List<String> requested = new ArrayList<>();
        java.util.function.Function<String, String> lookup = name -> {
            requested.add(name);
            return environment.get(name);
        };
        Map<String, Object> flattened = ZoweYamlDerivationTestSupport.flatten("""
            zowe:
              externalDomains:
                - myhost
            components:
              apiml:
                logging:
                  debug:
                    gateway: true
                apiml:
                  storage:
                    infinispan:
                      jgroups:
                        host: 10.1.2.3
            """);
        Map<String, String> previous = new LinkedHashMap<>();
        for (String property : ZoweYamlJvmSystemProperties.entries().keySet()) {
            previous.put(property, System.getProperty(property));
        }
        try {
            ZoweYamlDerivedProperties.derive(flattened, lookup);
            ZoweYamlDerivedProperties.applyJvmSystemProperties(flattened, lookup);
        } finally {
            for (Map.Entry<String, String> entry : previous.entrySet()) {
                if (entry.getValue() == null) {
                    System.clearProperty(entry.getKey());
                } else {
                    System.setProperty(entry.getKey(), entry.getValue());
                }
            }
        }

        assertFalse(requested.isEmpty());
        ZoweYamlRuntimeEnvironmentAllowlist allowlist = ZoweYamlRuntimeEnvironmentAllowlist.get();
        for (String name : requested) {
            assertTrue(allowlist.javaNames().contains(name), "Unexpected environment read: " + name);
        }
        assertTrue(requested.contains("ZWE_haInstance_hostname"));
        assertTrue(requested.contains("ZWE_DISCOVERY_SERVICES_LIST"));
        assertTrue(requested.contains("ZWE_ALLOWED_DOMAINS"));
        assertTrue(requested.contains("ZWE_STATIC_DEFINITIONS_DIR"));
    }

}
