/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.zosmock;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Audit records issued through the mocked {@code R_auditx} service. On a real system they become SMF type 83
 * records; here they are kept in memory and, when the scenario names a file, appended to it as JSON lines
 * so that a test running outside the process can read them.
 */
public final class AuditLog {

    private final Scenario scenario;
    private final List<Map<String, Object>> records = Collections.synchronizedList(new ArrayList<>());

    AuditLog(Scenario scenario) {
        this.scenario = scenario;
    }

    /**
     * @return the failure the scenario injects into every request, or {@code null}
     */
    public Scenario.ReturnCodes failure() {
        return scenario.auditFailure();
    }

    public void add(Map<String, Object> auditRecord) {
        Map<String, Object> copy = Collections.unmodifiableMap(new LinkedHashMap<>(auditRecord));
        records.add(copy);
        if (scenario.auditFile() != null) {
            try {
                Files.writeString(Path.of(scenario.auditFile()), toJson(copy) + System.lineSeparator(),
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                throw new UncheckedIOException("Cannot write the audit record to " + scenario.auditFile(), e);
            }
        }
    }

    public List<Map<String, Object>> records() {
        synchronized (records) {
            return List.copyOf(records);
        }
    }

    static String toJson(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof Number || value instanceof Boolean) {
            return value.toString();
        }
        if (value instanceof Map<?, ?> map) {
            StringBuilder json = new StringBuilder("{");
            map.forEach((key, item) -> {
                if (json.length() > 1) {
                    json.append(',');
                }
                json.append(toJson(String.valueOf(key))).append(':').append(toJson(item));
            });
            return json.append('}').toString();
        }
        if (value instanceof Iterable<?> items) {
            StringBuilder json = new StringBuilder("[");
            for (Object item : items) {
                if (json.length() > 1) {
                    json.append(',');
                }
                json.append(toJson(item));
            }
            return json.append(']').toString();
        }
        StringBuilder json = new StringBuilder("\"");
        for (char c : value.toString().toCharArray()) {
            switch (c) {
                case '"' -> json.append("\\\"");
                case '\\' -> json.append("\\\\");
                case '\n' -> json.append("\\n");
                case '\r' -> json.append("\\r");
                case '\t' -> json.append("\\t");
                default -> {
                    if (c < 0x20) {
                        json.append(String.format("\\u%04x", (int) c));
                    } else {
                        json.append(c);
                    }
                }
            }
        }
        return json.append('"').toString();
    }

}
