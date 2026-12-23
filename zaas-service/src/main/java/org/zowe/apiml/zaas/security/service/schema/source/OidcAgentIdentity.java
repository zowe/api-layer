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

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import org.zowe.apiml.mcp.McpFeatureProperties;
import org.zowe.apiml.security.common.util.JwtUtils;

import java.util.List;
import java.util.Optional;

/**
 * Resolves the agent identity of an authentication source: the OAuth client that the identity
 * provider authenticated, i.e. the {@code client_id} claim of the validated access token, or the
 * {@code azp} claim (authorized party) when {@code client_id} is not present (RFC 9068,
 * OpenID Connect Core).
 * <p>
 * The identity is read only from an OIDC access token that was already validated. Any other
 * authentication source (Zowe JWT, personal access token, client certificate, PassTicket) has no
 * agent identity.
 */
@Component
@EnableConfigurationProperties(McpFeatureProperties.class)
@RequiredArgsConstructor
@Slf4j
public final class OidcAgentIdentity {

    static final String CLAIM_CLIENT_ID = "client_id";
    static final String CLAIM_AUTHORIZED_PARTY = "azp";

    private final McpFeatureProperties features;

    /**
     * @param authSource authentication source validated by ZAAS, may be {@code null}
     * @return the OAuth client of the validated OIDC access token, empty for any other
     *     authentication source or when the token carries neither {@code client_id} nor {@code azp}
     */
    public Optional<String> from(AuthSource authSource) {
        if (!features.enabled() || !(authSource instanceof OIDCAuthSource oidcAuthSource)) {
            return Optional.empty();
        }

        String token = oidcAuthSource.getRawSource();
        if (StringUtils.isBlank(token)) {
            return Optional.empty();
        }

        return readClaim(token, CLAIM_CLIENT_ID)
            .or(() -> readClaim(token, CLAIM_AUTHORIZED_PARTY));
    }

    private static Optional<String> readClaim(String token, String claimName) {
        try {
            return JwtUtils.getFieldValuesFromToken(token, List.of(claimName)).stream()
                .filter(StringUtils::isNotBlank)
                .findFirst();
        } catch (RuntimeException e) {
            // the claim is optional, a token without it (or with an unexpected shape) has no agent identity
            log.debug("Cannot read the claim {} from the validated access token: {}", claimName, e.getMessage());
            return Optional.empty();
        }
    }

}
