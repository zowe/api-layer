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

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.util.ReflectionTestUtils;
import org.zowe.apiml.gateway.filters.AbstractAuthSchemeFactory;
import org.zowe.apiml.gateway.filters.InMemoryRateLimiter;
import org.zowe.apiml.gateway.filters.InMemoryRateLimiterFilterFactory;
import org.zowe.apiml.gateway.filters.KeyResolver;
import org.zowe.apiml.mcp.McpFeatureProperties;
import org.zowe.apiml.gateway.mcp.McpDelegationProperties;
import org.zowe.apiml.message.yaml.YamlMessageService;
import org.zowe.apiml.passticket.PassTicketService;
import org.zowe.apiml.security.common.audit.RauditxService;
import org.zowe.apiml.security.common.token.OIDCProvider;
import org.zowe.apiml.security.common.token.QueryResponse;
import org.zowe.apiml.security.common.token.TokenAuthentication;
import org.zowe.apiml.security.common.util.JWTTestUtils;
import org.zowe.apiml.zaas.security.mapping.AuthenticationMapper;
import org.zowe.apiml.zaas.security.service.AuthenticationService;
import org.zowe.apiml.zaas.security.service.TokenCreationService;
import org.zowe.apiml.zaas.security.service.schema.source.AgentIdentity;
import org.zowe.apiml.zaas.security.service.schema.source.AuthSource;
import org.zowe.apiml.zaas.security.service.schema.source.DefaultAuthSourceService;
import org.zowe.apiml.zaas.security.service.schema.source.JwtAuthSourceService;
import org.zowe.apiml.zaas.security.service.schema.source.OIDCAuthSource;
import org.zowe.apiml.zaas.security.service.schema.source.OIDCAuthSourceService;
import org.zowe.apiml.zaas.security.service.schema.source.OidcAgentIdentity;
import org.zowe.apiml.zaas.security.service.zosmf.ZosmfService;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class OidcRateLimiterAuditTest {

    private static final String SERVICE = "discoverableclient";
    private static final String USER = "MFUSER";
    private static final String TOKEN = JWTTestUtils.createTokenWithUserFields();

    private final RauditxService.RauditxBuilder audit = mock(RauditxService.RauditxBuilder.class, RETURNS_SELF);
    private final PassTicketService tickets = mock(PassTicketService.class);
    private GatewayFilter filter;
    private ZaasSchemeTransformApi transform;

    @BeforeEach
    void setUp() throws Exception {
        var authentication = mock(AuthenticationService.class);
        when(authentication.getJwtTokenFromRequest(argThat(request ->
            ("Bearer " + TOKEN).equals(request.getHeader(HttpHeaders.AUTHORIZATION))))).thenReturn(Optional.of(TOKEN));
        when(authentication.getTokenOrigin(TOKEN)).thenReturn(AuthSource.Origin.OIDC);
        var parsed = mock(TokenAuthentication.class);
        var response = mock(QueryResponse.class);
        when(response.getSource()).thenReturn(QueryResponse.Source.OIDC);
        when(parsed.getQueryResponse()).thenReturn(response);
        when(authentication.parseJwtToken(TOKEN)).thenReturn(parsed);

        var provider = mock(OIDCProvider.class);
        when(provider.isValid(TOKEN)).thenReturn(true);
        var mapper = mock(AuthenticationMapper.class);
        when(mapper.mapToMainframeUserId(any(OIDCAuthSource.class))).thenReturn(USER);
        var rauditx = mock(RauditxService.class);
        when(rauditx.builder()).thenReturn(audit);
        var tokens = mock(TokenCreationService.class);
        var oidc = new OIDCAuthSourceService(mapper, authentication, provider, tokens, rauditx);
        ReflectionTestUtils.setField(oidc, "userIdFieldPathProperty", "sub");
        ReflectionTestUtils.setField(oidc, "oidcSourceUserPaths", List.of("sub"));
        ReflectionTestUtils.setField(oidc, "rauditxOnOidcUserIsMapped", true);
        oidc.afterPropertiesSet();

        var sources = new DefaultAuthSourceService(mock(JwtAuthSourceService.class), null, false, null, false, oidc, true);
        var messages = new YamlMessageService("/gateway-log-messages.yml");
        when(tickets.generate(USER, "APP")).thenReturn("ticket");
        transform = new ZaasSchemeTransformApi(sources, tickets, mock(ZosmfService.class), tokens, messages,
            new AgentIdentity(new OidcAgentIdentity(new McpFeatureProperties(false))), McpDelegationProperties.defaults());
        var keys = new KeyResolver(new CallerIdentityResolverApi(sources));
        var config = new InMemoryRateLimiterFilterFactory.Config();
        config.setServiceId(SERVICE);
        config.setCapacity(1);
        config.setTokens(1);
        config.setRefillDuration(1);
        filter = new InMemoryRateLimiterFilterFactory(new InMemoryRateLimiter(), keys, new ObjectMapper(), messages)
            .apply(config);
    }

    private MockServerWebExchange request(String ip) {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/" + SERVICE + "/api")
            .remoteAddress(new InetSocketAddress(ip, 443))
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN));
        filter.filter(exchange, admitted -> {
            var credentials = AbstractAuthSchemeFactory.createRequestCredentials(admitted, SERVICE).applId("APP").build();
            return transform.passticket(credentials, admitted)
                .doOnNext(result -> assertEquals("ticket", result.getBody().getTicket()))
                .then();
        }).block(Duration.ofSeconds(10));
        return exchange;
    }

    @Test
    void admittedRequestAuditsTheMappedUserExactlyOnce() throws Exception {
        request("192.0.2.1");
        verify(tickets).generate(USER, "APP");
        verify(audit).issue();
        verify(audit).userId(USER);
        verify(audit).success();
    }

    @Test
    void exhaustedIdentityFromAnotherIpIsRejectedWithoutMappingAuditOrTicket() throws Exception {
        request("192.0.2.1");
        verify(tickets).generate(USER, "APP");
        clearInvocations(audit, tickets);

        var rejected = request("192.0.2.2");
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, rejected.getResponse().getStatusCode());
        verifyNoInteractions(tickets);
        verify(audit, never()).issue();
    }
}
