/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.zaas.security.service.schema.source;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.zowe.apiml.mcp.McpDelegation;
import org.zowe.apiml.security.common.util.JwtUtils;

import java.util.Optional;

/**
 * Resolves the agent identity of a validated authentication source.
 * <p>
 * It is the OAuth client of a validated OIDC access token ({@code client_id}, else {@code azp},
 * see {@link OidcAgentIdentity}), or, for a validated Zowe JWT, the {@code act.sub} claim of a
 * delegation token (RFC 8693 section 4.1) so that an MCP server calling further APIs through
 * API ML with the delegation token keeps the agent on behalf of user chain. Any other
 * authentication source has no agent identity.
 * <p>
 * The claim is read only from a source that was already validated; the value never comes from
 * the request.
 */
@Slf4j
public final class AgentIdentity {

    private AgentIdentity() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * @param authSource authentication source validated by ZAAS, may be {@code null}
     * @return the agent identity of the validated credential: the OAuth client of a validated
     *     OIDC access token, or the actor of a validated Zowe JWT carrying {@code act.sub}; empty
     *     for any other source or when the credential carries no agent identity
     */
    public static Optional<String> from(AuthSource authSource) {
        if (authSource instanceof OIDCAuthSource) {
            return OidcAgentIdentity.from(authSource);
        }
        if (authSource instanceof JwtAuthSource jwtAuthSource) {
            return fromDelegationClaim(jwtAuthSource.getRawSource());
        }
        return Optional.empty();
    }

    private static Optional<String> fromDelegationClaim(String token) {
        if (StringUtils.isBlank(token)) {
            return Optional.empty();
        }

        try {
            return JwtUtils.getFieldValuesFromToken(token, McpDelegation.ACT_SUB_PATH).stream()
                .filter(StringUtils::isNotBlank)
                .findFirst();
        } catch (RuntimeException e) {
            // the claim is optional, a token without it (or with an unexpected shape) has no actor
            log.debug("Cannot read the actor claim from the validated Zowe JWT: {}", e.getMessage());
            return Optional.empty();
        }
    }

}
