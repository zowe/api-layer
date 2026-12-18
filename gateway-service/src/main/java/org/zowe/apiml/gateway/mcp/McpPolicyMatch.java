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

/**
 * Match of a policy rule on the fields of an MCP request (decision G5 of #5108): the service, the
 * tool (the target of the call), the method, the user and the agent.
 * <p>
 * Every field is a case-insensitive glob ({@value McpPolicyGlob}) and an omitted field matches any
 * value; an absent value (no user id, no agent id, no tool) never matches a glob, so only an
 * omitted field or {@value #NO_AGENT} for the agent matches a call without the value.
 *
 * @param service glob of the service ID, {@code null} for any
 * @param tool    glob of the tool name (target of the call), {@code null} for any
 * @param method  glob of the MCP method, for example {@code tools/call}, {@code null} for any
 * @param user    glob of the user ID, {@code null} for any
 * @param agent   glob of the agent ID, {@value #NO_AGENT} for calls without an agent ID,
 *                {@code null} for any
 */
public record McpPolicyMatch(String service, String tool, String method, String user, String agent) {

    /**
     * Match of every call.
     */
    public static final McpPolicyMatch ANY = new McpPolicyMatch(null, null, null, null, null);

    /**
     * Value of the agent glob matching calls without an agent ID.
     */
    public static final String NO_AGENT = "-";

    /**
     * @param serviceId ID of the service the call targets
     * @param method    MCP method of the call, for example {@code tools/call}
     * @param target    name of the tool or of the other target of the call
     * @param userId    user ID of the call, {@code null} when there is none
     * @param agentId   agent ID of the call, {@code null} when there is none
     * @return {@code true} when every field of the match holds
     */
    public boolean matches(String serviceId, String method, String target, String userId, String agentId) {
        return matchesGlob(service, serviceId)
            && matchesGlob(tool, target)
            && matchesGlob(this.method, method)
            && matchesGlob(user, userId)
            && matchesAgent(agentId);
    }

    private static boolean matchesGlob(String pattern, String value) {
        if (pattern == null) {
            return true;
        }
        if ((value == null) || value.isEmpty()) {
            return false;
        }
        return McpPolicyGlob.matches(pattern, value);
    }

    private boolean matchesAgent(String agentId) {
        if (agent == null) {
            return true;
        }
        if (NO_AGENT.equals(agent)) {
            return (agentId == null) || agentId.isEmpty();
        }
        return (agentId != null) && !agentId.isEmpty() && McpPolicyGlob.matches(agent, agentId);
    }

}
