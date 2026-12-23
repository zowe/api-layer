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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpCookie;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.gateway.filters.proxyheaders.AdditionalRegistrationGatewayRegistry;
import org.zowe.apiml.security.common.token.TokenAuthentication;
import org.zowe.apiml.security.common.token.X509AuthenticationToken;
import org.zowe.apiml.security.common.util.JWTTestUtils;
import org.zowe.apiml.security.common.util.X509Util;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import javax.security.auth.x500.X500Principal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.cert.CertificateEncodingException;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class KeyResolverTest {

    private static final String CLIENT_IP = "198.51.100.9";
    private static final String COOKIE_NAME = "apimlAuthenticationToken";

    private KeyResolver keyResolver;

    @BeforeEach
    void setUp() {
        keyResolver = new KeyResolver((exchange, serviceId) -> Mono.empty());
        ReflectionTestUtils.setField(keyResolver, "trustedProxies", "");
    }

    private ServerWebExchange exchange(String path, String remoteIp) {
        MockServerHttpRequest.BaseBuilder<?> request = MockServerHttpRequest.get(path);
        if (remoteIp != null) {
            request.remoteAddress(new InetSocketAddress(remoteIp, 45678));
        }
        return MockServerWebExchange.from(request.build());
    }

    private String resolve(ServerWebExchange exchange, Authentication authentication) {
        SecurityContext context = new SecurityContextImpl(authentication);
        return keyResolver.resolve(exchange)
            .contextWrite(ReactiveSecurityContextHolder.withSecurityContext(Mono.just(context)))
            .block();
    }

    private static TokenAuthentication tokenAuthentication(String userId, String jwt) {
        return TokenAuthentication.createAuthenticated(userId, jwt, TokenAuthentication.Type.JWT);
    }

    private static X509Certificate certificate(String subject) {
        return certificate(subject, subject.getBytes(StandardCharsets.UTF_8));
    }

    private static X509Certificate certificate(String subject, byte[] encoded) {
        X509Certificate certificate = mock(X509Certificate.class);
        when(certificate.getSubjectX500Principal()).thenReturn(new X500Principal(subject));
        try {
            when(certificate.getEncoded()).thenReturn(encoded);
        } catch (CertificateEncodingException e) {
            throw new IllegalStateException(e);
        }
        return certificate;
    }

    private static X509AuthenticationToken x509Authentication(String subject) {
        return x509Authentication(certificate(subject));
    }

    private static X509AuthenticationToken x509Authentication(X509Certificate certificate) {
        X509AuthenticationToken authentication = new X509AuthenticationToken(
            AuthorityUtils.createAuthorityList("TRUSTED_CERTIFICATE"),
            new X509Certificate[]{certificate}
        );
        authentication.setAuthenticated(true);
        return authentication;
    }

    @Test
    void givenValidatedTokenAuthentication_whenResolve_thenKeyIsNormalizedIdentity() {
        String key = resolve(exchange("/service/api", CLIENT_IP), tokenAuthentication("user", JWTTestUtils.createDummyAPIMLToken("user")));

        assertEquals("user:USER", key);
    }

    @Test
    void givenBasicAuthentication_whenResolve_thenKeyMatchesTokenAuthenticationOfSameIdentity() {
        String tokenKey = resolve(exchange("/service/api", CLIENT_IP), tokenAuthentication("user", JWTTestUtils.createDummyAPIMLToken("user")));
        String basicKey = resolve(exchange("/service/api", CLIENT_IP),
            UsernamePasswordAuthenticationToken.authenticated("user", "secret", List.of()));

        assertEquals(tokenKey, basicKey, "A mixture of methods resolving to one identity must share the allowance");
    }

    @Test
    void givenRenewedTokenOfSameIdentity_whenResolve_thenKeyDoesNotChange() {
        String firstTokenKey = resolve(exchange("/service/api", CLIENT_IP),
            tokenAuthentication("user", JWTTestUtils.createDummyAPIMLToken("user")));
        String renewedTokenKey = resolve(exchange("/service/api", CLIENT_IP),
            tokenAuthentication("user", JWTTestUtils.createDummyAPIMLToken("user")));

        assertEquals(firstTokenKey, renewedTokenKey, "A newly issued token must not reset the allowance");
    }

    @Test
    void givenClientCertificateWithCommonNameOfAUser_whenResolve_thenItDoesNotShareTheAllowanceOfThatUser() {
        String tokenKey = resolve(exchange("/service/api", CLIENT_IP), tokenAuthentication("USER", JWTTestUtils.createDummyAPIMLToken("USER")));
        String certificateKey = resolve(exchange("/service/api", CLIENT_IP), x509Authentication("CN=user, OU=Security, O=Zowe, C=US"));

        assertEquals("user:USER", tokenKey);
        assertTrue(certificateKey.startsWith(KeyResolver.CERTIFICATE_PREFIX), certificateKey);
        assertNotEquals(tokenKey, certificateKey,
            "A certificate accepted by the TLS handshake is not mapped to a user, its common name must not select the bucket of that user");
    }

    @Test
    void givenTwoCertificatesWithTheSameCommonName_whenResolve_thenEachHasItsOwnKey() {
        String first = resolve(exchange("/service/api", CLIENT_IP),
            x509Authentication(certificate("CN=user, OU=Security", new byte[]{1, 2, 3})));
        String second = resolve(exchange("/service/api", CLIENT_IP),
            x509Authentication(certificate("CN=user, OU=Security", new byte[]{4, 5, 6})));
        String firstAgain = resolve(exchange("/service/api", CLIENT_IP),
            x509Authentication(certificate("CN=user, OU=Security", new byte[]{1, 2, 3})));

        assertNotEquals(first, second);
        assertEquals(first, firstAgain, "One certificate always resolves to the same key");
    }

    @Test
    void givenCertificateThatCannotBeEncoded_whenResolve_thenKeyIsClientIp() throws CertificateEncodingException {
        X509Certificate certificate = certificate("CN=user, OU=Security");
        when(certificate.getEncoded()).thenThrow(new CertificateEncodingException("broken"));

        String key = resolve(exchange("/service/api", CLIENT_IP), x509Authentication(certificate));

        assertEquals("ip:" + CLIENT_IP, key);
    }

    @Test
    void givenX509Principal_whenResolve_thenKeyIsTheCertificateFingerprint() {
        X509Certificate certificate = certificate("CN=user, OU=Security");
        X509Util.X509Principal principal = new X509Util.X509Principal(certificate, "user");

        String key = resolve(exchange("/service/api", CLIENT_IP),
            UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));

        assertEquals(KeyResolver.certificateKey(certificate), key);
        assertNotEquals("user:USER", key);
    }

    @Test
    void givenTwoDistinctIdentities_whenResolve_thenKeysDiffer() {
        String firstKey = resolve(exchange("/service/api", CLIENT_IP), tokenAuthentication("user", JWTTestUtils.createDummyAPIMLToken("user")));
        String secondKey = resolve(exchange("/service/api", CLIENT_IP), tokenAuthentication("other", JWTTestUtils.createDummyAPIMLToken("other")));

        assertNotEquals(firstKey, secondKey);
    }

    @Test
    void givenEquivalentRepresentationsOfOneIdentity_whenResolve_thenKeysAreNormalizedToTheSameValue() {
        String lowerCase = resolve(exchange("/service/api", CLIENT_IP), tokenAuthentication("user", JWTTestUtils.createDummyAPIMLToken("user")));
        String padded = resolve(exchange("/service/api", CLIENT_IP), tokenAuthentication(" USER ", JWTTestUtils.createDummyAPIMLToken("USER")));

        assertEquals("user:USER", lowerCase);
        assertEquals(lowerCase, padded);
    }

    @Test
    void givenUnverifiedCookie_whenResolve_thenCookieValueCannotSelectABucket() {
        LinkedMultiValueMap<String, HttpCookie> cookies = new LinkedMultiValueMap<>();
        cookies.put(COOKIE_NAME, List.of(new HttpCookie(COOKIE_NAME, "anotherIdentityToken")));
        MockServerHttpRequest request = MockServerHttpRequest.get("/service/api")
            .cookies(cookies)
            .remoteAddress(new InetSocketAddress(CLIENT_IP, 45678))
            .build();

        String key = keyResolver.resolve(MockServerWebExchange.from(request)).block();

        assertEquals("ip:" + CLIENT_IP, key);
        assertFalse(key.contains("anotherIdentityToken"));
    }

    @Test
    void givenClientSuppliedIdentityHeaders_whenResolve_thenHeadersCannotSelectABucket() {
        ServerWebExchange exchange = MockServerWebExchange.from(
            MockServerHttpRequest.get("/service/api")
                .header("X-Forwarded-User", "admin")
                .header("X-Remote-User", "admin")
                .header("X-User", "admin")
                .header("X-Caller", "admin")
                .remoteAddress(new InetSocketAddress(CLIENT_IP, 45678))
                .build()
        );

        String key = keyResolver.resolve(exchange).block();

        assertEquals("ip:" + CLIENT_IP, key);
    }

    @Test
    void givenVerifiedAuthentication_whenResolve_thenOnlyTheValidatedIdentityIsUsed() {
        String validated = resolve(exchange("/service/api", CLIENT_IP), tokenAuthentication("user", JWTTestUtils.createDummyAPIMLToken("user")));

        assertEquals("user:USER", validated);
        assertFalse(validated.contains("eyJ"), "The token itself must never become the key: " + validated);
    }

    @Test
    void givenAnonymousAuthentication_whenResolve_thenKeyIsClientIp() {
        Authentication anonymous = new AnonymousAuthenticationToken("key", "anonymousUser", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS"));

        String key = resolve(exchange("/service/api", CLIENT_IP), anonymous);

        assertEquals("ip:" + CLIENT_IP, key);
    }

    @Test
    void givenNotAuthenticatedAuthentication_whenResolve_thenKeyIsClientIp() {
        Authentication unauthenticated = new UsernamePasswordAuthenticationToken("user", "secret");

        String key = resolve(exchange("/service/api", CLIENT_IP), unauthenticated);

        assertEquals("ip:" + CLIENT_IP, key);
    }

    @Test
    void givenTrustedProxy_whenResolve_thenForwardedClientAddressIsUsed() {
        ReflectionTestUtils.setField(keyResolver, "trustedProxies", "10\\.0\\.0\\..*");
        ServerWebExchange exchange = MockServerWebExchange.from(
            MockServerHttpRequest.get("/service/api")
                .header(KeyResolver.FORWARDED_FOR_HEADER, "203.0.113.7, 10.0.0.5")
                .remoteAddress(new InetSocketAddress("10.0.0.5", 45678))
                .build()
        );

        String key = keyResolver.resolve(exchange).block();

        assertEquals("ip:203.0.113.7", key);
    }

    @Test
    void givenTrustedProxyPatternChanges_whenIsTrustedProxy_thenTheCurrentPatternApplies() {
        ReflectionTestUtils.setField(keyResolver, "trustedProxies", "10\\.0\\.0\\..*");
        assertTrue(keyResolver.isTrustedProxy("10.0.0.5"));
        assertFalse(keyResolver.isTrustedProxy("192.168.0.5"));

        ReflectionTestUtils.setField(keyResolver, "trustedProxies", "192\\.168\\..*");
        assertFalse(keyResolver.isTrustedProxy("10.0.0.5"));
        assertTrue(keyResolver.isTrustedProxy("192.168.0.5"));

        ReflectionTestUtils.setField(keyResolver, "trustedProxies", "");
        assertFalse(keyResolver.isTrustedProxy("192.168.0.5"));
    }

    @Test
    void givenUntrustedPeer_whenResolve_thenForgedForwardedAddressIsIgnored() {
        ReflectionTestUtils.setField(keyResolver, "trustedProxies", "10\\.0\\.0\\..*");
        ServerWebExchange exchange = MockServerWebExchange.from(
            MockServerHttpRequest.get("/service/api")
                .header(KeyResolver.FORWARDED_FOR_HEADER, "203.0.113.7")
                .remoteAddress(new InetSocketAddress("198.51.100.9", 45678))
                .build()
        );

        String key = keyResolver.resolve(exchange).block();

        assertEquals("ip:198.51.100.9", key);
    }

    @Test
    void givenNoClientAddress_whenResolve_thenUnknownClientKeyIsUsed() {
        StepVerifier.create(keyResolver.resolve(exchange("/service/api", null)))
            .assertNext(key -> assertEquals(KeyResolver.UNKNOWN_CLIENT_KEY, key))
            .verifyComplete();

        assertTrue(KeyResolver.isUnauthenticatedKey(KeyResolver.UNKNOWN_CLIENT_KEY));
    }

    @Test
    void givenKeys_whenClassified_thenOnlyTheUnauthenticatedKeyIsReportedAsAnonymous() {
        assertFalse(KeyResolver.isUnauthenticatedKey("user:USER"));
        assertTrue(KeyResolver.isUnauthenticatedKey("ip:198.51.100.9"));
    }

    @Test
    void givenNoSecurityContext_whenCredentialResolverValidatesIdentity_thenKeyIsNormalizedIdentity() {
        CallerIdentityResolver callerIdentityResolver = mock(CallerIdentityResolver.class);
        ServerWebExchange exchange = exchange("/service/api", CLIENT_IP);
        when(callerIdentityResolver.resolve(exchange, "discoverableclient")).thenReturn(Mono.just(" user "));
        keyResolver = new KeyResolver(callerIdentityResolver);

        String key = keyResolver.resolve(exchange, "discoverableclient").block();

        assertEquals("user:USER", key);
    }

    @Test
    void givenCredentialResolverValidatesIdentity_whenSecurityContextAlsoHasPrincipal_thenCredentialIdentityIsUsed() {
        CallerIdentityResolver callerIdentityResolver = mock(CallerIdentityResolver.class);
        ServerWebExchange exchange = exchange("/service/api", CLIENT_IP);
        when(callerIdentityResolver.resolve(exchange, "discoverableclient")).thenReturn(Mono.just("mappedUser"));
        keyResolver = new KeyResolver(callerIdentityResolver);
        SecurityContext context = new SecurityContextImpl(tokenAuthentication("user", JWTTestUtils.createDummyAPIMLToken("user")));

        String key = keyResolver.resolve(exchange, "discoverableclient")
            .contextWrite(ReactiveSecurityContextHolder.withSecurityContext(Mono.just(context)))
            .block();

        assertEquals("user:MAPPEDUSER", key, "The validated credential identity is the same identity the authentication scheme resolves to");
    }

    @Test
    void givenCredentialResolverValidatesNothing_whenSecurityContextHasPrincipal_thenSecurityPrincipalIsUsed() {
        CallerIdentityResolver callerIdentityResolver = mock(CallerIdentityResolver.class);
        ServerWebExchange exchange = exchange("/service/api", CLIENT_IP);
        when(callerIdentityResolver.resolve(exchange, "discoverableclient")).thenReturn(Mono.empty());
        keyResolver = new KeyResolver(callerIdentityResolver);

        String key = keyResolver.resolve(exchange, "discoverableclient")
            .contextWrite(ReactiveSecurityContextHolder.withSecurityContext(
                Mono.just(new SecurityContextImpl(tokenAuthentication("user", JWTTestUtils.createDummyAPIMLToken("user"))))))
            .block();

        assertEquals("user:USER", key);
    }

    @Test
    void givenCredentialResolverValidatesNothing_whenResolve_thenKeyIsClientIp() {
        CallerIdentityResolver callerIdentityResolver = mock(CallerIdentityResolver.class);
        ServerWebExchange exchange = exchange("/service/api", CLIENT_IP);
        when(callerIdentityResolver.resolve(exchange, "discoverableclient")).thenReturn(Mono.empty());
        keyResolver = new KeyResolver(callerIdentityResolver);

        String key = keyResolver.resolve(exchange, "discoverableclient").block();

        assertEquals("ip:" + CLIENT_IP, key);
    }

    @Test
    void givenCredentialResolverReturnsBlankIdentity_whenResolve_thenKeyIsClientIp() {
        CallerIdentityResolver callerIdentityResolver = mock(CallerIdentityResolver.class);
        ServerWebExchange exchange = exchange("/service/api", CLIENT_IP);
        when(callerIdentityResolver.resolve(exchange, "discoverableclient")).thenReturn(Mono.just(" "));
        keyResolver = new KeyResolver(callerIdentityResolver);

        String key = keyResolver.resolve(exchange, "discoverableclient").block();

        assertEquals("ip:" + CLIENT_IP, key);
    }

    @Test
    void givenCredentialResolverFails_whenResolve_thenKeyIsClientIp() {
        CallerIdentityResolver callerIdentityResolver = mock(CallerIdentityResolver.class);
        ServerWebExchange exchange = exchange("/service/api", CLIENT_IP);
        when(callerIdentityResolver.resolve(exchange, "discoverableclient"))
            .thenReturn(Mono.error(new IllegalStateException("Authentication service failure")));
        keyResolver = new KeyResolver(callerIdentityResolver);

        String key = keyResolver.resolve(exchange, "discoverableclient").block();

        assertEquals("ip:" + CLIENT_IP, key);
    }

    @Nested
    class ForwardedForChain {

        private static final String TRUSTED_PATTERN = "10\\.0\\.0\\..*|fd00:.*";

        private String resolveWith(String peer, String... forwardedForLines) {
            ReflectionTestUtils.setField(keyResolver, "trustedProxies", TRUSTED_PATTERN);
            MockServerHttpRequest.BaseBuilder<?> request = MockServerHttpRequest.get("/service/api")
                .remoteAddress(new InetSocketAddress(peer, 45678));
            for (String line : forwardedForLines) {
                request.header(KeyResolver.FORWARDED_FOR_HEADER, line);
            }
            return keyResolver.resolve(MockServerWebExchange.from(request.build())).block();
        }

        static Stream<Arguments> chains() {
            return Stream.of(
                // spoofed leftmost entries are ignored, the entry appended by the trusted proxy wins
                Arguments.of("single trusted proxy appends the client", "10.0.0.5", new String[]{"203.0.113.7"}, "ip:203.0.113.7"),
                Arguments.of("client-supplied leftmost entry is ignored", "10.0.0.5", new String[]{"1.1.1.1, 203.0.113.7"}, "ip:203.0.113.7"),
                Arguments.of("rotating the spoofed entry keeps the key", "10.0.0.5", new String[]{"2.2.2.2, 203.0.113.7"}, "ip:203.0.113.7"),
                Arguments.of("spoofed trusted-looking entry in front", "10.0.0.5", new String[]{"10.0.0.9, 203.0.113.7"}, "ip:203.0.113.7"),
                // several trusted hops
                Arguments.of("multiple trusted hops", "10.0.0.5", new String[]{"6.6.6.6, 203.0.113.7, 10.0.0.7, 10.0.0.6"}, "ip:203.0.113.7"),
                Arguments.of("header split in several lines", "10.0.0.5", new String[]{"6.6.6.6", "203.0.113.7, 10.0.0.7", "10.0.0.6"}, "ip:203.0.113.7"),
                // all hops trusted
                Arguments.of("all trusted, leftmost is used", "10.0.0.5", new String[]{"10.0.0.9, 10.0.0.7, 10.0.0.6"}, "ip:10.0.0.9"),
                Arguments.of("single trusted entry", "10.0.0.5", new String[]{"10.0.0.9"}, "ip:10.0.0.9"),
                // no or empty header
                Arguments.of("no header", "10.0.0.5", new String[]{}, "ip:10.0.0.5"),
                Arguments.of("blank header", "10.0.0.5", new String[]{"  "}, "ip:10.0.0.5"),
                Arguments.of("only commas", "10.0.0.5", new String[]{" , ,"}, "ip:10.0.0.5"),
                // blank and garbage entries
                Arguments.of("blank entries are skipped", "10.0.0.5", new String[]{"203.0.113.7, , 10.0.0.6, "}, "ip:203.0.113.7"),
                Arguments.of("garbage entry stops the walk at the nearest trusted hop", "10.0.0.5", new String[]{"203.0.113.7, <script>, 10.0.0.6"}, "ip:10.0.0.6"),
                Arguments.of("garbage entry from the proxy falls back to the peer", "10.0.0.5", new String[]{"203.0.113.7, unknown"}, "ip:10.0.0.5"),
                Arguments.of("host name entry is not resolved", "10.0.0.5", new String[]{"example.com"}, "ip:10.0.0.5"),
                Arguments.of("unterminated bracket", "10.0.0.5", new String[]{"[2001:db8::1"}, "ip:10.0.0.5"),
                // ports and IPv6
                Arguments.of("IPv4 with port", "10.0.0.5", new String[]{"203.0.113.7:51234"}, "ip:203.0.113.7"),
                Arguments.of("IPv6 client", "10.0.0.5", new String[]{"6.6.6.6, 2001:db8::1"}, "ip:2001:db8:0:0:0:0:0:1"),
                Arguments.of("IPv6 client with port", "10.0.0.5", new String[]{"[2001:db8::1]:51234"}, "ip:2001:db8:0:0:0:0:0:1"),
                Arguments.of("IPv6 trusted hop", "10.0.0.5", new String[]{"203.0.113.7, fd00::1"}, "ip:203.0.113.7"),
                Arguments.of("IPv6 trusted peer", "fd00::2", new String[]{"6.6.6.6, 2001:db8::1"}, "ip:2001:db8:0:0:0:0:0:1"),
                // untrusted peer
                Arguments.of("untrusted peer ignores the header", "198.51.100.9", new String[]{"203.0.113.7"}, "ip:198.51.100.9"),
                Arguments.of("untrusted peer ignores a trusted-looking entry", "198.51.100.9", new String[]{"10.0.0.5"}, "ip:198.51.100.9")
            );
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("chains")
        void whenResolve_thenClientIsTheFirstUntrustedEntryFromTheRight(String name, String peer, String[] header, String expectedKey) {
            assertEquals(expectedKey, resolveWith(peer, header));
        }

        @Test
        void givenNoTrustedProxyPattern_whenResolve_thenHeaderIsIgnored() {
            ReflectionTestUtils.setField(keyResolver, "trustedProxies", "");
            ServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/service/api")
                    .header(KeyResolver.FORWARDED_FOR_HEADER, "203.0.113.7")
                    .remoteAddress(new InetSocketAddress("10.0.0.5", 45678))
                    .build()
            );

            assertEquals("ip:10.0.0.5", keyResolver.resolve(exchange).block());
        }

        @Test
        void givenPeerIsAdditionalRegistrationGateway_whenResolve_thenForwardedClientIsUsed() {
            AdditionalRegistrationGatewayRegistry registry = new AdditionalRegistrationGatewayRegistry();
            registry.getAdditionalGatewayIpAddressesReference().set(Set.of("192.0.2.10"));
            keyResolver = new KeyResolver((exchange, serviceId) -> Mono.empty(), registry);
            ReflectionTestUtils.setField(keyResolver, "trustedProxies", "");
            ServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/service/api")
                    .header(KeyResolver.FORWARDED_FOR_HEADER, "6.6.6.6, 203.0.113.7")
                    .remoteAddress(new InetSocketAddress("192.0.2.10", 45678))
                    .build()
            );

            assertEquals("ip:203.0.113.7", keyResolver.resolve(exchange).block());
        }

        @Test
        void givenAdditionalRegistrationGatewayInTheChain_whenResolve_thenItIsSkippedLikeATrustedProxy() {
            AdditionalRegistrationGatewayRegistry registry = new AdditionalRegistrationGatewayRegistry();
            registry.getAdditionalGatewayIpAddressesReference().set(Set.of("192.0.2.10"));
            keyResolver = new KeyResolver((exchange, serviceId) -> Mono.empty(), registry);
            ReflectionTestUtils.setField(keyResolver, "trustedProxies", TRUSTED_PATTERN);
            ServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/service/api")
                    .header(KeyResolver.FORWARDED_FOR_HEADER, "6.6.6.6, 203.0.113.7, 192.0.2.10")
                    .remoteAddress(new InetSocketAddress("10.0.0.5", 45678))
                    .build()
            );

            assertEquals("ip:203.0.113.7", keyResolver.resolve(exchange).block());
        }

        @Test
        void givenPeerNotInAdditionalRegistrations_whenResolve_thenHeaderIsIgnored() {
            AdditionalRegistrationGatewayRegistry registry = new AdditionalRegistrationGatewayRegistry();
            registry.getAdditionalGatewayIpAddressesReference().set(Set.of("192.0.2.10"));
            keyResolver = new KeyResolver((exchange, serviceId) -> Mono.empty(), registry);
            ReflectionTestUtils.setField(keyResolver, "trustedProxies", "");
            ServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/service/api")
                    .header(KeyResolver.FORWARDED_FOR_HEADER, "203.0.113.7")
                    .remoteAddress(new InetSocketAddress("192.0.2.11", 45678))
                    .build()
            );

            assertEquals("ip:192.0.2.11", keyResolver.resolve(exchange).block());
        }

        @ParameterizedTest
        @CsvSource(delimiter = '|', value = {
            "203.0.113.7|203.0.113.7",
            "203.0.113.7:80|203.0.113.7",
            "2001:db8::1|2001:db8:0:0:0:0:0:1",
            "[2001:db8::1]|2001:db8:0:0:0:0:0:1",
            "[2001:db8::1]:443|2001:db8:0:0:0:0:0:1"
        })
        void givenAddressEntry_whenParsed_thenCanonicalAddressIsReturned(String entry, String expected) {
            assertEquals(expected, KeyResolver.parseAddress(entry));
        }

        @ParameterizedTest
        @ValueSource(strings = {"unknown", "example.com", "[::1", "999.1.1.1", "1.2.3", "_hidden", "1.2.3.4:5:6"})
        void givenNotAnAddress_whenParsed_thenNullIsReturned(String entry) {
            assertNull(KeyResolver.parseAddress(entry));
        }

    }


}
