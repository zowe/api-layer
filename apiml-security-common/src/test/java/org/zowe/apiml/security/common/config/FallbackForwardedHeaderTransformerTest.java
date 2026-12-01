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

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.boot.web.server.ForwardedRequestHeaders.Naming;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.Environment;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ResourceLoader;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;

import java.net.InetSocketAddress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FallbackForwardedHeaderTransformerTest {

    private static final String GATEWAY_URL = "http://localhost:10010/gateway/api/v1/auth/query";
    private static final int LISTENER_PORT = 10010;

    private final FallbackForwardedHeaderTransformer transformer =
        new FallbackForwardedHeaderTransformer(Naming.X_FORWARDED, false);

    @Test
    void adaptsSchemeAndForAddressFromStandardHeaderWhenPrimaryFamilyIsSilent() {
        var request = MockServerHttpRequest.get("http://localhost:10010/gateway/api/v1/auth/query")
            .header("Forwarded", "for=192.0.2.43;proto=https").build();

        var result = transformer.apply(request);

        assertEquals("https", result.getURI().getScheme());
        assertEquals("192.0.2.43", result.getRemoteAddress().getHostString());
        assertNull(result.getHeaders().getFirst("Forwarded"));
    }

    @Test
    void adaptsHostAndPortFromStandardHeader() {
        var request = MockServerHttpRequest.get("http://localhost/gateway/api/v1/auth/query")
            .header("Forwarded", "host=proxy.example.org:8443;proto=https").build();

        var result = transformer.apply(request);

        assertEquals("https", result.getURI().getScheme());
        assertEquals("proxy.example.org", result.getURI().getHost());
        assertEquals(8443, result.getURI().getPort());
    }

    @Test
    void leavesLocalAddressUntouchedWhenByAddressCarriesNoPort() {
        var request = MockServerHttpRequest.get(GATEWAY_URL)
            .header("Forwarded", "for=192.0.2.43;by=192.0.2.9;proto=https")
            .localAddress(new InetSocketAddress("0.0.0.0", LISTENER_PORT))
            .build();

        var result = transformer.apply(request);

        assertEquals("https", result.getURI().getScheme());
        assertEquals("0.0.0.0", result.getLocalAddress().getHostString());
        assertEquals(LISTENER_PORT, result.getLocalAddress().getPort());
    }

    @Test
    void leavesLocalAddressUntouchedWhenByAddressCarriesExplicitPort() {
        var request = MockServerHttpRequest.get(GATEWAY_URL)
            .header("Forwarded", "by=192.0.2.9:8443;proto=https")
            .localAddress(new InetSocketAddress("0.0.0.0", LISTENER_PORT))
            .build();

        var result = transformer.apply(request);

        assertEquals("0.0.0.0", result.getLocalAddress().getHostString());
        assertEquals(LISTENER_PORT, result.getLocalAddress().getPort());
    }

    @Test
    void leavesLocalAddressUntouchedForPortlessIpv6ByAddress() {
        var request = MockServerHttpRequest.get(GATEWAY_URL)
            .header("Forwarded", "by=\"[2001:db8::1]\";proto=https")
            .localAddress(new InetSocketAddress("0.0.0.0", LISTENER_PORT))
            .build();

        var result = transformer.apply(request);

        assertEquals("0.0.0.0", result.getLocalAddress().getHostString());
        assertEquals(LISTENER_PORT, result.getLocalAddress().getPort());
    }

    @Test
    void leavesMissingLocalAddressMissingWhenByAddressIsPresent() {
        var request = MockServerHttpRequest.get(GATEWAY_URL)
            .header("Forwarded", "by=192.0.2.9;proto=https")
            .build();

        var result = transformer.apply(request);

        assertNull(result.getLocalAddress());
    }

    @Test
    void keepsLocalAddressWithoutByParameter() {
        var request = MockServerHttpRequest.get(GATEWAY_URL)
            .header("Forwarded", "for=192.0.2.43;proto=https")
            .localAddress(new InetSocketAddress("10.0.0.5", LISTENER_PORT))
            .build();

        var result = transformer.apply(request);

        assertEquals("10.0.0.5", result.getLocalAddress().getHostString());
        assertEquals(LISTENER_PORT, result.getLocalAddress().getPort());
    }

    @Test
    void usesFirstForwardedElementLikeFrameworkRfc7239Mode() {
        var request = MockServerHttpRequest.get("http://localhost/")
            .header("Forwarded", "for=10.0.0.1;proto=http, for=10.0.0.2;proto=https").build();

        var result = transformer.apply(request);

        assertEquals("http", result.getURI().getScheme());
    }

    @Test
    void keepsPrimaryFamilySchemeEvenWhenItIsNotHttps() {
        var request = MockServerHttpRequest.get("http://localhost/")
            .header("X-Forwarded-Proto", "http")
            .header("Forwarded", "proto=https").build();

        var result = transformer.apply(request);

        assertEquals("http", result.getURI().getScheme());
        assertNull(result.getHeaders().getFirst("Forwarded"));
    }

    @Test
    void doesNotMixFamiliesWhenPrimaryFamilyCarriesOnlyClientAddress() {
        var request = MockServerHttpRequest.get("http://localhost/")
            .header("X-Forwarded-For", "10.1.2.3")
            .header("Forwarded", "proto=https").build();

        var result = transformer.apply(request);

        assertEquals("http", result.getURI().getScheme());
        assertEquals("10.1.2.3", result.getRemoteAddress().getHostString());
    }

    @Test
    void recognizesPrimaryFamilyHeadersRegardlessOfCase() {
        var request = MockServerHttpRequest.get("http://localhost/")
            .header("x-forwarded-proto", "http")
            .header("Forwarded", "proto=https").build();

        var result = transformer.apply(request);

        assertEquals("http", result.getURI().getScheme());
    }

    @Test
    void recognizesStandardHeaderRegardlessOfCase() {
        // HTTP/2 delivers lowercased header field names; containsHeader and
        // getFirst are case-insensitive only as far as the backing map of the
        // server adapter - Netty's adapter and the mock both keep them that way.
        var request = MockServerHttpRequest.get("http://localhost/")
            .header("forwarded", "proto=https").build();

        var result = transformer.apply(request);

        assertEquals("https", result.getURI().getScheme());
        assertNull(result.getHeaders().getFirst("Forwarded"));
    }

    @Test
    void leavesMalformedStandardHeaderUnprocessedButStripped() {
        var request = MockServerHttpRequest.get("http://localhost/")
            .header("Forwarded", "!!!not-a-valid-element").build();

        var result = transformer.apply(request);

        assertEquals("http", result.getURI().getScheme());
        assertNull(result.getHeaders().getFirst("Forwarded"));
    }

    @Test
    void delegatesToPrimaryFamilyWhenNoStandardHeaderIsPresent() {
        var request = MockServerHttpRequest.get("http://localhost/")
            .header("X-Forwarded-Proto", "https").build();

        var result = transformer.apply(request);

        assertEquals("https", result.getURI().getScheme());
    }

    @Test
    void returnsRequestUnchangedWithoutAnyForwardedHeaders() {
        var request = MockServerHttpRequest.get("https://localhost/").build();

        var result = transformer.apply(request);

        assertEquals(request.getURI(), result.getURI());
        assertEquals(request.getSslInfo(), result.getSslInfo());
    }

    @Test
    void appliesStandardHeaderEvenWhenPrimaryFamilyIsPresentUnderStandardNaming() {
        var standardNamingTransformer = new FallbackForwardedHeaderTransformer(Naming.RFC_7239, false);
        var request = MockServerHttpRequest.get("http://localhost/")
            .header("X-Forwarded-Proto", "http")
            .header("Forwarded", "proto=https").build();

        var result = standardNamingTransformer.apply(request);

        assertEquals("https", result.getURI().getScheme());
    }

    @Test
    void wiresUseForwardedPrefixThroughToPrimaryFamilyProcessing() {
        var prefixTransformer = new FallbackForwardedHeaderTransformer(Naming.X_FORWARDED, true);
        var request = MockServerHttpRequest.get("http://localhost/gateway/api/v1/auth/query")
            .header("X-Forwarded-Proto", "https")
            .header("X-Forwarded-Prefix", "/prefix").build();

        var result = prefixTransformer.apply(request);

        assertTrue(result.getURI().getPath().startsWith("/prefix/"));
        assertEquals("https", result.getURI().getScheme());
    }

    @Test
    void readsNamingAndPrefixFromServerProperties() {
        var defaultProperties = new ServerProperties();
        var fromDefaults = new FallbackForwardedHeaderTransformer(defaultProperties);
        var request = MockServerHttpRequest.get("http://localhost/")
            .header("X-Forwarded-Proto", "http")
            .header("Forwarded", "proto=https").build();

        assertEquals("http", fromDefaults.apply(request).getURI().getScheme());

        var standardProperties = new ServerProperties();
        standardProperties.getRequest().getHeader().getForwarded().setNaming(Naming.RFC_7239);
        var fromStandardProperties = new FallbackForwardedHeaderTransformer(standardProperties);

        assertEquals("https", fromStandardProperties.apply(request).getURI().getScheme());

        var prefixedProperties = new ServerProperties();
        prefixedProperties.getRequest().getHeader().getForwarded().setUsePrefix(true);
        var prefixedTransformer = new FallbackForwardedHeaderTransformer(prefixedProperties);
        var prefixedRequest = MockServerHttpRequest.get("http://localhost/gateway/api/v1/auth/query")
            .header("X-Forwarded-Proto", "https")
            .header("X-Forwarded-Prefix", "/prefix").build();

        assertTrue(prefixedTransformer.apply(prefixedRequest).getURI().getPath().startsWith("/prefix/"));
    }

    @Test
    void strategyConditionMatchesCurrentProperty() {
        var environment = new MockEnvironment()
            .withProperty(ForwardedHeaderStrategyCondition.CURRENT_PROPERTY, "framework");
        assertTrue(evaluateCondition(environment));
    }

    @Test
    void strategyConditionMatchesDeprecatedProperty() {
        var environment = new MockEnvironment()
            .withProperty(ForwardedHeaderStrategyCondition.DEPRECATED_PROPERTY, "framework");
        assertTrue(evaluateCondition(environment));
    }

    @Test
    void strategyConditionRejectsOtherStrategies() {
        var currentPropertySetToNone = new MockEnvironment()
            .withProperty(ForwardedHeaderStrategyCondition.CURRENT_PROPERTY, "none");
        assertFalse(evaluateCondition(currentPropertySetToNone));

        var deprecatedPropertySetToNative = new MockEnvironment()
            .withProperty(ForwardedHeaderStrategyCondition.DEPRECATED_PROPERTY, "native");
        assertFalse(evaluateCondition(deprecatedPropertySetToNative));
    }

    @Test
    void strategyConditionRejectsMissingProperty() {
        assertFalse(evaluateCondition(new StandardEnvironment()));
    }

    private boolean evaluateCondition(Environment environment) {
        var condition = new ForwardedHeaderStrategyCondition();
        var context = new ConditionContext() {
            @Override
            public BeanDefinitionRegistry getRegistry() {
                return null;
            }

            @Override
            public ConfigurableListableBeanFactory getBeanFactory() {
                return null;
            }

            @Override
            public ClassLoader getClassLoader() {
                return null;
            }

            @Override
            public Environment getEnvironment() {
                return environment;
            }

            @Override
            public ResourceLoader getResourceLoader() {
                return null;
            }
        };
        return condition.matches(context, null);
    }

}
