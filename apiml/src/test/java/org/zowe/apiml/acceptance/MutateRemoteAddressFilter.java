/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.acceptance;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;

import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Test-only helper that replaces the remote address of the incoming request, so the tests can
 * exercise the trusted proxy evaluation of the X-Forwarded-* headers from a fixed IP address
 * (the test client always connects from the loopback interface).
 */
@TestConfiguration
@Profile(AbstractXForwardedHeadersTest.PROXY_TEST_PROFILE)
public class MutateRemoteAddressFilter {

    private final String originalProxyAddress;
    private final AtomicReference<String> proxyAddressReference;

    public MutateRemoteAddressFilter(@Value("${test.proxyAddress}") String proxyAddress) {
        this.originalProxyAddress = proxyAddress;
        this.proxyAddressReference = new AtomicReference<>(proxyAddress);
    }

    // A helper filter for tests only that will replace the remote address host in the request so it will appear to come from a remote proxy.
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    WebFilter mutateWebExchangeAddress() {
        return (exchange, chain) -> {
            ServerWebExchange exchangeFromProxy = exchange.mutate().request(
                exchange.getRequest().mutate()
                    .remoteAddress(new InetSocketAddress(proxyAddressReference.get(), 0))
                    .build()
            ).build();
            return chain.filter(exchangeFromProxy);
        };
    }

    public void setProxyAddress(String proxyAddress) {
        proxyAddressReference.set(proxyAddress);
    }

    public void reset() {
        proxyAddressReference.set(originalProxyAddress);
    }

}
