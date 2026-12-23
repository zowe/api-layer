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

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Caching service storage and JGroups derivations from the reference launcher.
 *
 * <p>Reference lines: {@code apiml-package/src/main/resources/bin/start.sh:449-453,603-610,
 * 619-623} at commit 861094c17. Precedence: {@code components.apiml.apiml.storage.*},
 * then the deprecated pre-schema path {@code components.apiml.storage.*}, then the legacy
 * {@code components.caching-service.storage.*} namespace, then the default.</p>
 */
final class ZoweYamlCachingDerivation {

    private static final String DEFAULT_FALSE = "false";

    private final ZoweYamlDerivationContext context;

    ZoweYamlCachingDerivation(ZoweYamlDerivationContext context) {
        this.context = context;
    }

    Map<String, Object> derive() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("caching.storage.infinispan.initialHosts", storageOrDefault(
            "infinispan_initialHosts", "")); // start.sh:603
        properties.put("caching.storage.infinispan.standalone", storageOrDefault(
            "infinispan_standalone", DEFAULT_FALSE)); // start.sh:604
        properties.put("caching.storage.mode", storageOrDefault("mode", "infinispan")); // start.sh:605
        properties.put("caching.storage.maxQueryKeys", storageOrDefault("maxQueryKeys", "66")); // start.sh:606
        properties.put("caching.storage.infinispan.distributedSyncTimeoutSecs", storageOrDefault(
            "infinispan_distributedSyncTimeoutSecs", "360")); // start.sh:607
        properties.put("caching.storage.infinispan.numSegments", storageOrDefault(
            "infinispan_numSegments", "256")); // start.sh:608
        properties.put("caching.storage.infinispan.revocationStore.maxCount", storageOrDefault(
            "infinispan_revocationStore_maxCount", "100000")); // start.sh:609
        properties.put("caching.storage.infinispan.revocationStore.sizeWarningThreshold", storageOrDefault(
            "infinispan_revocationStore_sizeWarningThreshold", "50000")); // start.sh:610
        return properties;
    }

    /**
     * JVM system properties whose values come from the merged file (design Q7); they are
     * applied through {@link ZoweYamlJvmSystemProperties} only when classified {@code java}.
     */
    Map<String, String> systemProperties() {
        Map<String, String> properties = new LinkedHashMap<>();
        String virtualThreads = storageOrDefault("infinispan_useVirtualThreads", DEFAULT_FALSE); // start.sh:449-453
        properties.put("org.infinispan.threads.virtual", virtualThreads);
        properties.put("jgroups.thread.virtual", virtualThreads);
        properties.put("jgroups.bind.address", ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_storage_infinispan_jgroups_host"),
            context.configs("storage_infinispan_jgroups_host"),
            context.cachingService("storage_infinispan_jgroups_host"),
            context.hostname())); // start.sh:619
        properties.put("jgroups.bind.port", storageOrDefault("infinispan_jgroups_port", "7600")); // start.sh:620
        properties.put("jgroups.keyExchange.port", storageOrDefault(
            "infinispan_jgroups_keyExchange_port", "7601")); // start.sh:621
        properties.put("jgroups.keyExchange.socketTimeout", storageOrDefault(
            "infinispan_jgroups_keyExchange_socketTimeout", "5000")); // start.sh:622
        properties.put("jgroups.tcp.diag.enabled", storageOrDefault(
            "infinispan_jgroups_tcp_diag_enabled", DEFAULT_FALSE)); // start.sh:623
        return properties;
    }

    private String storageOrDefault(String suffix, String defaultValue) {
        String value = ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_storage_" + suffix),
            context.configs("storage_" + suffix),
            context.cachingService("storage_" + suffix));
        return value == null ? defaultValue : value;
    }

}
