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

/**
 * Evaluator of the fail-closed state of the embedded policy engine (decision G5 of #5108): when
 * the policy is switched on but its file cannot be read or is not valid, every evaluated call is
 * denied with no rule ID (the default of a deny-by-default policy) until the Gateway is restarted
 * with a valid file.
 */
public final class McpDenyAllPolicyEvaluator implements McpPolicyEvaluator {

    @Override
    public McpPolicyDecision evaluate(String serviceId, String method, String target, String userId, String agentId,
                                      JsonNode argumentsOrParams) {
        return McpPolicyDecision.DENY_BY_DEFAULT;
    }

}
