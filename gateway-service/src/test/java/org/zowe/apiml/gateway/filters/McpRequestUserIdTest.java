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

import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.auth.AuthenticationScheme;
import org.zowe.apiml.gateway.mcp.McpRequestUserId;
import org.zowe.apiml.ticket.TicketResponse;
import org.zowe.apiml.zaas.ZaasTokenResponse;
import reactor.core.publisher.Mono;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class McpRequestUserIdTest {

    private static final String USER_ID = "USER1";

    private ServerWebExchange processTokenResponse(AbstractAuthSchemeFactory.AuthorizationResponse<ZaasTokenResponse> response) {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/aPath").build());
        AtomicReference<ServerWebExchange> forwarded = new AtomicReference<>();
        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        when(chain.filter(any())).thenAnswer(invocation -> {
            forwarded.set(invocation.getArgument(0));
            return Mono.empty();
        });

        new AbstractTokenFilterFactory<>(AbstractTokenFilterFactory.Config.class, null, null) {
            @Override
            protected Function<RequestCredentials, Mono<AbstractAuthSchemeFactory.AuthorizationResponse<ZaasTokenResponse>>> getAuthorizationResponseTransformer(ServerWebExchange exchange) {
                return null;
            }

            @Override
            protected AuthenticationScheme getAuthenticationScheme() {
                return AuthenticationScheme.ZOWE_JWT;
            }
        }.processResponse(exchange, chain, response).block();

        return forwarded.get();
    }

    private ServerWebExchange processTicketResponse(TicketResponse response) {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/aPath").build());
        AtomicReference<ServerWebExchange> forwarded = new AtomicReference<>();
        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        when(chain.filter(any())).thenAnswer(invocation -> {
            forwarded.set(invocation.getArgument(0));
            return Mono.empty();
        });

        new PassticketFilterFactory(null, null, null)
            .processResponse(exchange, chain, new AbstractAuthSchemeFactory.AuthorizationResponse<>(null, response))
            .block();

        return forwarded.get();
    }

    @Test
    void givenTokenResponseWithMappedUser_whenProcessed_thenUserIdIsRecorded() {
        ServerWebExchange forwarded = processTokenResponse(new AbstractAuthSchemeFactory.AuthorizationResponse<>(null,
            ZaasTokenResponse.builder().cookieName("apimlAuthenticationToken").token("token").userId(USER_ID).build()));

        assertEquals(USER_ID, McpRequestUserId.recorded(forwarded));
    }

    @Test
    void givenTokenResponseOfOlderZaas_whenProcessed_thenNoUserIdIsRecorded() {
        ServerWebExchange forwarded = processTokenResponse(new AbstractAuthSchemeFactory.AuthorizationResponse<>(null,
            ZaasTokenResponse.builder().cookieName("apimlAuthenticationToken").token("token").build()));

        assertNull(McpRequestUserId.recorded(forwarded));
    }

    @Test
    void givenFailedTokenAuthentication_whenProcessed_thenNoUserIdIsRecorded() {
        ServerWebExchange forwarded = processTokenResponse(new AbstractAuthSchemeFactory.AuthorizationResponse<>(null,
            ZaasTokenResponse.builder().token("token").userId(USER_ID).build()));

        assertNull(McpRequestUserId.recorded(forwarded));
    }

    @Test
    void givenPassticketResponseWithUser_whenProcessed_thenUserIdIsRecorded() {
        ServerWebExchange forwarded = processTicketResponse(
            TicketResponse.builder().userId(USER_ID).ticket("ticket").build());

        assertEquals(USER_ID, McpRequestUserId.recorded(forwarded));
    }

    @Test
    void givenEmptyPassticketResponse_whenProcessed_thenNoUserIdIsRecorded() {
        ServerWebExchange forwarded = processTicketResponse(new TicketResponse());

        assertNull(McpRequestUserId.recorded(forwarded));
    }

}
