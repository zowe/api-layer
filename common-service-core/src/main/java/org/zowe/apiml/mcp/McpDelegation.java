/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.mcp;

import java.util.List;

/**
 * Shared constants of the MCP delegation token (RFC 8693 section 4.1) of #5108.
 * <p>
 * When {@value #PROPERTY_ACTOR_CLAIM} is on, the Zowe JWT minted for a call on an MCP route
 * carries the actor claim {@code "act": {"sub": "<agentId>"}} next to the {@code sub} claim of the
 * mapped z/OS user. The agent identity is always taken from the validated credential (the OAuth
 * client of the access token, or the actor claim of a delegation token that is passed through),
 * never from the request, so a caller cannot choose the value of the claim.
 */
public final class McpDelegation {

    /**
     * Name of the configuration property switching the actor claim on.
     */
    public static final String PROPERTY_ACTOR_CLAIM = "apiml.mcp.delegation.actorClaim";

    /**
     * Internal header telling ZAAS that the request is an MCP call whose Zowe JWT carries the
     * actor claim. The Gateway adds it only on the Gateway to ZAAS scheme call of an MCP route
     * (or of a generated tool of the aggregated endpoint); ZAAS accepts it only over the
     * client-certificate channel, i.e. on the call authenticated by the Gateway certificate.
     */
    public static final String ROUTE_HEADER = "X-Zowe-Mcp-Route";

    /**
     * Value of {@link #ROUTE_HEADER} marking the request as an MCP call.
     */
    public static final String ROUTE_HEADER_VALUE = "true";

    /**
     * Name of the claim carrying the actor (RFC 8693 section 4.1).
     */
    public static final String ACT_CLAIM = "act";

    /**
     * Name of the claim identifying the actor inside {@link #ACT_CLAIM}.
     */
    public static final String ACT_SUB_CLAIM = "sub";

    /**
     * Path of the actor identity inside the token claims, for the claim reader supporting
     * nested objects.
     */
    public static final List<String> ACT_SUB_PATH = List.of(ACT_CLAIM, ACT_SUB_CLAIM);

    private McpDelegation() {
        throw new IllegalStateException("Utility class");
    }

}
