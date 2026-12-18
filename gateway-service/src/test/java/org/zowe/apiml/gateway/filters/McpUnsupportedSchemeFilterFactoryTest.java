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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.zowe.apiml.message.yaml.YamlMessageService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class McpUnsupportedSchemeFilterFactoryTest {

    private static final String REQUEST_PATH = "/mcpservice/api/v1/tools";
    private static final String SERVICE_ID = "mcpservice";

    private final ObjectMapper mapper = new ObjectMapper();
    private final McpUnsupportedSchemeFilterFactory factory =
        new McpUnsupportedSchemeFilterFactory(new YamlMessageService("/gateway-log-messages.yml"), mapper);

    private JsonNode rejectedBody(MockServerWebExchange exchange) throws Exception {
        String body = exchange.getResponse().getBodyAsString().block();
        return mapper.readTree(body).at("/messages/0");
    }

    private GatewayFilter filter(String scheme) {
        McpUnsupportedSchemeFilterFactory.Config config = new McpUnsupportedSchemeFilterFactory.Config();
        config.setServiceId(SERVICE_ID);
        config.setAuthenticationScheme(scheme);
        return factory.apply(config);
    }

    @Nested
    class WhenServiceUsesBypass {

        @Test
        void givenClientCredentials_whenFilterRuns_thenRejectWithoutCallingDownstream() throws Exception {
            GatewayFilterChain chain = mock(GatewayFilterChain.class);
            MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get(REQUEST_PATH)
                .header(HttpHeaders.AUTHORIZATION, "Bearer client-token")
                .header(HttpHeaders.COOKIE, "apimlAuthenticationToken=client-token")
                .build());

            filter("bypass").filter(exchange, chain).block();

            verify(chain, never()).filter(any());
            assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
            assertEquals(MediaType.APPLICATION_JSON, exchange.getResponse().getHeaders().getContentType());
            JsonNode message = rejectedBody(exchange);
            assertEquals(McpUnsupportedSchemeFilterFactory.REJECTED_KEY, message.at("/messageKey").asText());
            assertEquals("ZWEAG727E", message.at("/messageNumber").asText());
            assertTrue(message.at("/messageContent").asText().contains("'" + SERVICE_ID + "'"),
                message.at("/messageContent").asText());
            assertTrue(message.at("/messageContent").asText().contains("'bypass'"),
                message.at("/messageContent").asText());
        }

    }

    @Nested
    class WhenServiceHasNoScheme {

        @Test
        void givenNoCredentials_whenFilterRuns_thenRejectWithoutAuthChallenge() throws Exception {
            GatewayFilterChain chain = mock(GatewayFilterChain.class);
            MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get(REQUEST_PATH).build()
            );

            filter(null).filter(exchange, chain).block();

            verify(chain, never()).filter(any());
            assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
            assertEquals(null, exchange.getResponse().getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE));
            JsonNode message = rejectedBody(exchange);
            assertEquals(McpUnsupportedSchemeFilterFactory.REJECTED_KEY, message.at("/messageKey").asText());
            assertTrue(message.at("/messageContent").asText().contains("'none'"),
                message.at("/messageContent").asText());
        }

    }

}
