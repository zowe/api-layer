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

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Checked-in allowlist of runtime environment values the Java loader may read (design Q8).
 *
 * <p>zwe computes a few values at runtime instead of putting them in the merged zowe.yaml
 * (zowe-install-packaging {@code bin/libs/configmgr.ts}). Those variables, plus the merged
 * file path contract and the JVM-level values kept by the thin launcher, are listed in
 * {@code org/zowe/apiml/config/zowe-yaml-runtime-env-allowlist.txt} with a reason each.
 * {@link ZoweYamlDerivationContext#env(String)} refuses any other variable.</p>
 */
final class ZoweYamlRuntimeEnvironmentAllowlist {

    static final String RESOURCE = "org/zowe/apiml/config/zowe-yaml-runtime-env-allowlist.txt";

    private static final ZoweYamlRuntimeEnvironmentAllowlist DEFAULT = load();

    private final Map<String, String> reasons = new LinkedHashMap<>();
    private final Set<String> javaNames = new LinkedHashSet<>();
    private final Set<String> launcherNames = new LinkedHashSet<>();

    private ZoweYamlRuntimeEnvironmentAllowlist() {
    }

    static ZoweYamlRuntimeEnvironmentAllowlist get() {
        return DEFAULT;
    }

    static ZoweYamlRuntimeEnvironmentAllowlist load() {
        ZoweYamlRuntimeEnvironmentAllowlist allowlist = new ZoweYamlRuntimeEnvironmentAllowlist();
        for (String raw : ZoweYamlCheckedInFiles.lines(RESOURCE)) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String[] parts = line.split("\\|", 3);
            if (parts.length != 3 || parts[0].isBlank() || parts[2].isBlank()) {
                throw new IllegalStateException("Invalid allowlist entry in " + RESOURCE
                    + " (expected <variable>|<java|launcher>|<reason>): " + line);
            }
            String name = parts[0].trim();
            String reader = parts[1].trim();
            if (!"java".equals(reader) && !"launcher".equals(reader)) {
                throw new IllegalStateException("Invalid reader in " + RESOURCE + ": " + reader);
            }
            if (allowlist.reasons.put(name, parts[2].trim()) != null) {
                throw new IllegalStateException("Duplicate allowlist entry in " + RESOURCE + ": " + name);
            }
            if ("java".equals(reader)) {
                allowlist.javaNames.add(name);
            } else {
                allowlist.launcherNames.add(name);
            }
        }
        if (allowlist.reasons.isEmpty()) {
            throw new IllegalStateException("Empty environment allowlist " + RESOURCE);
        }
        return allowlist;
    }

    boolean isAllowed(String name) {
        return reasons.containsKey(name);
    }

    Set<String> names() {
        return Collections.unmodifiableSet(reasons.keySet());
    }

    Set<String> javaNames() {
        return Collections.unmodifiableSet(javaNames);
    }

    Set<String> launcherNames() {
        return Collections.unmodifiableSet(launcherNames);
    }

    String reason(String name) {
        return reasons.get(name);
    }

}
