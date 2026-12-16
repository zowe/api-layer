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

import com.google.common.net.InetAddresses;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.gateway.filters.proxyheaders.AdditionalRegistrationGatewayRegistry;
import org.zowe.apiml.security.common.token.X509AuthenticationToken;
import org.zowe.apiml.security.common.util.X509Util;
import reactor.core.publisher.Mono;

import javax.naming.InvalidNameException;
import javax.naming.ldap.LdapName;
import java.net.InetSocketAddress;
import java.security.Principal;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Resolves the caller the rate limiter accounts a request to.
 * <p>
 * The credentials of the request are validated first by the {@link CallerIdentityResolver} of the
 * deployment. The modulith deployment validates them against the in-process ZAAS authentication
 * source services - the same validation the authentication scheme of the routed service applies
 * for JWT, personal access token, OIDC and client certificate credentials - so the rate limiter
 * accounts the request to the same user ID the authentication scheme resolves to, without changing
 * the authentication flow of the request. Raw cookie values, token claims and client-supplied
 * headers are never used as a key, so a caller cannot select or reset another identity's bucket by
 * changing the credentials it presents.
 * <p>
 * When the credentials resolve no validated identity, a verified authentication on the reactive
 * security context is the fallback - the principal written by {@code BasicAuthFilter},
 * {@code TokenAuthFilter}, the X.509 filter or any other Spring Security authentication that ran on
 * the exchange. A deployment without an identity resolver (the standalone Gateway) resolves no
 * identity from cookie or personal access token credentials of a routed request.
 * <p>
 * A request without a validated identity is keyed by the client IP address, which the rate limiter
 * counts into the per-IP and the aggregate unauthenticated bucket. The client IP is the direct peer
 * address, unless the peer is a trusted proxy. For a trusted peer the {@code X-Forwarded-For}
 * entries are walked from the right (the entry closest to the Gateway, appended by the proxy that
 * saw the connection) and the first entry that is not a trusted proxy is the client. Entries to
 * the left of it are never used because a proxy appends to the header and leaves whatever the
 * client sent in front, so a client cannot choose its own bucket by forging the header. Details:
 * <ul>
 *   <li>A hop is trusted when it matches the pattern {@code apiml.security.forwardHeader.trustedProxies}
 *       or when it is the address of an API ML Gateway known from an additional registration
 *       ({@link AdditionalRegistrationGatewayRegistry}) - the same two sources
 *       {@code X509AndGwAwareXForwardedHeadersFilter} accepts. That filter additionally trusts a peer
 *       that presents the certificate of the Gateway; the rate limiter does not (the request is then
 *       keyed by the address of that peer, which is the conservative choice), because the
 *       forwarded-header filter runs when the outgoing request is built, after the rate limiter,
 *       and does not rewrite the header the rate limiter reads.</li>
 *   <li>Blank entries are skipped. An entry that is not an IP address literal (an optional port is
 *       ignored) cannot be attributed to a client, so the walk stops and the nearest trusted hop to
 *       the right of it (at worst the peer) is the key.</li>
 *   <li>When every entry is a trusted proxy, the client is in the trusted zone itself and the
 *       leftmost entry is used.</li>
 * </ul>
 */
@Slf4j
@Component
public class KeyResolver implements org.springframework.cloud.gateway.filter.ratelimit.KeyResolver {

    static final String AUTHENTICATED_PREFIX = "user:";
    static final String UNAUTHENTICATED_PREFIX = "ip:";
    static final String UNKNOWN_CLIENT = "unknown";
    static final String FORWARDED_FOR_HEADER = "X-Forwarded-For";

    /**
     * Key of a request whose client address cannot be determined (or whose resolution produced no key).
     */
    public static final String UNKNOWN_CLIENT_KEY = UNAUTHENTICATED_PREFIX + UNKNOWN_CLIENT;

    /**
     * Pattern of trusted proxies, the same property the forwarded-header validation uses. An empty
     * value means no proxy is trusted and the direct peer address is always the client address.
     */
    @Value("${apiml.security.forwardHeader.trustedProxies:}")
    String trustedProxies = "";

    private final CallerIdentityResolver callerIdentityResolver;
    private final AdditionalRegistrationGatewayRegistry additionalGateways;

    @Autowired
    public KeyResolver(CallerIdentityResolver callerIdentityResolver, AdditionalRegistrationGatewayRegistry additionalGateways) {
        this.callerIdentityResolver = callerIdentityResolver;
        this.additionalGateways = additionalGateways;
    }

    /**
     * Creates a resolver that trusts only the proxies matching the configured pattern.
     *
     * @param callerIdentityResolver resolver of the identity of the request credentials
     */
    public KeyResolver(CallerIdentityResolver callerIdentityResolver) {
        this(callerIdentityResolver, null);
    }

    @Override
    public Mono<String> resolve(ServerWebExchange exchange) {
        return resolve(exchange, null);
    }

    /**
     * Resolves the caller key of a request to a service.
     *
     * @param exchange  the request exchange
     * @param serviceId ID of the service the request is routed to, used to validate
     *                  service-scoped credentials of a routed request
     * @return key of the validated caller identity, or the key of the client IP when the request
     *         has no validated identity
     */
    public Mono<String> resolve(ServerWebExchange exchange, String serviceId) {
        return resolveFromCredentials(exchange, serviceId)
            .switchIfEmpty(Mono.defer(this::resolveFromSecurityContext))
            .switchIfEmpty(Mono.fromSupplier(() -> this.unauthenticatedKey(exchange)));
    }

    private Mono<String> resolveFromSecurityContext() {
        return ReactiveSecurityContextHolder.getContext()
            .map(SecurityContext::getAuthentication)
            .filter(KeyResolver::isVerifiedIdentity)
            .mapNotNull(KeyResolver::identityOf)
            .map(KeyResolver::normalizeIdentity)
            .map(KeyResolver::authenticatedKey);
    }

    private Mono<String> resolveFromCredentials(ServerWebExchange exchange, String serviceId) {
        return callerIdentityResolver.resolve(exchange, serviceId)
            .mapNotNull(KeyResolver::normalizeIdentity)
            .map(KeyResolver::authenticatedKey)
            .onErrorResume(e -> {
                log.debug("Cannot resolve the caller identity from the request credentials: {}", e.getMessage());
                return Mono.empty();
            });
    }

    /**
     * @param key key produced by this resolver or by the filter fallback
     * @return {@code true} when the key stands for a request without a resolved identity
     */
    public static boolean isUnauthenticatedKey(String key) {
        return (key != null) && key.startsWith(UNAUTHENTICATED_PREFIX);
    }

    private static boolean isVerifiedIdentity(Authentication authentication) {
        return (authentication != null)
            && authentication.isAuthenticated()
            && !(authentication instanceof AnonymousAuthenticationToken);
    }

    /**
     * Extracts the validated identity of an authentication. The principal of a token/basic
     * authentication is the user ID returned by the authentication service; an X.509 authentication
     * carries the client certificate and the identity is its subject common name.
     *
     * @param authentication verified authentication of the exchange
     * @return the identity or {@code null} when the authentication does not carry one
     */
    static String identityOf(Authentication authentication) {
        if (authentication instanceof X509AuthenticationToken) {
            return certificateIdentity(authentication);
        }
        Object principal = authentication.getPrincipal();
        if (principal instanceof X509Util.X509Principal x509Principal) {
            return x509Principal.getUsername();
        }
        if (principal instanceof UserDetails userDetails) {
            return userDetails.getUsername();
        }
        if (principal instanceof Principal namedPrincipal) {
            return namedPrincipal.getName();
        }
        return authentication.getName();
    }

    /**
     * Normalizes an identity before it becomes part of a bucket key. User IDs are case-insensitive
     * on z/OS, so two representations of one identity must share the allowance.
     *
     * @param identity validated identity of the caller
     * @return normalized identity or {@code null} when there is nothing to normalize
     */
    static String normalizeIdentity(String identity) {
        if (StringUtils.isBlank(identity)) {
            return null;
        }
        return identity.trim().toUpperCase(Locale.ROOT);
    }

    static String authenticatedKey(String normalizedIdentity) {
        return AUTHENTICATED_PREFIX + normalizedIdentity;
    }

    String unauthenticatedKey(ServerWebExchange exchange) {
        return UNAUTHENTICATED_PREFIX + clientIp(exchange);
    }

    String clientIp(ServerWebExchange exchange) {
        InetSocketAddress remoteAddress = exchange.getRequest().getRemoteAddress();
        String peer = (remoteAddress == null) ? null : remoteAddress.getHostString();
        if (StringUtils.isBlank(peer)) {
            return UNKNOWN_CLIENT;
        }
        if (!isTrustedProxy(peer)) {
            return peer;
        }
        List<String> forwardedFor = exchange.getRequest().getHeaders().get(FORWARDED_FOR_HEADER);
        if (forwardedFor == null) {
            return peer;
        }
        // all header lines form one list, the proxies append in the order of the connections
        List<String> hops = forwardedFor.stream()
            .flatMap(line -> Arrays.stream(line.split(",")))
            .map(String::trim)
            .filter(StringUtils::isNotEmpty)
            .toList();

        String nearestTrusted = peer;
        for (int i = hops.size() - 1; i >= 0; i--) {
            String hop = parseAddress(hops.get(i));
            if (hop == null) {
                log.debug("Ignoring the X-Forwarded-For chain from the entry that is not an IP address: {}", hops.get(i));
                return nearestTrusted;
            }
            if (!isTrustedProxy(hop)) {
                return hop;
            }
            nearestTrusted = hop;
        }
        return nearestTrusted;
    }

    /**
     * @param host address of a connection peer or of an {@code X-Forwarded-For} entry
     * @return {@code true} when the address is a trusted proxy
     */
    boolean isTrustedProxy(String host) {
        return (StringUtils.isNotBlank(trustedProxies) && host.matches(trustedProxies))
            || ((additionalGateways != null) && additionalGateways.getAdditionalGatewayIpAddressesReference().get().contains(host));
    }

    /**
     * Parses an entry of the {@code X-Forwarded-For} header. The entry may carry a port
     * ({@code 192.0.2.1:4711}, {@code [2001:db8::1]:4711}). No name resolution is performed.
     *
     * @param entry value of the header entry
     * @return the address in the canonical form of the platform, or {@code null} if the entry is not an IP address literal
     */
    static String parseAddress(String entry) {
        String address = entry;
        if (address.startsWith("[")) {
            int end = address.indexOf(']');
            if (end < 0) {
                return null;
            }
            address = address.substring(1, end);
        } else if (StringUtils.countMatches(address, ':') == 1) {
            address = address.substring(0, address.indexOf(':'));
        }
        return InetAddresses.isInetAddress(address) ? InetAddresses.forString(address).getHostAddress() : null;
    }

    private static String certificateIdentity(Authentication authentication) {
        if (!(authentication.getCredentials() instanceof X509Certificate[] certificates) || (certificates.length == 0)) {
            return null;
        }
        try {
            return X509FilterFactory.getCommonName(new LdapName(certificates[0].getSubjectX500Principal().getName()));
        } catch (InvalidNameException e) {
            return null;
        }
    }

}
