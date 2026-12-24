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
import java.util.Map;

/**
 * Classification of the non-Spring JVM system properties the reference launcher passes
 * (design Q7 of #5168).
 *
 * <p>The file {@code org/zowe/apiml/config/jvm-system-properties.txt} lists every such
 * property with the reader evidence. Properties classified {@code java} are set by the
 * loader with {@link System#setProperty(String, String)} because their first read is
 * provably after the loader ran; {@code launcher} properties stay in the thin
 * {@code start.sh}. A property without a classification fails fast.</p>
 */
final class ZoweYamlJvmSystemProperties {

    static final String RESOURCE = "org/zowe/apiml/config/jvm-system-properties.txt";

    enum Target {
        JAVA,
        LAUNCHER
    }

    record Entry(String property, Target target, String evidence) {
    }

    private static final Map<String, Entry> ENTRIES = load();

    private ZoweYamlJvmSystemProperties() {
    }

    static Map<String, Entry> load() {
        Map<String, Entry> entries = new LinkedHashMap<>();
        for (String raw : ZoweYamlCheckedInFiles.lines(RESOURCE)) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String[] parts = line.split("\\|", 3);
            if (parts.length != 3 || parts[0].isBlank() || parts[2].isBlank()) {
                throw new IllegalStateException("Invalid JVM system property entry in " + RESOURCE
                    + " (expected <property>|<java|launcher>|<evidence>): " + line);
            }
            String property = parts[0].trim();
            Target target;
            if ("java".equals(parts[1].trim())) {
                target = Target.JAVA;
            } else if ("launcher".equals(parts[1].trim())) {
                target = Target.LAUNCHER;
            } else {
                throw new IllegalStateException("Invalid classification in " + RESOURCE + ": " + parts[1].trim());
            }
            Entry previous = entries.put(property, new Entry(property, target, parts[2].trim()));
            if (previous != null) {
                throw new IllegalStateException("Duplicate JVM system property entry in " + RESOURCE + ": " + property);
            }
        }
        if (entries.isEmpty()) {
            throw new IllegalStateException("Empty JVM system property classification " + RESOURCE);
        }
        return entries;
    }

    static Map<String, Entry> entries() {
        return Collections.unmodifiableMap(ENTRIES);
    }

    /**
     * Applies the system properties whose first read is provably after the loader.
     * Launch-classified properties stay in the launcher; an unclassified property is an error.
     */
    static void apply(Map<String, String> values) {
        for (Map.Entry<String, String> value : values.entrySet()) {
            Entry entry = ENTRIES.get(value.getKey());
            if (entry == null) {
                throw new IllegalStateException("Unclassified JVM system property " + value.getKey()
                    + "; add it to " + RESOURCE);
            }
            if (entry.target() == Target.JAVA) {
                System.setProperty(value.getKey(), value.getValue());
            }
        }
    }

}
