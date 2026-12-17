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
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.gateway.mcp.McpProperties;
import reactor.core.publisher.Mono;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class McpAuthFailureFilterFactoryTest {

    private static final String REQUEST_PATH = "/mcpservice/api/v1/tools";
    private static final String EXTERNAL_URL = "https://gateway.example.com:7554/";
    private static final String EXPECTED_METADATA_URL =
        "https://gateway.example.com:7554/.well-known/oauth-protected-resource/mcpservice/api/v1/tools";

    private final McpAuthFailureFilterFactory factory =
        new McpAuthFailureFilterFactory(new McpProperties("https://idp.example.com", EXTERNAL_URL));

    @Nested
    class WhenAuthenticationSucceeded {

        @Test
        void givenNoAuthFailureHeader_whenFilterRuns_thenForwardToChain() {
            GatewayFilterChain chain = mock(GatewayFilterChain.class);
            when(chain.filter(any())).thenReturn(Mono.empty());
            MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get(REQUEST_PATH).build()
            );

            GatewayFilter filter = factory.apply(new McpAuthFailureFilterFactory.Config());
            filter.filter(exchange, chain).block();

            verify(chain).filter(exchange);
            assertEquals(null, exchange.getResponse().getStatusCode());
        }

    }

    @Nested
    class WhenAuthenticationFailed {

        @Test
        void givenAuthFailureHeader_whenFilterRuns_thenReturn401AndDoNotForward() {
            GatewayFilterChain chain = mock(GatewayFilterChain.class);
            MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get(REQUEST_PATH).build()
            );
            exchange.getResponse().getHeaders().add(ApimlConstants.AUTH_FAIL_HEADER, "Invalid or missing authentication");

            GatewayFilter filter = factory.apply(new McpAuthFailureFilterFactory.Config());
            filter.filter(exchange, chain).block();

            verify(chain, never()).filter(any());
            assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
            assertEquals("Bearer resource_metadata=\"" + EXPECTED_METADATA_URL + "\"",
                exchange.getResponse().getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE));
        }

    }

}
