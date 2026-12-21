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

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

/**
 * One rule of the embedded policy engine (decision G5 of #5108): a unique ID, the effect to apply
 * when the rule matches, the match on the request fields and the conditions that must all hold on
 * the arguments (or params) of the call.
 *
 * @param id     unique ID of the rule, reported in the decision and the audit line
 * @param effect effect applied when the rule matches
 * @param match  match on the fields of the request, {@link McpPolicyMatch#ANY} when omitted
 * @param when   conditions that must all hold, empty when the rule is unconditional
 */
public record McpPolicyRule(String id, McpPolicyEffect effect, McpPolicyMatch match, List<McpPolicyCondition> when) {

    public McpPolicyRule {
        match = (match == null) ? McpPolicyMatch.ANY : match;
        when = (when == null) ? List.of() : List.copyOf(when);
    }

    /**
     * @return {@code true} when the rule has conditions on the arguments, so that it cannot be
     *     decided from the fields of the request alone
     */
    public boolean hasConditions() {
        return !when.isEmpty();
    }

    /**
     * Evaluates the rule for one call. Pure: no I/O and no state.
     *
     * @param serviceId         ID of the service the call targets
     * @param method            MCP method of the call, for example {@code tools/call}
     * @param target            name of the tool or of the other target of the call
     * @param userId            user ID of the call, {@code null} when there is none
     * @param agentId           agent ID of the call, {@code null} when there is none
     * @param argumentsOrParams arguments of a {@code tools/call} or params of another method
     * @return {@code true} when the match holds and every condition holds
     */
    public boolean matches(String serviceId, String method, String target, String userId, String agentId,
                           JsonNode argumentsOrParams) {
        if (!match.matches(serviceId, method, target, userId, agentId)) {
            return false;
        }
        for (McpPolicyCondition condition : when) {
            if (!condition.matches(argumentsOrParams)) {
                return false;
            }
        }
        return true;
    }

}
