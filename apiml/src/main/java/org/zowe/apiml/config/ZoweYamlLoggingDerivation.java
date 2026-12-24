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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spring profiles, per-logger levels, logging.config and log-to-file derivations.
 *
 * <p>Reference lines: {@code scripts/apiml-common-scripts.sh:50-56},
 * {@code apiml-package/src/main/resources/bin/start.sh:283-285,357-417,529-530,650} and
 * {@code start.sh:375,379-398} at commit 861094c17.</p>
 */
final class ZoweYamlLoggingDerivation {

    static final List<String> DEBUG_FEATURES = List.of(
        "gateway", "discovery", "authentication", "caching", "catalog", "wiretap");
    private static final String DEBUG_PROFILE = "debug";

    private final ZoweYamlDerivationContext context;

    ZoweYamlLoggingDerivation(ZoweYamlDerivationContext context) {
        this.context = context;
    }

    Map<String, Object> derive() {
        Map<String, Object> properties = new LinkedHashMap<>();
        boolean logToFile = logToFile();
        boolean debugOnlyToFile = "true".equals(context.configs("logging_toFile_debugOnly"));
        if (debugOnlyToFile && !logToFile) {
            debugOnlyToFile = false;
        }
        properties.put("apiml.logging.toFile.enabled", String.valueOf(logToFile)); // start.sh:529
        properties.put("apiml.logging.toFile.debugOnly", String.valueOf(debugOnlyToFile)); // start.sh:530
        properties.putAll(loggerLevels()); // start.sh:405-412,492
        String loggingConfig = context.configs("logging_config");
        if (loggingConfig != null && !loggingConfig.isEmpty()) {
            properties.put("logging.config", loggingConfig); // start.sh:283-285,491
        }
        return properties;
    }

    private Map<String, Object> loggerLevels() {
        // start.sh:405-412: entries are comma (or whitespace) separated logger=level pairs.
        Map<String, Object> levels = new LinkedHashMap<>();
        String raw = context.configsList("logging_loggerLevels");
        if (raw == null || raw.isEmpty()) {
            return levels;
        }
        for (String entry : raw.split("[,\\s]+")) {
            int separator = entry.indexOf('=');
            if (separator <= 0 || separator == entry.length() - 1) {
                continue; // "Ignoring invalid logger level entry" in the launcher
            }
            levels.put("logging.level." + entry.substring(0, separator), entry.substring(separator + 1));
        }
        return levels;
    }

    boolean debugEnabled() {
        // start.sh:379
        return "true".equals(ZoweYamlDerivationContext.firstNonEmpty(
            context.configs(DEBUG_PROFILE), context.gateway(DEBUG_PROFILE), "false"));
    }

    List<String> enabledDebugFeatures() {
        // start.sh:383-389
        List<String> features = new ArrayList<>();
        if (debugEnabled()) {
            return features;
        }
        for (String feature : DEBUG_FEATURES) {
            if ("true".equals(context.configs("logging_debug_" + feature))) {
                features.add(feature);
            }
        }
        return features;
    }

    boolean logToFile() {
        // start.sh:362-398: enabled when logging.toFile.enabled or any debug logging is on
        return "true".equals(context.configs("logging_toFile_enabled"))
            || debugEnabled()
            || !enabledDebugFeatures().isEmpty();
    }

    String profiles() {
        // start.sh:174-177,358-360,375,379-398,420-430
        String profiles = ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("spring_profiles_active"),
            context.gateway("spring_profiles_active"),
            "");
        if (context.zos()) {
            profiles = addProfile(profiles, "zos"); // start.sh:174-177
        }
        profiles = addProfile(profiles, ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("logging_level"),
            context.gateway("logging_level"),
            "info"));
        if (debugEnabled()) {
            profiles = addProfile(profiles, DEBUG_PROFILE);
        } else {
            List<String> features = enabledDebugFeatures();
            if (!features.isEmpty()) {
                profiles = addProfile(profiles, "debug-common");
                for (String feature : features) {
                    profiles = addProfile(profiles, "debug-" + feature);
                }
            }
        }
        if (context.attlsServer()) {
            profiles = addProfile(profiles, "attlsServer");
        }
        if (context.attlsClient()) {
            profiles = addProfile(profiles, "attlsClient");
        }
        return profiles;
    }

    private static String addProfile(String current, String profile) {
        // apiml-common-scripts.sh:50-56
        if (current == null || current.isEmpty()) {
            return profile;
        }
        return current + "," + profile;
    }

}
