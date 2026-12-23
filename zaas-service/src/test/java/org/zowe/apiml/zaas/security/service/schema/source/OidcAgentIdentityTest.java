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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;
import java.util.Optional;
import org.zowe.apiml.mcp.McpFeatureProperties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.zowe.apiml.zaas.security.service.schema.source.OidcTokenTestUtils.token;

/**
 * Resolution of the agent identity (D7): the OAuth client of the validated OIDC access token,
 * {@code client_id} first, {@code azp} when {@code client_id} is not present.
 */
class OidcAgentIdentityTest {

    private final OidcAgentIdentity resolver = new OidcAgentIdentity(new McpFeatureProperties(true));

    @Test
    void disabledFeatureDoesNotExtractIdentity() {
        var disabled = new OidcAgentIdentity(new McpFeatureProperties(false));
        assertTrue(disabled.from(new OIDCAuthSource(token(Map.of("client_id", "agent-client")))).isEmpty());
    }

    @Test
    void givenClientIdAndAzp_whenFrom_thenClientIdIsTheAgent() {
        String token = token(Map.of("client_id", "agent-client", "azp", "authorized-party"));

        assertEquals(Optional.of("agent-client"), resolver.from(new OIDCAuthSource(token)));
    }

    @Test
    void givenOnlyAzp_whenFrom_thenAzpIsTheAgent() {
        String token = token(Map.of("azp", "authorized-party"));

        assertEquals(Optional.of("authorized-party"), resolver.from(new OIDCAuthSource(token)));
    }

    @Test
    void givenBlankClientIdAndAzp_whenFrom_thenAzpIsTheAgent() {
        String token = token(Map.of("client_id", " ", "azp", "authorized-party"));

        assertEquals(Optional.of("authorized-party"), resolver.from(new OIDCAuthSource(token)));
    }

    @Test
    void givenNeitherClientIdNorAzp_whenFrom_thenNoAgent() {
        String token = token(Map.of("scope", "openid"));

        assertTrue(resolver.from(new OIDCAuthSource(token)).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "not-a-jwt"})
    void givenOidcAuthSourceWithoutUsableToken_whenFrom_thenNoAgent(String token) {
        assertTrue(resolver.from(new OIDCAuthSource(token)).isEmpty());
    }

    @Test
    void givenNonOidcAuthSource_whenFrom_thenNoAgent() {
        String token = token(Map.of("client_id", "agent-client"));

        assertTrue(resolver.from(new JwtAuthSource(token)).isEmpty());
        assertTrue(resolver.from(new PATAuthSource(token)).isEmpty());
        assertTrue(resolver.from(null).isEmpty());
    }

}
