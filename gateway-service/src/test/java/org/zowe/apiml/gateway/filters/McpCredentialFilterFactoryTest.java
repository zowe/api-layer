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

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.zowe.apiml.gateway.mcp.McpDelegationRoute;
import org.zowe.apiml.gateway.mcp.McpProperties;
import reactor.core.publisher.Mono;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class McpCredentialFilterFactoryTest {

    private static final String REQUEST_PATH = "/mcpservice/api/v1/tools";
    private static final String EXTERNAL_URL = "https://gateway.example.com:7554";
    private static final String EXPECTED_METADATA_URL =
        EXTERNAL_URL + "/.well-known/oauth-protected-resource/mcpservice/api/v1/tools";

    private final McpCredentialFilterFactory factory =
        new McpCredentialFilterFactory(new McpProperties("https://idp.example.com", EXTERNAL_URL));

    @Nested
    class WhenCredentialIsPresent {

        @Test
        void givenAuthorizationHeader_whenFilterRuns_thenForwardToChain() {
            GatewayFilterChain chain = mock(GatewayFilterChain.class);
            when(chain.filter(any())).thenReturn(Mono.empty());
            MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get(REQUEST_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer token").build()
            );

            GatewayFilter filter = factory.apply(new McpCredentialFilterFactory.Config());
            filter.filter(exchange, chain).block();

            verify(chain).filter(exchange);
            assertEquals(null, exchange.getResponse().getStatusCode());
        }

    }

    @Test
    void givenCredential_whenFilterRuns_thenTheExchangeIsMarkedAsAnMcpRoute() {
        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        when(chain.filter(any())).thenReturn(Mono.empty());
        MockServerWebExchange exchange = MockServerWebExchange.from(
            MockServerHttpRequest.get(REQUEST_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer token").build()
        );

        factory.apply(new McpCredentialFilterFactory.Config()).filter(exchange, chain).block();

        assertTrue(McpDelegationRoute.isMarked(exchange));
    }

    @Nested
    class WhenCredentialIsMissing {

        @Test
        void givenNoCredential_whenFilterRuns_thenReturn401WithExactWwwAuthenticate() {
            GatewayFilterChain chain = mock(GatewayFilterChain.class);
            MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get(REQUEST_PATH).build()
            );

            GatewayFilter filter = factory.apply(new McpCredentialFilterFactory.Config());
            filter.filter(exchange, chain).block();

            verify(chain, never()).filter(any());
            assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
            assertEquals("Bearer resource_metadata=\"" + EXPECTED_METADATA_URL + "\"",
                exchange.getResponse().getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE));
            assertNull(exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION));
        }

    }

}
