/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.filters.proxyheaders;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.cloud.gateway.filter.headers.XForwardedHeadersFilter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.http.server.reactive.SslInfo;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.message.log.ApimlLogger;
import org.zowe.apiml.message.yaml.YamlMessageServiceInstance;
import org.zowe.apiml.security.HttpsConfig;
import org.zowe.apiml.security.SecurityUtils;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.security.KeyStoreException;
import java.security.NoSuchAlgorithmException;
import java.security.cert.CertificateException;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * The aim of the class is to ensure that the content of X-Forwarded-* or Forwarded headers contains only trusted data.
 * Forged values of these headers can pose a security risk as identified by CVE-2025-41235.
 * Trusted proxies can be defined via config property `apiml.security.forwardHeader.trustedProxies` that is equivalent of
 * the Spring's original one `spring.cloud.gateway.mvc.trustedProxies`. The benefit of this bean is that it is not
 * necessary to validate headers if the request is signed by trusted Gateway certificate. It solves, for example,
 * the case when multiple APIML Gateways routes each other. The http context cannot be compromised when the request
 * is signed by a trusted certificate, so the content of headers is considered valid, and it is not necessary to verify
 * the host against the list. Otherwise, if the request is not signed, the client address should be validated against configuration.
 * <p>
 * The implementation supports empty configuration value. The empty value means when the request is signed, the
 * content of headers is accepted otherwise the headers are considered vulnerable and are removed from the request.
 * <p>
 * Signed / defined pattern | empty list of trusted proxies | a trusted proxy is defined
 * -------------------------+-------------------------------+---------------------------
 * untrusted signature/no   |        headers removed        |   check against the list
 * -------------------------+-------------------------------+---------------------------
 * trusted signature        |        forward headers        |      forward headers
 *
 * <p>
 * The configured value is an allow-list: a regular expression matched against the client address (IP
 * address or host name) that has to match in full. An invalid pattern fails startup, and a pattern that
 * matches every client address is reported as a warning, because it trusts every client.
 */

@Slf4j
public class X509AndGwAwareXForwardedHeadersFilter extends XForwardedHeadersFilter {

    // Order must be higher than RemoveXForwardedHeadersFilter (0) so this filter
    // runs AFTER SCG has stripped untrusted headers — allowing trust evaluation
    // on the original request headers and emitting the final header set.
    public static final int ORDER_AFTER_REMOVE_XFW_HEADERS = 1;

    // Generic all-in-one Forwarded header not handled by the default spring filter
    public static final String FORWARDED_HEADER = "Forwarded";

    /** Name of the configuration property the trusted proxies pattern comes from, used in error messages. */
    public static final String TRUSTED_PROXIES_PROPERTY = "apiml.security.forwardHeader.trustedProxies";

    // Client addresses an allow-list pattern for a few proxies cannot all match: a documentation IPv4
    // address, a compressed IPv6 address and a private IPv4 address. The filter matches the pattern
    // against the remote address (getHostString()), which is never empty, so "" is not a probe: a
    // pattern such as ".+" or "\S+" accepts every client and would otherwise pass unmentioned.
    private static final List<String> EVERY_CLIENT_PROBES = List.of("203.0.113.9", "::1", "10.0.0.1");

    private static final ApimlLogger apimlLog =
        ApimlLogger.of(X509AndGwAwareXForwardedHeadersFilter.class, YamlMessageServiceInstance.getInstance());

    final Set<String> certificateChainBase64;
    final Predicate<String> isProxyTrusted;
    final String trustedProxiesRegex;
    final AtomicReference<Set<String>> trustedAdditionalGateways;

    /*
     *
     * @param httpsConfig gateway certificate configuration
     * @param trustedProxiesPattern configuration value of a pattern on how validate proxy
     * @param additionalRegistrationGatewayRegistry cache of apiml gateway ip addresses from additional registrations
     *
     */
    public X509AndGwAwareXForwardedHeadersFilter(
        HttpsConfig httpsConfig,
        String trustedProxiesPattern,
        AdditionalRegistrationGatewayRegistry additionalRegistrationGatewayRegistry)
        throws CertificateException, NoSuchAlgorithmException, KeyStoreException, IOException {
        // Trustworthiness of a proxy is evaluated by this class,
        // hence the spring filter must trust everything and not interfere
        super(".*");
        certificateChainBase64 = SecurityUtils.loadCertificateChainBase64(httpsConfig);
        trustedProxiesRegex = trustedProxiesPattern;
        trustedAdditionalGateways = additionalRegistrationGatewayRegistry.getAdditionalGatewayIpAddressesReference();

        Predicate<String> isTrusted = host -> trustedAdditionalGateways.get().contains(host);
        if (StringUtils.isEmpty(trustedProxiesRegex)) {
            isTrusted = isTrusted.or(host -> false);
        } else {
            Pattern pattern = compileTrustedProxies(trustedProxiesRegex);
            warnWhenEveryClientIsTrusted(pattern, trustedProxiesRegex);
            isTrusted = isTrusted.or(host -> host != null && pattern.matcher(host).matches());
        }
        this.isProxyTrusted = isTrusted;
    }

    /**
     * Compiles the configured allow-list pattern. A syntactically invalid pattern is a configuration error:
     * startup fails with the property name and the position of the problem, instead of every request failing
     * later.
     */
    private static Pattern compileTrustedProxies(String trustedProxiesPattern) {
        try {
            return Pattern.compile(trustedProxiesPattern);
        } catch (PatternSyntaxException e) {
            throw new IllegalArgumentException(String.format("Invalid %s regular expression '%s': %s at index %d",
                TRUSTED_PROXIES_PROPERTY, trustedProxiesPattern, e.getDescription(), e.getIndex()), e);
        }
    }

    /**
     * The pattern is an allow-list of trusted proxies. One that matches every probed client address (IPv4
     * and IPv6 alike, ".*" or ".+" for example) trusts every client, and the filter then forwards the
     * X-Forwarded-* headers the client sent. The configuration stays valid, so the operator is warned at
     * startup rather than refused.
     */
    private static void warnWhenEveryClientIsTrusted(Pattern pattern, String trustedProxiesPattern) {
        boolean matchesEveryClient = EVERY_CLIENT_PROBES.stream()
            .allMatch(probe -> pattern.matcher(probe).matches());
        if (matchesEveryClient) {
            apimlLog.log("org.zowe.apiml.gateway.proxyHeaders.trustedProxiesMatchAll", trustedProxiesPattern);
        }
    }

    @Override
    public int getOrder() {
        return ORDER_AFTER_REMOVE_XFW_HEADERS;
    }

    @Override
    public HttpHeaders filter(HttpHeaders input, ServerWebExchange exchange) {
        // SCG 4.3.5+ introduces RemoveXForwardedHeadersFilter which strips
        // X-Forwarded headers from 'input' before this filter runs.
        // Check the original request headers to detect incoming X-Forwarded headers.
        if (!hasXForwardedHeader(exchange.getRequest().getHeaders())) return super.filter(input, exchange);

        boolean trustedSourceByX509 = Optional.ofNullable(exchange.getRequest().getSslInfo())
            .map(SslInfo::getPeerCertificates)
            .filter(certs -> certs.length > 0)
            .map(certs -> Arrays.stream(certs)
                .map(cert -> {
                    String base64 = SecurityUtils.base64EncodePublicKey(cert);
                    log.debug("Certificate base64: {}", base64);
                    return base64;
                })
                .allMatch(certificateChainBase64::contains)
            )
            .orElse(false);

        if (!trustedSourceByX509) {
            ServerHttpRequest request = exchange.getRequest();
            InetSocketAddress remoteAddress = request.getRemoteAddress();
            if (remoteAddress == null) {
                log.debug("Remote address is null and cannot be evaluated for trusted proxy.");
                return super.filter(removeXForwardHttpHeaders(input), exchange);
            }
            if (!isProxyTrusted.test(remoteAddress.getHostString())) {
                //Mask the address if it is not trusted so it cannot be used to build the forward headers
                ServerWebExchange sanitizedExchange = exchange.mutate().request(
                    new ServerHttpRequestDecorator(request) {
                        @Override
                        public InetSocketAddress getRemoteAddress() {
                            return null;
                        }
                    }
                ).build();
                certificateChainBase64.forEach(s -> log.debug("Certificate chain base64: {}", s));
                log.debug("Remote address not trusted. Trusted proxies pattern: {}, remote address: {}", trustedProxiesRegex, remoteAddress);
                return super.filter(removeXForwardHttpHeaders(input), sanitizedExchange);
            }
        }
        // Trusted — use the original request headers to preserve X-Forwarded info
        // that RemoveXForwardedHeadersFilter may have stripped from 'input'
        return super.filter(exchange.getRequest().getHeaders(), exchange);
    }

    private HttpHeaders removeXForwardHttpHeaders(HttpHeaders input) {
        HttpHeaders h = new HttpHeaders();
        input.forEach((header, values) -> {
            if (!isXForwardedHeader(header)) {
                h.put(header, values);
            }
        });
        return h;
    }

    private boolean isXForwardedHeader(String header) {
        return header.equalsIgnoreCase(X_FORWARDED_FOR_HEADER) ||
            header.equalsIgnoreCase(X_FORWARDED_HOST_HEADER) ||
            header.equalsIgnoreCase(X_FORWARDED_PORT_HEADER) ||
            header.equalsIgnoreCase(X_FORWARDED_PROTO_HEADER) ||
            header.equalsIgnoreCase(X_FORWARDED_PREFIX_HEADER) ||
            header.equalsIgnoreCase(FORWARDED_HEADER);
    }

    private boolean hasXForwardedHeader(HttpHeaders headers) {
        return headers.headerNames().stream().anyMatch(this::isXForwardedHeader);
    }
}
