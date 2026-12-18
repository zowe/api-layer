/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.zaas.zaas;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.zowe.apiml.mcp.McpDelegation;

/**
 * Configuration of the MCP delegation token (decision G4 of #5108): whether the Zowe JWT minted
 * for an MCP call carries the actor claim {@code "act": {"sub": "<agentId>"}}
 * ({@code apiml.mcp.delegation.actorClaim}). ZAAS adds the claim only when the switch is on, the
 * call is marked by the Gateway as an MCP call and the agent identity of the validated credential
 * is known.
 * <p>
 * The Gateway reads the same property in its own class of the same simple name; an explicit bean
 * name keeps the two beans apart in the modulith deployment, where both packages are
 * component-scanned.
 */
@Component("zaasMcpDelegationProperties")
public class McpDelegationProperties {

    /**
     * Default of {@code apiml.mcp.delegation.actorClaim}: the actor claim is off.
     */
    public static final boolean DEFAULT_ACTOR_CLAIM = false;

    private final boolean actorClaim;

    public McpDelegationProperties(@Value("${" + McpDelegation.PROPERTY_ACTOR_CLAIM + ":false}") boolean actorClaim) {
        this.actorClaim = actorClaim;
    }

    /**
     * @return configuration carrying the documented default
     */
    public static McpDelegationProperties defaults() {
        return new McpDelegationProperties(DEFAULT_ACTOR_CLAIM);
    }

    /**
     * @return {@code true} when the Zowe JWT minted for a marked MCP call carries the actor claim
     */
    public boolean isActorClaim() {
        return actorClaim;
    }

}
