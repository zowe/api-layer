/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.security.common.config;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.server.ForwardedRequestHeaders.Naming;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.adapter.ForwardedHeaderTransformer;
import org.springframework.web.util.ForwardedHeaderUtils;

import java.net.InetSocketAddress;
import java.util.List;

/**
 * Keeps the standard RFC 7239 "Forwarded" header supported next to the
 * "X-Forwarded-*" family within a single Spring context.
 *
 * <p>Since Spring Framework 7.1 / Spring Boot 4.2, forwarded header processing
 * selects one family per context via {@code server.request.header.forwarded.naming}
 * (default {@code x-forwarded}) and removes the headers of both families
 * afterwards. Proxies that speak only the standard RFC 7239 "Forwarded" header
 * are therefore ignored, which regresses scheme detection (HSTS, redirects)
 * for such deployments.
 *
 * <p>This transformer delegates to the parent class for the configured primary
 * family. Only when the primary family is entirely silent - no "X-Forwarded-*"
 * header at all - and a standard "Forwarded" header is present, it adapts the
 * request from the standard header exactly as {@code naming=rfc-7239} would,
 * reusing Framework's own parser. The two families are never mixed on one
 * request: whichever family speaks first owns it. As with the "X-Forwarded-*"
 * family, the proxy at the edge of trust must drop client-supplied "Forwarded"
 * headers.
 *
 * <p>A "by" value without a port keeps the port the request was received on,
 * the default Framework applied before 7.1; apiml reads the port of the local
 * address to tell listeners apart (modulith firewall selection, OTel instance
 * detection). The naming is taken from the same {@code ServerProperties} Boot
 * uses, so both beans agree on {@code x-forwarded} vs {@code rfc-7239}.
 *
 * <p>Can be disabled with {@code apiml.security.forwardHeader.standardFallback=false}
 * to reproduce the strict single-family behavior of Spring Boot 4.2.
 */
// The well-known bean name is what WebHttpHandlerBuilder.applicationContext()
// looks up to install the transformer on the handler; replacing Boot's bean by
// type is not enough - a differently named bean would be silently ignored.
@Component("forwardedHeaderTransformer")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
@Conditional(ForwardedHeaderStrategyCondition.class)
@ConditionalOnProperty(name = "apiml.security.forwardHeader.standardFallback", havingValue = "true", matchIfMissing = true)
public class FallbackForwardedHeaderTransformer extends ForwardedHeaderTransformer {

    static final String STANDARD_FORWARDED_HEADER = "Forwarded";
    private static final String X_FORWARDED_HEADER_PREFIX = "X-Forwarded-";

    /**
     * All forwarded-type header names, mirroring the set the parent class
     * removes after processing.
     */
    private static final List<String> FORWARDED_TYPE_HEADERS = List.of(
        STANDARD_FORWARDED_HEADER,
        "X-Forwarded-Proto", "X-Forwarded-Ssl", "X-Forwarded-Host",
        "X-Forwarded-Port", "X-Forwarded-For", "X-Forwarded-Prefix");

    private final boolean standardNaming;

    @Autowired
    public FallbackForwardedHeaderTransformer(ServerProperties serverProperties) {
        this(serverProperties.getRequest().getHeader().getForwarded().getNaming(),
            serverProperties.getRequest().getHeader().getForwarded().isUsePrefix());
    }

    FallbackForwardedHeaderTransformer(Naming naming, boolean useForwardedPrefix) {
        super(naming == Naming.RFC_7239);
        setUseForwardedPrefix(useForwardedPrefix);
        this.standardNaming = naming == Naming.RFC_7239;
    }

    @Override
    public ServerHttpRequest apply(ServerHttpRequest request) {
        HttpHeaders headers = request.getHeaders();
        if (this.standardNaming || !headers.containsHeader(STANDARD_FORWARDED_HEADER)
            || primaryFamilyResponded(headers)) {
            return super.apply(request);
        }
        return applyStandardFallback(request);
    }

    /**
     * Whether the primary family contributes any information for this request.
     * The families are never mixed: any "X-Forwarded-*" header present means
     * the primary family owns the request, even if it carries no scheme.
     */
    private boolean primaryFamilyResponded(HttpHeaders headers) {
        return headers.headerNames().stream()
            .anyMatch(name -> name.regionMatches(true, 0, X_FORWARDED_HEADER_PREFIX, 0, X_FORWARDED_HEADER_PREFIX.length()));
    }

    /**
     * Applies the standard "Forwarded" header the same way the parent class
     * does under {@code naming=rfc-7239}: Framework's own parser handles the
     * RFC 7239 grammar, and the first forwarded-element of the header - the one
     * added by the proxy closest to the client - decides the values. Unlike the
     * parent class, the "X-Forwarded-Prefix" header is not applied here.
     */
    private ServerHttpRequest applyStandardFallback(ServerHttpRequest request) {
        ForwardedHeaderUtils.ForwardedInfo info =
            ForwardedHeaderUtils.parseStandardHeader(request.getURI(), request.getHeaders());
        ServerHttpRequest.Builder builder = request.mutate().uri(info.uri());
        if (info.forAddress() != null) {
            builder.remoteAddress(info.forAddress());
        }
        InetSocketAddress byAddress = withListenerPort(info.byAddress(), request.getLocalAddress());
        if (byAddress != null) {
            builder.localAddress(byAddress);
        }
        builder.headers(headers -> FORWARDED_TYPE_HEADERS.forEach(headers::remove));
        return builder.build();
    }

    /**
     * A "by" value without a port is parsed to port 0 ("unknown"). The local address of the
     * request carries the port the request was received on, which apiml reads for the modulith
     * firewall selection and for OTel instance detection, so fall back to that port - the default
     * Spring Framework applied before 7.1 - instead of losing it.
     */
    static InetSocketAddress withListenerPort(InetSocketAddress byAddress, InetSocketAddress listener) {
        if (byAddress == null || byAddress.getPort() != 0 || listener == null || listener.getPort() == 0) {
            return byAddress;
        }
        return byAddress.isUnresolved()
            ? InetSocketAddress.createUnresolved(byAddress.getHostString(), listener.getPort())
            : new InetSocketAddress(byAddress.getAddress(), listener.getPort());
    }

}
