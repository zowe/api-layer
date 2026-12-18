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

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.server.reactive.SslInfo;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.gateway.mcp.McpDelegationProperties;
import org.zowe.apiml.gateway.mcp.McpDelegationRoute;
import org.zowe.apiml.mcp.McpDelegation;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.security.PublicKey;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Spoofing guard of the internal MCP marker of the Gateway (decision G4 of #5108): the marker of
 * a generated tool call of the aggregated endpoint is honoured only when the call authenticated
 * with the Gateway client certificate, and it is always removed from the request.
 */
class McpDelegationMarkerFilterTest {

    private static final String REQUEST_PATH = "/persons/api/v1/persons/42";
    private static final byte[] GATEWAY_KEY = "gateway-key".getBytes(StandardCharsets.UTF_8);
    private static final String GATEWAY_KEY_BASE64 = Base64.getEncoder().encodeToString(GATEWAY_KEY);

    private static X509Certificate certificateWithKey(byte[] key) {
        X509Certificate certificate = mock(X509Certificate.class);
        PublicKey publicKey = mock(PublicKey.class);
        when(publicKey.getEncoded()).thenReturn(key);
        when(certificate.getPublicKey()).thenReturn(publicKey);
        return certificate;
    }

    private static SslInfo sslInfo(X509Certificate certificate) {
        SslInfo sslInfo = mock(SslInfo.class);
        when(sslInfo.getPeerCertificates()).thenReturn(new X509Certificate[]{certificate});
        return sslInfo;
    }

    private static ServerWebExchange request(String marker, SslInfo sslInfo) {
        MockServerHttpRequest.BaseBuilder<?> builder = MockServerHttpRequest.get(REQUEST_PATH);
        if (marker != null) {
            builder.header(McpDelegation.ROUTE_HEADER, marker);
        }
        if (sslInfo != null) {
            builder.sslInfo(sslInfo);
        }
        return MockServerWebExchange.from(builder.build());
    }

    private static ServerWebExchange runThrough(McpDelegationProperties properties, ServerWebExchange exchange) {
        McpDelegationMarkerFilter filter = new McpDelegationMarkerFilter(properties, Set.of(GATEWAY_KEY_BASE64));
        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        when(chain.filter(any())).thenReturn(Mono.empty());

        filter.filter(exchange, chain).block();

        ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain).filter(captor.capture());
        return captor.getValue();
    }

    @Test
    void givenMarkerOfTheGatewayLoopbackAndSwitchOn_thenTheRouteIsMarkedAndTheHeaderIsRemoved() {
        ServerWebExchange exchange = request(McpDelegation.ROUTE_HEADER_VALUE,
            sslInfo(certificateWithKey(GATEWAY_KEY)));

        ServerWebExchange forwarded = runThrough(new McpDelegationProperties(true), exchange);

        assertTrue(McpDelegationRoute.isMarked(forwarded));
        assertNull(forwarded.getRequest().getHeaders().getFirst(McpDelegation.ROUTE_HEADER),
            "the internal marker must never reach a service");
    }

    @Test
    void givenMarkerWithoutTheGatewayCertificateAndSwitchOn_thenTheSpoofedMarkerIsIgnored() {
        ServerWebExchange exchange = request(McpDelegation.ROUTE_HEADER_VALUE,
            sslInfo(certificateWithKey("another-certificate".getBytes(StandardCharsets.UTF_8))));

        ServerWebExchange forwarded = runThrough(new McpDelegationProperties(true), exchange);

        assertFalse(McpDelegationRoute.isMarked(forwarded));
        assertNull(forwarded.getRequest().getHeaders().getFirst(McpDelegation.ROUTE_HEADER));
    }

    @Test
    void givenMarkerWithoutAnyClientCertificateAndSwitchOn_thenTheSpoofedMarkerIsIgnored() {
        ServerWebExchange exchange = request(McpDelegation.ROUTE_HEADER_VALUE, null);

        ServerWebExchange forwarded = runThrough(new McpDelegationProperties(true), exchange);

        assertFalse(McpDelegationRoute.isMarked(forwarded));
        assertNull(forwarded.getRequest().getHeaders().getFirst(McpDelegation.ROUTE_HEADER));
    }

    @Test
    void givenMarkerOfTheGatewayLoopbackAndSwitchOff_thenTheRouteIsNotMarkedAndTheHeaderIsRemoved() {
        ServerWebExchange exchange = request(McpDelegation.ROUTE_HEADER_VALUE,
            sslInfo(certificateWithKey(GATEWAY_KEY)));

        ServerWebExchange forwarded = runThrough(McpDelegationProperties.defaults(), exchange);

        assertFalse(McpDelegationRoute.isMarked(forwarded));
        assertNull(forwarded.getRequest().getHeaders().getFirst(McpDelegation.ROUTE_HEADER));
    }

    @Test
    void givenNoMarker_thenTheExchangeIsPassedThroughUnchanged() {
        ServerWebExchange exchange = request(null, sslInfo(certificateWithKey(GATEWAY_KEY)));
        McpDelegationMarkerFilter filter = new McpDelegationMarkerFilter(new McpDelegationProperties(true),
            Set.of(GATEWAY_KEY_BASE64));
        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        when(chain.filter(any())).thenReturn(Mono.empty());

        filter.filter(exchange, chain).block();

        verify(chain).filter(exchange);
        assertSame(exchange, exchange);
        assertFalse(McpDelegationRoute.isMarked(exchange));
        assertNull(exchange.getRequest().getHeaders().getFirst(McpDelegation.ROUTE_HEADER));
    }

}
