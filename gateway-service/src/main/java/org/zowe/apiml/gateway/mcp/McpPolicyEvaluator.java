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
 * Evaluation of the embedded policy engine (decision G5 of #5108). The evaluation is pure: it
 * performs no I/O, reads no clock and keeps no state, so it may run on the request path, and it is
 * behind this interface so that another engine (for example OPA or Cedar, see Q23) can replace the
 * built-in rules later.
 */
public interface McpPolicyEvaluator {

    /**
     * Evaluates the policy for one MCP request.
     *
     * @param serviceId         ID of the service the request targets
     * @param method            MCP method of the request, for example {@code tools/call}
     * @param target            name of the tool or of the other target of the request
     * @param userId            user ID of the request, {@code null} when there is none
     * @param agentId           agent ID of the request, {@code null} when there is none
     * @param argumentsOrParams arguments of a {@code tools/call} or params of another method,
     *                          {@code null} treated as an empty object
     * @return effect the policy decided and the ID of the rule that decided it
     */
    McpPolicyDecision evaluate(String serviceId, String method, String target, String userId, String agentId,
                               JsonNode argumentsOrParams);

}
