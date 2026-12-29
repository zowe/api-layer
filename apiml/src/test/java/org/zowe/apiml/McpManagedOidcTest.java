/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.util.ReflectionTestUtils;
import org.zowe.apiml.gateway.filters.McpAuthFailureFilterFactory;
import org.zowe.apiml.gateway.filters.McpCredentialFilterFactory;
import org.zowe.apiml.gateway.filters.ZoweFilterFactory;
import org.zowe.apiml.gateway.mcp.McpProperties;
import org.zowe.apiml.mcp.McpFeatureProperties;
import org.zowe.apiml.gateway.mcp.McpDelegationProperties;
import org.zowe.apiml.message.yaml.YamlMessageService;
import org.zowe.apiml.security.common.token.QueryResponse;
import org.zowe.apiml.security.common.token.TokenAuthentication;
import org.zowe.apiml.security.common.util.JWTTestUtils;
import org.zowe.apiml.zaas.security.mapping.AuthenticationMapper;
import org.zowe.apiml.zaas.security.service.AuthenticationService;
import org.zowe.apiml.zaas.security.service.TokenCreationService;
import org.zowe.apiml.zaas.security.service.schema.source.OIDCAuthSource;
import org.zowe.apiml.zaas.security.service.schema.source.OIDCAuthSourceService;
import org.zowe.apiml.zaas.security.service.schema.source.AgentIdentity;
import org.zowe.apiml.zaas.security.service.schema.source.OidcAgentIdentity;
import org.zowe.apiml.zaas.security.service.token.JWKResolver;
import org.zowe.apiml.zaas.security.service.token.OIDCTokenProvider;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zowe.apiml.zaas.security.service.schema.source.AuthSource.Origin.OIDC;

class McpManagedOidcTest {

    private static final String PATH = "/api/v1/mcp";
    private final McpProperties properties = new McpProperties("https://issuer.example", "https://gateway.example/");
    private final GatewayFilterChain backend = mock(GatewayFilterChain.class);
    private final AuthenticationMapper mapper = mock(AuthenticationMapper.class);
    private final JWKResolver keys = mock(JWKResolver.class);
    private final OIDCTokenProvider provider = new OIDCTokenProvider(Clock.systemUTC(), keys, null);
    private JWTTestUtils.JwkAndSet signingKey;
    private ZoweFilterFactory scheme;

    @BeforeEach
    void configure() throws Exception {
        signingKey = JWTTestUtils.loadPrivateKey("../keystore/service/service.keystore.p12", "localhost", "password");
        when(keys.resolve("jwks")).thenReturn(signingKey.jwkSet());
        ReflectionTestUtils.setField(provider, "jwksUri", List.of("jwks"));
        var authentication = mock(AuthenticationService.class);
        when(authentication.getJwtTokenFromRequest(any())).thenAnswer(call -> {
            HttpServletRequest request = call.getArgument(0);
            return Optional.of(request.getHeader(HttpHeaders.AUTHORIZATION).substring("Bearer ".length()));
        });
        when(authentication.getTokenOrigin(anyString())).thenReturn(OIDC);
        var parsed = mock(TokenAuthentication.class);
        var response = mock(QueryResponse.class);
        when(response.getSource()).thenReturn(QueryResponse.Source.OIDC);
        when(parsed.getQueryResponse()).thenReturn(response);
        when(authentication.parseJwtToken(anyString())).thenReturn(parsed);
        when(mapper.mapToMainframeUserId(any(OIDCAuthSource.class))).thenReturn("USER");
        var tokens = mock(TokenCreationService.class);
        when(tokens.createJwtTokenWithoutCredentials("USER")).thenReturn("transformed");
        var sources = new OIDCAuthSourceService(mapper, authentication, provider, tokens, null);
        ReflectionTestUtils.setField(sources, "userIdFieldPathProperty", "sub");
        sources.afterPropertiesSet();
        var messages = new YamlMessageService("/zaas-log-messages.yml");
        var transform = new ZaasSchemeTransformApi(sources, null, null, tokens, messages,
            new AgentIdentity(new OidcAgentIdentity(new McpFeatureProperties(true))), McpDelegationProperties.defaults());
        scheme = new ZoweFilterFactory(transform, null, messages, McpDelegationProperties.defaults());
        when(backend.filter(any())).thenReturn(Mono.empty());
    }

    private String token(String audience, int lifetime) throws JOSEException {
        var header = new JWSHeader.Builder(JWSAlgorithm.RS256)
            .keyID(signingKey.jwkSet().getJsonWebKeys().get(0).getKeyId()).build();
        var claims = new JWTClaimsSet.Builder().subject("user").audience(List.of("other", audience))
            .expirationTime(Date.from(Instant.now().plusSeconds(lifetime))).build();
        var jwt = new SignedJWT(header, claims);
        jwt.sign(new RSASSASigner(signingKey.privateKey()));
        return jwt.serialize();
    }

    private MockServerWebExchange request(String service, String token) {
        var entry = new McpCredentialFilterFactory.Config();
        entry.setServiceId(service);
        var before = new McpCredentialFilterFactory(properties).apply(entry);
        var config = new ZoweFilterFactory.Config();
        config.setServiceId(service);
        var auth = scheme.apply(config);
        var after = new McpAuthFailureFilterFactory(properties).apply(new McpAuthFailureFilterFactory.Config());
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get(PATH)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
        before.filter(exchange, stripped -> auth.filter(stripped, result -> after.filter(result, backend))).block();
        return exchange;
    }

    @Test
    void onlyTheIntendedServiceReceivesTransformedCredentials() throws JOSEException {
        String alpha = properties.getResourceUrl("alpha", PATH);
        String beta = properties.getResourceUrl("beta", PATH);
        String accessToken = token(alpha, 300);
        for (String rejected : List.of(accessToken, token(beta, -60), "invalid")) {
            var response = request("beta", rejected).getResponse();
            assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());
            assertEquals("Bearer resource_metadata=\"" + properties.getMetadataUrlForRequestPath("/beta" + PATH) + "\"",
                response.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE));
        }
        verifyNoInteractions(backend, mapper);

        ReflectionTestUtils.setField(provider, "requiredAudience", "fixed");
        request("alpha", accessToken);
        request("beta", token("fixed", 300));
        verify(backend, times(2)).filter(argThat(exchange -> List.of("Bearer transformed")
            .equals(exchange.getRequest().getHeaders().get(HttpHeaders.AUTHORIZATION))));
    }

    @Test
    void validTokenWithoutMappingIsForbidden() throws JOSEException {
        when(mapper.mapToMainframeUserId(any(OIDCAuthSource.class))).thenReturn(null);
        var response = request("alpha", token(properties.getResourceUrl("alpha", PATH), 300)).getResponse();
        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        assertNull(response.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE));
        verifyNoInteractions(backend);
    }
}
