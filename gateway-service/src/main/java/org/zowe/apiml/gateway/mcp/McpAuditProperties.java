/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.mcp;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

/**
 * Configuration of the audit logging of the arguments of MCP tool calls (decision G3 of #5108):
 * whether the Gateway writes the audit line ({@code apiml.mcp.audit.arguments.enabled}), which
 * argument keys are masked ({@code apiml.mcp.audit.arguments.redactKeys}), the longest value kept
 * ({@code apiml.mcp.audit.arguments.maxValueLength}) and the cap of the whole arguments JSON
 * ({@code apiml.mcp.audit.arguments.maxLength}).
 * <p>
 * A blank list of redacted keys and a non-positive cap fall back to the documented defaults, so a
 * misconfiguration never switches the redaction off.
 */
@Component
public class McpAuditProperties {

    /**
     * Default of {@code apiml.mcp.audit.arguments.enabled}: the audit line is off.
     */
    public static final boolean DEFAULT_ENABLED = false;

    /**
     * Default of {@code apiml.mcp.audit.arguments.redactKeys}: the comma separated argument keys
     * whose values are always masked. Matching ignores case, {@code -} and {@code _}.
     */
    public static final String DEFAULT_REDACT_KEYS = "password,passwd,pwd,secret,token,apikey,authorization,cookie,"
        + "credential,credentials,passphrase,pin,privatekey,clientsecret";

    /**
     * Default of {@code apiml.mcp.audit.arguments.maxValueLength}: the longest string value kept
     * in the audit line.
     */
    public static final int DEFAULT_MAX_VALUE_LENGTH = 256;

    /**
     * Default of {@code apiml.mcp.audit.arguments.maxLength}: the cap of the redacted arguments
     * JSON of one audit line.
     */
    public static final int DEFAULT_MAX_LENGTH = 4096;

    private final boolean enabled;
    private final List<String> redactKeys;
    private final int maxValueLength;
    private final int maxLength;

    public McpAuditProperties(
        @Value("${apiml.mcp.audit.arguments.enabled:false}") boolean enabled,
        @Value("${apiml.mcp.audit.arguments.redactKeys:" + DEFAULT_REDACT_KEYS + "}") String redactKeys,
        @Value("${apiml.mcp.audit.arguments.maxValueLength:256}") int maxValueLength,
        @Value("${apiml.mcp.audit.arguments.maxLength:4096}") int maxLength
    ) {
        this.enabled = enabled;
        this.redactKeys = parseKeys(redactKeys);
        this.maxValueLength = positiveOrDefault(maxValueLength, DEFAULT_MAX_VALUE_LENGTH);
        this.maxLength = positiveOrDefault(maxLength, DEFAULT_MAX_LENGTH);
    }

    /**
     * @return configuration carrying every documented default
     */
    public static McpAuditProperties defaults() {
        return new McpAuditProperties(DEFAULT_ENABLED, DEFAULT_REDACT_KEYS, DEFAULT_MAX_VALUE_LENGTH,
            DEFAULT_MAX_LENGTH);
    }

    private static List<String> parseKeys(String redactKeys) {
        List<String> keys = Arrays.stream(((redactKeys == null) ? "" : redactKeys).split(","))
            .map(String::trim)
            .filter(key -> !key.isEmpty())
            .toList();
        return keys.isEmpty() ? parseKeys(DEFAULT_REDACT_KEYS) : keys;
    }

    private static int positiveOrDefault(int value, int defaultValue) {
        return (value > 0) ? value : defaultValue;
    }

    /**
     * @return {@code true} when the Gateway writes the audit line of every MCP {@code tools/call}
     *     that reached a decision
     */
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * @return argument keys whose values are masked in the audit line, as configured
     */
    public List<String> getRedactKeys() {
        return redactKeys;
    }

    /**
     * @return longest string value of an argument kept in the audit line
     */
    public int getMaxValueLength() {
        return maxValueLength;
    }

    /**
     * @return cap of the redacted arguments JSON of one audit line
     */
    public int getMaxLength() {
        return maxLength;
    }

}
