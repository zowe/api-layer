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

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ZoweYamlCachingDerivationTest {

    private static ZoweYamlDerivationContext context(String yaml, Map<String, String> env) {
        return ZoweYamlDerivationTestSupport.context(yaml, env);
    }

    @Test
    void givenNoStorageConfig_whenDerived_thenReferenceDefaultsAreUsed() {
        Map<String, Object> properties = ZoweYamlDerivationTestSupport.derive("""
            zowe:
              externalDomains:
                - localhost
            """, Map.of());

        assertEquals("", properties.get("caching.storage.infinispan.initialHosts"));
        assertEquals("false", properties.get("caching.storage.infinispan.standalone"));
        assertEquals("infinispan", properties.get("caching.storage.mode"));
        assertEquals("66", properties.get("caching.storage.maxQueryKeys"));
        assertEquals("360", properties.get("caching.storage.infinispan.distributedSyncTimeoutSecs"));
        assertEquals("256", properties.get("caching.storage.infinispan.numSegments"));
        assertEquals("100000", properties.get("caching.storage.infinispan.revocationStore.maxCount"));
        assertEquals("50000", properties.get("caching.storage.infinispan.revocationStore.sizeWarningThreshold"));
    }

    @Test
    void givenNoStorageConfig_whenSystemPropertiesDerived_thenJGroupsDefaultsUseTheHostname() {
        Map<String, String> systemProperties = new ZoweYamlCachingDerivation(
            context("zowe:\n  externalDomains:\n    - localhost\n", Map.of("ZWE_haInstance_hostname", "myhost")))
            .systemProperties();

        assertEquals("false", systemProperties.get("org.infinispan.threads.virtual"));
        assertEquals("false", systemProperties.get("jgroups.thread.virtual"));
        assertEquals("myhost", systemProperties.get("jgroups.bind.address"));
        assertEquals("7600", systemProperties.get("jgroups.bind.port"));
        assertEquals("7601", systemProperties.get("jgroups.keyExchange.port"));
        assertEquals("5000", systemProperties.get("jgroups.keyExchange.socketTimeout"));
        assertEquals("false", systemProperties.get("jgroups.tcp.diag.enabled"));
    }

    @Test
    void givenPrecedenceLevels_whenDerived_thenComponentsApimlWinsOverDeprecatedPathAndCachingService() {
        Map<String, Object> properties = ZoweYamlDerivationTestSupport.derive("""
            components:
              apiml:
                apiml:
                  storage:
                    mode: infinispan
                    maxQueryKeys: 77
                    infinispan:
                      useVirtualThreads: true
                      jgroups:
                        host: 10.1.2.3
                        port: 7602
                storage:
                  mode: legacy-mode
                  infinispan:
                    standalone: true
                    distributedSyncTimeoutSecs: 120
              caching-service:
                storage:
                  maxQueryKeys: 55
                  infinispan:
                    standalone: false
                    numSegments: 128
                    revocationStore:
                      sizeWarningThreshold: 4000
            """, Map.of());

        assertEquals("infinispan", properties.get("caching.storage.mode"));
        assertEquals("77", properties.get("caching.storage.maxQueryKeys"));
        assertEquals("true", properties.get("caching.storage.infinispan.standalone"));
        assertEquals("120", properties.get("caching.storage.infinispan.distributedSyncTimeoutSecs"));
        assertEquals("128", properties.get("caching.storage.infinispan.numSegments"));
        assertEquals("4000", properties.get("caching.storage.infinispan.revocationStore.sizeWarningThreshold"));
        assertEquals("100000", properties.get("caching.storage.infinispan.revocationStore.maxCount"));
    }

    @Test
    void givenStorageJGroupsConfig_whenSystemPropertiesDerived_thenValuesFollowReferencePrecedence() {
        Map<String, String> systemProperties = new ZoweYamlCachingDerivation(context("""
            zowe:
              externalDomains:
                - localhost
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
              caching-service:
                storage:
                  infinispan:
                    jgroups:
                      host: 10.9.9.9
                      port: 7999
            """, Map.of("ZWE_haInstance_hostname", "myhost"))).systemProperties();

        assertEquals("true", systemProperties.get("org.infinispan.threads.virtual"));
        assertEquals("true", systemProperties.get("jgroups.thread.virtual"));
        assertEquals("10.1.2.3", systemProperties.get("jgroups.bind.address"));
        assertEquals("7602", systemProperties.get("jgroups.bind.port"));
        assertEquals("7603", systemProperties.get("jgroups.keyExchange.port"));
        assertEquals("6000", systemProperties.get("jgroups.keyExchange.socketTimeout"));
        assertEquals("true", systemProperties.get("jgroups.tcp.diag.enabled"));
    }

    @Test
    void givenOnlyCachingServiceLegacyStorage_whenSystemPropertiesDerived_thenLegacyValuesSupplyJGroups() {
        Map<String, String> systemProperties = new ZoweYamlCachingDerivation(context("""
            components:
              caching-service:
                storage:
                  infinispan:
                    useVirtualThreads: true
                    jgroups:
                      host: 10.9.9.9
                      port: 7999
                      keyExchange:
                        port: 7998
                        socketTimeout: 7000
                      tcp:
                        diag:
                          enabled: true
            """, Map.of("ZWE_haInstance_hostname", "myhost"))).systemProperties();

        assertEquals("true", systemProperties.get("org.infinispan.threads.virtual"));
        assertEquals("true", systemProperties.get("jgroups.thread.virtual"));
        assertEquals("10.9.9.9", systemProperties.get("jgroups.bind.address"));
        assertEquals("7999", systemProperties.get("jgroups.bind.port"));
        assertEquals("7998", systemProperties.get("jgroups.keyExchange.port"));
        assertEquals("7000", systemProperties.get("jgroups.keyExchange.socketTimeout"));
        assertEquals("true", systemProperties.get("jgroups.tcp.diag.enabled"));
    }

    @Test
    void givenDeprecatedPathFallbackForStandalone_whenDerived_thenItSuppliesTheValue() {
        Map<String, Object> properties = ZoweYamlDerivationTestSupport.derive("""
            components:
              apiml:
                storage:
                  infinispan:
                    standalone: true
            """, Map.of());

        assertEquals("true", properties.get("caching.storage.infinispan.standalone"));
    }

}
