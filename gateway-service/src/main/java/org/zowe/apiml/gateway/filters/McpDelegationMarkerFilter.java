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

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.SslInfo;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.gateway.mcp.McpDelegationProperties;
import org.zowe.apiml.gateway.mcp.McpDelegationRoute;
import org.zowe.apiml.mcp.McpDelegation;
import org.zowe.apiml.security.HttpsConfig;
import org.zowe.apiml.security.SecurityUtils;
import reactor.core.publisher.Mono;

import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;

/**
 * Spoofing guard of the internal MCP marker (decision G4 of #5108): only the Gateway itself may
 * tell a route that its call is an MCP call, so that the Zowe JWT minted for it carries the actor
 * claim. The Gateway's own loopback call from the aggregated MCP endpoint to a generated tool
 * authenticates with the Gateway client certificate (mTLS) and adds the
 * {@value McpDelegation#ROUTE_HEADER} header; the marker is therefore honoured only when every
 * peer certificate of the request belongs to the certificate chain of this Gateway.
 * <p>
 * The header is removed from the request in every case, so it never reaches a service or the
 * scheme call to ZAAS. The filter runs before the authentication schemes of the routes.
 */
@Component
@Slf4j
public class McpDelegationMarkerFilter implements GlobalFilter, Ordered {

    private final McpDelegationProperties properties;
    private final Set<String> gatewayCertificatesBase64;

    @Autowired
    public McpDelegationMarkerFilter(McpDelegationProperties properties, HttpsConfig httpsConfig) {
        this(properties, loadGatewayCertificates(httpsConfig));
    }

    McpDelegationMarkerFilter(McpDelegationProperties properties, Set<String> gatewayCertificatesBase64) {
        this.properties = properties;
        this.gatewayCertificatesBase64 = gatewayCertificatesBase64;
    }

    private static Set<String> loadGatewayCertificates(HttpsConfig httpsConfig) {
        try {
            return SecurityUtils.loadCertificateChainBase64(httpsConfig);
        } catch (Exception e) {
            log.warn("Cannot load the certificate chain of the Gateway, the internal MCP delegation marker will not be trusted: {}", e.getMessage());
            return Set.of();
        }
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String marker = request.getHeaders().getFirst(McpDelegation.ROUTE_HEADER);
        if (marker == null) {
            return chain.filter(exchange);
        }

        ServerHttpRequest sanitized = request.mutate()
            .headers(headers -> headers.remove(McpDelegation.ROUTE_HEADER))
            .build();
        ServerWebExchange mutated = exchange.mutate().request(sanitized).build();

        if (properties.isActorClaim()
            && McpDelegation.ROUTE_HEADER_VALUE.equalsIgnoreCase(marker)
            && isGatewayCall(request)) {
            McpDelegationRoute.mark(mutated);
        } else {
            log.debug("Ignored the internal MCP route marker of a request that is not a loopback call of this Gateway");
        }
        return chain.filter(mutated);
    }

    private boolean isGatewayCall(ServerHttpRequest request) {
        if ((gatewayCertificatesBase64 == null) || gatewayCertificatesBase64.isEmpty()) {
            return false;
        }
        X509Certificate[] peerCertificates = Optional.ofNullable(request.getSslInfo())
            .map(SslInfo::getPeerCertificates)
            .orElse(null);
        if ((peerCertificates == null) || (peerCertificates.length == 0)) {
            return false;
        }
        return Arrays.stream(peerCertificates)
            .map(certificate -> SecurityUtils.base64EncodePublicKey(certificate))
            .allMatch(gatewayCertificatesBase64::contains);
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 1;
    }

}
