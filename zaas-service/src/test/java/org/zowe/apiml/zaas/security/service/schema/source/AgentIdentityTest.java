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
import org.zowe.apiml.mcp.McpFeatureProperties;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.zowe.apiml.zaas.security.service.schema.source.OidcTokenTestUtils.token;

/**
 * Resolution of the agent identity of a validated credential (decision G4 of #5108): the OAuth
 * client of a validated OIDC access token, or the {@code act.sub} claim of a validated delegation
 * Zowe JWT. An incoming {@code act} is kept, never nested: the actor of a delegation token is the
 * original agent.
 */
class AgentIdentityTest {

    private static final String ACTOR = "mcp-agent-client";

    private final AgentIdentity agentIdentity =
        new AgentIdentity(new OidcAgentIdentity(new McpFeatureProperties(true)));

    private static String zoweJwt(String claimsJson) {
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String payload = "{\"sub\":\"TESTUSER\",\"iss\":\"APIML\",\"iat\":" + Instant.now().getEpochSecond()
            + ",\"exp\":" + Instant.now().plusSeconds(600).getEpochSecond() + "," + claimsJson + "}";
        return encoder.encodeToString("{\"typ\":\"JWT\",\"alg\":\"RS256\"}".getBytes(StandardCharsets.UTF_8))
            + "." + encoder.encodeToString(payload.getBytes(StandardCharsets.UTF_8)) + ".c2lnbmF0dXJl";
    }

    @Test
    void givenOidcTokenWithClientId_whenFrom_thenClientIdIsTheAgent() {
        String token = token(Map.of("client_id", ACTOR, "azp", "other-party"));

        assertEquals(Optional.of(ACTOR), agentIdentity.from(new OIDCAuthSource(token)));
    }

    @Test
    void givenOidcTokenWithOnlyAzp_whenFrom_thenAzpIsTheAgent() {
        String token = token(Map.of("azp", ACTOR));

        assertEquals(Optional.of(ACTOR), agentIdentity.from(new OIDCAuthSource(token)));
    }

    @Test
    void givenDelegationZoweJwt_whenFrom_thenActorClaimIsTheAgent() {
        String token = zoweJwt("\"act\":{\"sub\":\"" + ACTOR + "\"}");

        assertEquals(Optional.of(ACTOR), agentIdentity.from(new JwtAuthSource(token)));
    }

    @Test
    void givenZoweJwtWithoutActorClaim_whenFrom_thenNoAgent() {
        String token = zoweJwt("\"dom\":\"security-domain\"");

        assertTrue(agentIdentity.from(new JwtAuthSource(token)).isEmpty());
    }

    @Test
    void givenZoweJwtWithBlankActorClaim_whenFrom_thenNoAgent() {
        String token = zoweJwt("\"act\":{\"sub\":\"  \"}");

        assertTrue(agentIdentity.from(new JwtAuthSource(token)).isEmpty());
    }

    @Test
    void givenZoweJwtWithNestedActorClaim_whenFrom_thenNoAgent() {
        String token = zoweJwt("\"act\":{\"sub\":{\"nested\":\"" + ACTOR + "\"}}");

        assertTrue(agentIdentity.from(new JwtAuthSource(token)).isEmpty());
    }

    @Test
    void givenZoweJwtWithActorClaimNotAnObject_whenFrom_thenNoAgent() {
        String token = zoweJwt("\"act\":\"" + ACTOR + "\"");

        assertTrue(agentIdentity.from(new JwtAuthSource(token)).isEmpty());
    }

    @Test
    void givenIncomingDelegationToken_whenFromAgain_thenTheSameActorIsKeptAndNeverNested() {
        String token = zoweJwt("\"act\":{\"sub\":\"" + ACTOR + "\"}");

        assertEquals(Optional.of(ACTOR), agentIdentity.from(new JwtAuthSource(token)));
        assertEquals(Optional.of(ACTOR), agentIdentity.from(new JwtAuthSource(token)),
            "reading the actor twice must not change or nest the claim");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "not-a-jwt"})
    void givenJwtAuthSourceWithoutUsableToken_whenFrom_thenNoAgent(String token) {
        assertTrue(agentIdentity.from(new JwtAuthSource(token)).isEmpty());
    }

    @Test
    void givenNonJwtAuthSource_whenFrom_thenNoAgent() {
        String token = zoweJwt("\"act\":{\"sub\":\"" + ACTOR + "\"}");

        assertTrue(agentIdentity.from(new PATAuthSource(token)).isEmpty());
        assertTrue(agentIdentity.from(new X509AuthSource((java.security.cert.X509Certificate) null)).isEmpty());
        assertTrue(agentIdentity.from(null).isEmpty());
    }

}
