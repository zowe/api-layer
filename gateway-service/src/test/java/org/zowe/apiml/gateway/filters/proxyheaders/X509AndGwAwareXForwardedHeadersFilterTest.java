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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.SslInfo;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.zowe.apiml.message.yaml.YamlMessageServiceInstance;
import org.zowe.apiml.security.HttpsConfig;

import java.io.FileInputStream;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.regex.PatternSyntaxException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.zowe.apiml.gateway.filters.proxyheaders.X509AndGwAwareXForwardedHeadersFilter.FORWARDED_HEADER;
import static org.zowe.apiml.gateway.filters.proxyheaders.X509AndGwAwareXForwardedHeadersFilter.X_FORWARDED_FOR_HEADER;
import static org.zowe.apiml.gateway.filters.proxyheaders.X509AndGwAwareXForwardedHeadersFilter.X_FORWARDED_HOST_HEADER;
import static org.zowe.apiml.gateway.filters.proxyheaders.X509AndGwAwareXForwardedHeadersFilter.X_FORWARDED_PORT_HEADER;
import static org.zowe.apiml.gateway.filters.proxyheaders.X509AndGwAwareXForwardedHeadersFilter.X_FORWARDED_PREFIX_HEADER;
import static org.zowe.apiml.gateway.filters.proxyheaders.X509AndGwAwareXForwardedHeadersFilter.X_FORWARDED_PROTO_HEADER;

/**
 * Unit coverage of the trust decision of {@link X509AndGwAwareXForwardedHeadersFilter}: forged
 * X-Forwarded-* / Forwarded headers must be stripped unless the request comes from a configured
 * trusted proxy, from a gateway registered through additional registration, or is authenticated
 * by the gateway's own certificate.
 */
class X509AndGwAwareXForwardedHeadersFilterTest {

    private static final String TRUSTED_PROXIES_PATTERN = "6\\.6\\.6\\.6";
    private static final String TRUSTED_PROXY_ADDRESS = "6.6.6.6";
    private static final String UNTRUSTED_ADDRESS = "1.2.3.4";
    private static final String ADDITIONAL_GATEWAY_ADDRESS = "7.7.7.7";
    private static final String TRUSTED_PROXIES_WARNING_NUMBER = "ZWEAG725W";

    private static final String REQUEST_URL = "https://localhost:40985/service/api/v1/test";
    private static final String FORGED_FOR = "1.1.1.1";
    private static final String FORGED_PREFIX = "/forged";
    private static final String FORWARDED_VALUE = "for=1.1.1.1;prefix=/forged";

    private static X509Certificate gatewayCertificate;
    private static X509Certificate otherCertificate;

    @BeforeAll
    static void loadCertificates() throws Exception {
        YamlMessageServiceInstance.getInstance().loadMessages("/gateway-log-messages.yml");
        gatewayCertificate = loadCertificate("../keystore/service/service.keystore.p12", "localhost");
        otherCertificate = loadCertificate("../keystore/client/client-certs.p12", "apimtst");
    }

    private static X509Certificate loadCertificate(String keyStorePath, String alias) throws Exception {
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        try (InputStream inputStream = new FileInputStream(keyStorePath)) {
            keyStore.load(inputStream, "password".toCharArray());
        }
        return (X509Certificate) keyStore.getCertificate(alias);
    }

    private static X509AndGwAwareXForwardedHeadersFilter filter(String trustedProxies, Set<String> additionalGatewayIps) throws Exception {
        AdditionalRegistrationGatewayRegistry registry = new AdditionalRegistrationGatewayRegistry();
        registry.getAdditionalGatewayIpAddressesReference().set(additionalGatewayIps);
        HttpsConfig httpsConfig = HttpsConfig.builder()
            .keyStore("../keystore/service/service.keystore.p12")
            .keyStorePassword("password".toCharArray())
            .keyPassword("password".toCharArray())
            .keyAlias("localhost")
            .build();
        return new X509AndGwAwareXForwardedHeadersFilter(httpsConfig, trustedProxies, registry);
    }

    private static MockServerWebExchange exchange(String remoteAddress, X509Certificate peerCertificate, boolean withSpoofedHeaders) {
        MockServerHttpRequest.BaseBuilder<?> builder = MockServerHttpRequest.get(REQUEST_URL)
            .header("X-Custom", "kept");
        if (withSpoofedHeaders) {
            builder.header(X_FORWARDED_FOR_HEADER, FORGED_FOR)
                .header(X_FORWARDED_PREFIX_HEADER, FORGED_PREFIX)
                .header(X_FORWARDED_HOST_HEADER, "forged.example.com")
                .header(X_FORWARDED_PROTO_HEADER, "http")
                .header(X_FORWARDED_PORT_HEADER, "666")
                .header(FORWARDED_HEADER, FORWARDED_VALUE);
        }
        if (remoteAddress != null) {
            builder.remoteAddress(new InetSocketAddress(remoteAddress, 0));
        }
        if (peerCertificate != null) {
            SslInfo sslInfo = mock(SslInfo.class);
            when(sslInfo.getPeerCertificates()).thenReturn(new X509Certificate[]{peerCertificate});
            builder.sslInfo(sslInfo);
        }
        return MockServerWebExchange.from(builder.build());
    }

    private static HttpHeaders apply(X509AndGwAwareXForwardedHeadersFilter filter, MockServerWebExchange exchange) {
        HttpHeaders input = new HttpHeaders();
        exchange.getRequest().getHeaders().forEach(input::addAll);
        return filter.filter(input, exchange);
    }

    @Test
    void whenNoForwardedHeaders_thenHeadersAreCreatedFromRemoteAddress() throws Exception {
        MockServerWebExchange exchange = exchange(UNTRUSTED_ADDRESS, null, false);

        HttpHeaders headers = apply(filter(null, Collections.emptySet()), exchange);

        assertEquals(UNTRUSTED_ADDRESS, headers.getFirst(X_FORWARDED_FOR_HEADER));
        assertEquals("localhost:40985", headers.getFirst(X_FORWARDED_HOST_HEADER));
        assertEquals("https", headers.getFirst(X_FORWARDED_PROTO_HEADER));
        assertEquals("40985", headers.getFirst(X_FORWARDED_PORT_HEADER));
        assertNull(headers.getFirst(X_FORWARDED_PREFIX_HEADER));
        assertNull(headers.getFirst(FORWARDED_HEADER));
    }

    @Test
    void whenSpoofedHeadersFromUntrustedClient_thenHeadersAreStrippedAndRegenerated() throws Exception {
        MockServerWebExchange exchange = exchange(UNTRUSTED_ADDRESS, null, true);

        HttpHeaders headers = apply(filter(null, Collections.emptySet()), exchange);

        assertNull(headers.getFirst(X_FORWARDED_FOR_HEADER));
        assertNull(headers.getFirst(X_FORWARDED_PREFIX_HEADER));
        assertNull(headers.getFirst(FORWARDED_HEADER));
        assertEquals("localhost:40985", headers.getFirst(X_FORWARDED_HOST_HEADER));
        assertEquals("https", headers.getFirst(X_FORWARDED_PROTO_HEADER));
        assertEquals("40985", headers.getFirst(X_FORWARDED_PORT_HEADER));
        assertEquals("kept", headers.getFirst("X-Custom"));
    }

    @Test
    void whenSpoofedHeadersFromUnknownRemoteAddress_thenHeadersAreStripped() throws Exception {
        MockServerWebExchange exchange = exchange(null, null, true);

        HttpHeaders headers = apply(filter(TRUSTED_PROXIES_PATTERN, Collections.emptySet()), exchange);

        assertNull(headers.getFirst(X_FORWARDED_FOR_HEADER));
        assertNull(headers.getFirst(X_FORWARDED_PREFIX_HEADER));
        assertNull(headers.getFirst(FORWARDED_HEADER));
        assertEquals("localhost:40985", headers.getFirst(X_FORWARDED_HOST_HEADER));
    }

    @Test
    void whenSpoofedHeadersFromTrustedProxy_thenHeadersAreForwarded() throws Exception {
        MockServerWebExchange exchange = exchange(TRUSTED_PROXY_ADDRESS, null, true);

        HttpHeaders headers = apply(filter(TRUSTED_PROXIES_PATTERN, Collections.emptySet()), exchange);

        assertEquals(FORGED_FOR + "," + TRUSTED_PROXY_ADDRESS, headers.getFirst(X_FORWARDED_FOR_HEADER));
        assertEquals(FORGED_PREFIX, headers.getFirst(X_FORWARDED_PREFIX_HEADER));
        assertEquals(FORWARDED_VALUE, headers.getFirst(FORWARDED_HEADER));
    }

    @Test
    void whenSpoofedHeadersFromTrustedGatewayCertificate_thenHeadersAreForwarded() throws Exception {
        MockServerWebExchange exchange = exchange(UNTRUSTED_ADDRESS, gatewayCertificate, true);

        HttpHeaders headers = apply(filter(null, Collections.emptySet()), exchange);

        assertEquals(FORGED_FOR + "," + UNTRUSTED_ADDRESS, headers.getFirst(X_FORWARDED_FOR_HEADER));
        assertEquals(FORGED_PREFIX, headers.getFirst(X_FORWARDED_PREFIX_HEADER));
    }

    @Test
    void whenSpoofedHeadersFromUntrustedCertificate_thenHeadersAreStripped() throws Exception {
        MockServerWebExchange exchange = exchange(UNTRUSTED_ADDRESS, otherCertificate, true);

        HttpHeaders headers = apply(filter(null, Collections.emptySet()), exchange);

        assertNull(headers.getFirst(X_FORWARDED_FOR_HEADER));
        assertNull(headers.getFirst(X_FORWARDED_PREFIX_HEADER));
        assertNull(headers.getFirst(FORWARDED_HEADER));
    }

    @Test
    void whenSpoofedHeadersFromAdditionalGateway_thenHeadersAreForwarded() throws Exception {
        MockServerWebExchange exchange = exchange(ADDITIONAL_GATEWAY_ADDRESS, null, true);

        HttpHeaders headers = apply(filter(null, Set.of(ADDITIONAL_GATEWAY_ADDRESS)), exchange);

        assertEquals(FORGED_FOR + "," + ADDITIONAL_GATEWAY_ADDRESS, headers.getFirst(X_FORWARDED_FOR_HEADER));
        assertEquals(FORGED_PREFIX, headers.getFirst(X_FORWARDED_PREFIX_HEADER));
    }

    @Test
    void whenTrustedProxiesPatternAcceptsEveryClient_thenStartupWarnsAboutIt() throws Exception {
        assertEveryClientWarning(".*");
    }

    @ParameterizedTest
    @ValueSource(strings = {".+", "\\S+", ".{1,}"})
    void whenTrustedProxiesPatternAcceptsEveryNonEmptyClientAddress_thenStartupWarnsAboutIt(String trustedProxies)
        throws Exception {
        assertEveryClientWarning(trustedProxies);
    }

    @ParameterizedTest
    @ValueSource(strings = {"6\\.6\\.6\\.6", "10\\.0\\.0\\.1|10\\.0\\.0\\.2", "10\\..*"})
    void whenTrustedProxiesPatternDoesNotAcceptEveryClient_thenNoEveryClientWarning(String trustedProxies)
        throws Exception {
        assertTrue(filterLoggingWarnings(trustedProxies).isEmpty(), trustedProxies);
    }

    private static void assertEveryClientWarning(String trustedProxies) throws Exception {
        List<ILoggingEvent> warnings = filterLoggingWarnings(trustedProxies);

        assertEquals(1, warnings.size(), trustedProxies);
        String text = warnings.get(0).getFormattedMessage();
        assertTrue(text.startsWith(TRUSTED_PROXIES_WARNING_NUMBER), text);
        assertTrue(text.contains("pattern '" + trustedProxies + "'"), text);
        assertTrue(text.contains("matches every client address"), text);
    }

    @Test
    void whenTrustedProxiesPatternIsAnAllowList_thenNoEveryClientWarning() throws Exception {
        assertTrue(filterLoggingWarnings(TRUSTED_PROXIES_PATTERN).isEmpty());
        assertTrue(filterLoggingWarnings(null).isEmpty());
        assertTrue(filterLoggingWarnings("").isEmpty());
    }

    @Test
    void whenTrustedProxiesPatternIsNotAValidRegex_thenConstructionFailsNamingTheProperty() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
            () -> filter("10.0.0.[", Collections.emptySet()));

        assertTrue(error.getMessage().contains("apiml.security.forwardHeader.trustedProxies"), error.getMessage());
        assertTrue(error.getMessage().contains("10.0.0.["), error.getMessage());
        assertInstanceOf(PatternSyntaxException.class, error.getCause());
    }

    /** Builds the filter and returns the WARN events that construction logged for it. */
    private static List<ILoggingEvent> filterLoggingWarnings(String trustedProxies) throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(X509AndGwAwareXForwardedHeadersFilter.class);
        ListAppender<ILoggingEvent> events = new ListAppender<>();
        events.start();
        logger.addAppender(events);
        try {
            filter(trustedProxies, Collections.emptySet());
        } finally {
            logger.detachAppender(events);
        }
        return events.list.stream()
            .filter(event -> event.getLevel() == Level.WARN)
            .toList();
    }

}
