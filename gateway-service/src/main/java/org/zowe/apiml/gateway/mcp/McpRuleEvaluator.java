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

import java.util.Objects;

/**
 * Evaluator of the rules of a loaded policy (decision G5 of #5108): the rules are evaluated in
 * the order of the policy and the first one that matches (its {@code match} holds and every
 * {@code when} condition holds) decides the effect. When no rule matches, the default effect of
 * the policy decides with no rule ID. Pure: no I/O and no mutable state.
 */
public final class McpRuleEvaluator implements McpPolicyEvaluator {

    private final McpPolicy policy;

    /**
     * @param policy loaded policy whose rules are evaluated
     */
    public McpRuleEvaluator(McpPolicy policy) {
        this.policy = Objects.requireNonNull(policy, "policy");
    }

    @Override
    public McpPolicyDecision evaluate(String serviceId, String method, String target, String userId, String agentId,
                                      JsonNode argumentsOrParams) {
        for (McpPolicyRule rule : policy.rules()) {
            if (rule.matches(serviceId, method, target, userId, agentId, argumentsOrParams)) {
                return new McpPolicyDecision(rule.effect(), rule.id());
            }
        }
        return new McpPolicyDecision(policy.defaultEffect(), null);
    }

    /**
     * @return policy whose rules this evaluator evaluates
     */
    public McpPolicy getPolicy() {
        return policy;
    }

}
