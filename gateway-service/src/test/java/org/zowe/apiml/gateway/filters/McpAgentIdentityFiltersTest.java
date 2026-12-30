/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.filters;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.AttributesBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.gateway.mcp.McpAgentIdentity;
import org.zowe.apiml.gateway.mcp.McpDelegationProperties;
import org.zowe.apiml.mcp.McpFeatureProperties;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.message.yaml.YamlMessageService;
import org.zowe.apiml.product.opentelemetry.OtelRequestContext;
import org.zowe.apiml.security.SecurityUtils;
import org.zowe.apiml.ticket.TicketResponse;
import org.zowe.apiml.zaas.ZaasTokenResponse;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Agent identity of a request authenticated with an OAuth access token (D7): the OAuth client of
 * the validated token is recorded as the OTel attribute and forwarded as the
 * {@code X-Zowe-Agent-Id} header to MCP-enabled services only. A header supplied by the caller is
 * removed for every service.
 */
class McpAgentIdentityFiltersTest {

    private static final String REQUEST_PATH = "/mcpservice/api/v1/tools";
    private static final String SERVICE_ID = "mcpservice";
    private static final String CLIENT_TOKEN = "client-oidc-token";
    private static final String GATEWAY_TOKEN = "gateway-issued-token";
    private static final String AGENT_ID = "mcp-agent-client";
    private static final String SPOOFED_AGENT_ID = "spoofed-agent";

    private final MessageService messageService = new YamlMessageService("/gateway-log-messages.yml");

    private ZaasSchemeTransform zaasSchemeTransform;
    private McpFeatureProperties features = new McpFeatureProperties(true);

    @BeforeEach
    void setUp() {
        zaasSchemeTransform = mock(ZaasSchemeTransform.class);
    }

    private MockServerWebExchange clientRequest(String agentIdHeaderName) {
        MockServerHttpRequest.BaseBuilder<?> builder = MockServerHttpRequest.get(REQUEST_PATH)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + CLIENT_TOKEN);
        if (agentIdHeaderName != null) {
            builder.header(agentIdHeaderName, SPOOFED_AGENT_ID);
        }
        return MockServerWebExchange.from(builder.build());
    }

    private GatewayFilter zoweJwtFilter(String agentId) {
        when(zaasSchemeTransform.zoweJwt(any(), any())).thenReturn(Mono.just(
            new AbstractAuthSchemeFactory.AuthorizationResponse<>(null, ZaasTokenResponse.builder()
                .cookieName(SecurityUtils.COOKIE_AUTH_NAME)
                .token(GATEWAY_TOKEN)
                .agentId(agentId)
                .build())
        ));
        ZoweFilterFactory.Config config = new ZoweFilterFactory.Config();
        config.setServiceId(SERVICE_ID);
        var factory = new ZoweFilterFactory(zaasSchemeTransform, null, messageService, McpDelegationProperties.defaults());
        factory.configureMcp(features);
        return factory.apply(config);
    }

    private GatewayFilter safIdtFilterWithoutAgentId() {
        when(zaasSchemeTransform.safIdt(any(), any())).thenReturn(Mono.just(
            new AbstractAuthSchemeFactory.AuthorizationResponse<>(null, ZaasTokenResponse.builder()
                .headerName(ApimlConstants.SAF_TOKEN_HEADER)
                .token(GATEWAY_TOKEN)
                .build())
        ));
        SafIdtFilterFactory.Config config = new SafIdtFilterFactory.Config();
        config.setServiceId(SERVICE_ID);
        config.setApplicationName("APPLID");
        return new SafIdtFilterFactory(zaasSchemeTransform, null, messageService).apply(config);
    }

    private GatewayFilter passticketFilter(String agentId) {
        when(zaasSchemeTransform.passticket(any(), any())).thenReturn(Mono.just(
            new AbstractAuthSchemeFactory.AuthorizationResponse<>(null, TicketResponse.builder()
                .userId("USER")
                .ticket("PASSTICKET")
                .agentId(agentId)
                .build())
        ));
        PassticketFilterFactory.Config config = new PassticketFilterFactory.Config();
        config.setServiceId(SERVICE_ID);
        config.setApplicationName("APPLID");
        var factory = new PassticketFilterFactory(zaasSchemeTransform, null, messageService);
        factory.configureMcp(features);
        return factory.apply(config);
    }

    private static GatewayFilter agentIdentityFilter() {
        return new McpAgentIdentityFilterFactory().apply(new McpAgentIdentityFilterFactory.Config());
    }

    private static GatewayFilter sanitize() {
        GlobalFilter sanitizer = new AgentIdentitySanitizerFilter();
        return (exchange, chain) -> sanitizer.filter(exchange, chain);
    }

    private static ServerWebExchange runThrough(List<GatewayFilter> filters, ServerWebExchange exchange) {
        AtomicReference<ServerWebExchange> forwarded = new AtomicReference<>();
        run(filters, 0, exchange, forwarded).block();
        return forwarded.get();
    }

    private static Mono<Void> run(List<GatewayFilter> filters, int index, ServerWebExchange exchange, AtomicReference<ServerWebExchange> forwarded) {
        if (index >= filters.size()) {
            forwarded.set(exchange);
            return Mono.empty();
        }
        return filters.get(index).filter(exchange, next -> run(filters, index + 1, next, forwarded));
    }

    private static String otelAgentId(ServerWebExchange exchange) {
        var otelContext = OtelRequestContext.of(exchange);
        var attributesBuilder = (AttributesBuilder) ReflectionTestUtils.getField(otelContext, "attributesBuilder");
        return attributesBuilder.build().get(AttributeKey.stringKey(OtelRequestContext.OTEL_ATTRIBUTE_AGENT_ID));
    }

    private static List<String> agentIdHeaderValues(ServerWebExchange exchange) {
        return Optional.ofNullable(exchange.getRequest().getHeaders().get(McpAgentIdentity.HEADER)).orElse(new ArrayList<>());
    }

    @Test
    void disabledGatewayIgnoresAgentIdentityFromEnabledZaas() {
        features = new McpFeatureProperties(false);
        for (GatewayFilter auth : List.of(zoweJwtFilter(AGENT_ID), passticketFilter(AGENT_ID))) {
            var forwarded = runThrough(List.of(auth), clientRequest(null));
            assertNull(McpAgentIdentity.recorded(forwarded));
            assertNull(otelAgentId(forwarded));
        }
    }

    @Test
    void givenValidatedClientId_whenMcpRoute_thenAgentIdIsOtelAttributeAndDownstreamHeader() {
        ServerWebExchange exchange = clientRequest(null);

        ServerWebExchange forwarded = runThrough(
            List.of(sanitize(), zoweJwtFilter(AGENT_ID), agentIdentityFilter()),
            exchange
        );

        assertEquals(AGENT_ID, forwarded.getRequest().getHeaders().getFirst(McpAgentIdentity.HEADER));
        assertEquals(AGENT_ID, otelAgentId(forwarded));
        assertEquals("Bearer " + GATEWAY_TOKEN, forwarded.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION));
    }

    @Test
    void givenValidatedClientId_whenPassticketMcpRoute_thenAgentIdIsForwarded() {
        ServerWebExchange exchange = clientRequest(null);

        ServerWebExchange forwarded = runThrough(
            List.of(sanitize(), passticketFilter(AGENT_ID), agentIdentityFilter()),
            exchange
        );

        assertEquals(AGENT_ID, forwarded.getRequest().getHeaders().getFirst(McpAgentIdentity.HEADER));
        assertEquals(AGENT_ID, otelAgentId(forwarded));
    }

    @Test
    void givenNonOidcCredential_whenMcpRoute_thenNoHeaderAndNoOtelAttribute() {
        ServerWebExchange exchange = clientRequest(null);

        ServerWebExchange forwarded = runThrough(
            List.of(sanitize(), safIdtFilterWithoutAgentId(), agentIdentityFilter()),
            exchange
        );

        assertNull(forwarded.getRequest().getHeaders().getFirst(McpAgentIdentity.HEADER));
        assertNull(otelAgentId(forwarded));
    }

    @Test
    void givenSpoofedHeader_whenMcpRoute_thenDownstreamHeaderIsTheValidatedAgentId() {
        ServerWebExchange exchange = clientRequest(McpAgentIdentity.HEADER);

        ServerWebExchange forwarded = runThrough(
            List.of(sanitize(), zoweJwtFilter(AGENT_ID), agentIdentityFilter()),
            exchange
        );

        assertEquals(List.of(AGENT_ID), agentIdHeaderValues(forwarded), "The caller must not be able to pass its own agent id");
    }

    @Test
    void givenSpoofedHeader_whenNonMcpRoute_thenHeaderIsRemoved() {
        ServerWebExchange exchange = clientRequest(McpAgentIdentity.HEADER);

        ServerWebExchange forwarded = runThrough(
            List.of(sanitize(), zoweJwtFilter(null)),
            exchange
        );

        assertEquals(List.of(), agentIdHeaderValues(forwarded));
    }

    @Test
    void givenSpoofedLowerCaseHeader_whenNonMcpRoute_thenHeaderIsRemoved() {
        ServerWebExchange exchange = clientRequest("x-zowe-agent-id");

        ServerWebExchange forwarded = runThrough(
            List.of(sanitize(), zoweJwtFilter(null)),
            exchange
        );

        assertEquals(List.of(), agentIdHeaderValues(forwarded));
    }

    @Test
    void givenValidatedAgentId_whenNonMcpRoute_thenHeaderIsAbsentAndOtelAttributeIsSet() {
        ServerWebExchange exchange = clientRequest(null);

        ServerWebExchange forwarded = runThrough(List.of(zoweJwtFilter(AGENT_ID)), exchange);

        assertNull(forwarded.getRequest().getHeaders().getFirst(McpAgentIdentity.HEADER));
        assertEquals(AGENT_ID, otelAgentId(forwarded));
    }

    @Test
    void givenNoHeaderAndNoAgentId_whenMcpRoute_thenNoHeaderIsAdded() {
        ServerWebExchange exchange = clientRequest(null);

        ServerWebExchange forwarded = runThrough(
            List.of(sanitize(), agentIdentityFilter()),
            exchange
        );

        assertEquals(List.of(), agentIdHeaderValues(forwarded));
    }

}
