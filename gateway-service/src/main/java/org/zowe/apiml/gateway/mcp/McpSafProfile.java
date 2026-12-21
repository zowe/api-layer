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

import org.apache.commons.lang3.StringUtils;

import java.util.Locale;
import java.util.Optional;

/**
 * Builds the SAF profile name of an MCP authorization target:
 * {@code <resourceNamePrefix>MCP.<SERVICEID>.<TOOL>} for a tool,
 * {@code <resourceNamePrefix>MCP.<SERVICEID>.RESOURCE.<URI>} for a resource and
 * {@code <resourceNamePrefix>MCP.<SERVICEID>.PROMPT.<NAME>} for a prompt.
 * <p>
 * The service ID and the target name are upper-cased and every character outside
 * {@code [A-Z0-9@#$_-]} is replaced by {@code _}, so that any name maps onto a valid SAF
 * profile name. A tool whose name equals {@code RESOURCE} or {@code PROMPT} maps onto the
 * segment name; it is not special-cased. A profile longer than {@value #MAX_LENGTH}
 * characters is not built (the request is denied).
 */
public final class McpSafProfile {

    /**
     * Largest SAF profile name the Gateway builds, in characters.
     */
    public static final int MAX_LENGTH = 246;

    private static final String MCP_SEGMENT = "MCP";

    private McpSafProfile() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * Builds the SAF profile name of an authorization target.
     *
     * @param prefix    configured resource name prefix (for example {@code APIML.})
     * @param serviceId ID of the MCP-enabled service
     * @param kind      kind of the target
     * @param name      tool name, resource URI or prompt name
     * @return the profile name, empty when the target is incomplete or the profile would be
     *     longer than {@value #MAX_LENGTH} characters
     */
    public static Optional<String> name(String prefix, String serviceId, Kind kind, String name) {
        if ((kind == null) || StringUtils.isBlank(serviceId) || StringUtils.isBlank(name)) {
            return Optional.empty();
        }

        StringBuilder profile = new StringBuilder()
            .append(StringUtils.defaultString(prefix))
            .append(MCP_SEGMENT).append('.')
            .append(sanitize(serviceId)).append('.')
            .append(kind.segmentPrefix())
            .append(sanitize(name));
        if (profile.length() > MAX_LENGTH) {
            return Optional.empty();
        }
        return Optional.of(profile.toString());
    }

    /**
     * @param value part of the profile name
     * @return the value upper-cased in {@link Locale#ROOT} with every character outside
     *     {@code [A-Z0-9@#$_-]} replaced by {@code _}
     */
    static String sanitize(String value) {
        String upperCase = value.toUpperCase(Locale.ROOT);
        StringBuilder sanitized = new StringBuilder(upperCase.length());
        for (int i = 0; i < upperCase.length(); i++) {
            char character = upperCase.charAt(i);
            boolean allowed = ((character >= 'A') && (character <= 'Z'))
                || ((character >= '0') && (character <= '9'))
                || (character == '@') || (character == '#') || (character == '$')
                || (character == '_') || (character == '-');
            sanitized.append(allowed ? character : '_');
        }
        return sanitized.toString();
    }

    /**
     * Kind of an authorization target. The tool profile has no kind segment (its profile is
     * {@code <prefix>MCP.<SERVICEID>.<TOOL>}); resources and prompts carry their kind as a
     * segment of the profile name.
     */
    public enum Kind {

        TOOL("", "tool"),
        RESOURCE("RESOURCE.", "resource"),
        PROMPT("PROMPT.", "prompt");

        private final String segmentPrefix;
        private final String label;

        Kind(String segmentPrefix, String label) {
            this.segmentPrefix = segmentPrefix;
            this.label = label;
        }

        String segmentPrefix() {
            return segmentPrefix;
        }

        /**
         * @return name of the kind in the denial message ({@code Access to <label> ...})
         */
        public String label() {
            return label;
        }

    }

}
