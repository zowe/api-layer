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

import java.util.Objects;

/**
 * Outcome of the evaluation of the embedded policy engine (decision G5 of #5108): the effect the
 * policy decided and the ID of the rule that decided it, or {@code null} when the default effect
 * of the policy decided.
 *
 * @param effect effect of the decision
 * @param ruleId ID of the matched rule, {@code null} when no rule matched
 */
public record McpPolicyDecision(McpPolicyEffect effect, String ruleId) {

    /**
     * The default decision of an allow-by-default policy when no rule matched.
     */
    public static final McpPolicyDecision ALLOW_BY_DEFAULT = new McpPolicyDecision(McpPolicyEffect.ALLOW, null);

    /**
     * The default decision of a deny-by-default policy when no rule matched, and the decision of
     * every call when the policy engine fails closed.
     */
    public static final McpPolicyDecision DENY_BY_DEFAULT = new McpPolicyDecision(McpPolicyEffect.DENY, null);

    public McpPolicyDecision {
        Objects.requireNonNull(effect, "effect");
    }

    /**
     * @return {@code true} when the decision denies the request
     */
    public boolean isDeny() {
        return effect == McpPolicyEffect.DENY;
    }

}
