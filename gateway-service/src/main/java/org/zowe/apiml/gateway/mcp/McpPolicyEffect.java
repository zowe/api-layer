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

import java.util.Locale;

/**
 * Effect of a matched policy rule, or of the default of a policy (decision G5 of #5108). The
 * labels ({@code allow}, {@code deny}) are the values used in the policy file.
 */
public enum McpPolicyEffect {

    /**
     * The request is allowed by the policy.
     */
    ALLOW("allow"),

    /**
     * The request is denied by the policy.
     */
    DENY("deny");

    private final String label;

    McpPolicyEffect(String label) {
        this.label = label;
    }

    /**
     * @return label of the effect as written in the policy file
     */
    public String label() {
        return label;
    }

    /**
     * Parses the label of an effect, ignoring case and surrounding whitespace.
     *
     * @param value label of the effect, for example {@code deny}
     * @return the effect, {@code null} when the label is not a known effect
     */
    public static McpPolicyEffect parse(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        for (McpPolicyEffect effect : values()) {
            if (effect.label.equals(normalized)) {
                return effect;
            }
        }
        return null;
    }

}
