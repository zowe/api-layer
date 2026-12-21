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

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.apache.commons.lang3.StringUtils;
import org.apache.http.HttpHeaders;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.auth.AuthenticationScheme;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.gateway.mcp.McpAgentIdentity;
import org.zowe.apiml.gateway.mcp.McpRequestUserId;
import org.zowe.apiml.gateway.service.InstanceInfoService;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.product.opentelemetry.OtelRequestContext;
import org.zowe.apiml.ticket.TicketResponse;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;
import java.util.function.Function;

@Service
public class PassticketFilterFactory extends AbstractAuthSchemeFactory<PassticketFilterFactory.Config, TicketResponse> {

    @Value("${apiml.security.auth.passticket.customUserHeader:}")
    private String customUserHeader;

    @Value("${apiml.security.auth.passticket.customAuthHeader:}")
    private String customPassTicketHeader;

    private final ZaasSchemeTransform zaasSchemeTransform;

    public PassticketFilterFactory(ZaasSchemeTransform zaasSchemeTransform, InstanceInfoService instanceInfoService, MessageService messageService) {
        super(Config.class, instanceInfoService, messageService);
        this.zaasSchemeTransform = zaasSchemeTransform;
    }

    @Override
    protected AuthenticationScheme getAuthenticationScheme() {
        return AuthenticationScheme.HTTP_BASIC_PASSTICKET;
    }

    @Override
    protected Function<RequestCredentials, Mono<AuthorizationResponse<TicketResponse>>> getAuthorizationResponseTransformer(ServerWebExchange exchange) {
        return requestCredentials -> zaasSchemeTransform.passticket(requestCredentials, exchange);
    }

    @Override
    protected RequestCredentials.RequestCredentialsBuilder createRequestCredentials(ServerWebExchange exchange, Config config) {
        return super.createRequestCredentials(exchange, config)
            .applId(config.getApplicationName());
    }

    @Override
    protected Mono<Void> processResponse(ServerWebExchange exchange, GatewayFilterChain chain, AuthorizationResponse<TicketResponse> ticketResponse) {
        var otelContext = OtelRequestContext.of(exchange);
        otelContext.authMethod(AuthenticationScheme.HTTP_BASIC_PASSTICKET);

        ServerHttpRequest request;
        var response = ticketResponse.getBody();
        if (response != null) {
            Optional.ofNullable(response).map(TicketResponse::getUserId).ifPresent(otelContext::userId);
            Optional.ofNullable(response).map(TicketResponse::getDistributedIds).ifPresent(otelContext::distributedIds);
            Optional.ofNullable(response).map(TicketResponse::getAuthSourceType).ifPresent(otelContext::authSourceType);
            String agentId = Optional.ofNullable(response).map(TicketResponse::getAgentId).orElse(null);
            McpAgentIdentity.record(exchange, agentId);
            McpRequestUserId.record(exchange, response.getUserId());

            request = cleanHeadersOnAuthSuccess(exchange);

            String encodedCredentials = Base64.getEncoder().encodeToString((response.getUserId() + ":" + response.getTicket()).getBytes(StandardCharsets.UTF_8));

            var requestSpec = request.mutate();
            requestSpec = requestSpec.header(HttpHeaders.AUTHORIZATION, "Basic " + encodedCredentials);
            if (StringUtils.isNotEmpty(customUserHeader) && StringUtils.isNotEmpty(customPassTicketHeader)) {
                requestSpec = requestSpec.header(customUserHeader, response.getUserId());
                requestSpec = requestSpec.header(customPassTicketHeader, response.getTicket());
            }
            request = requestSpec.build();
        } else {
            var oidcToken = Optional.ofNullable(ticketResponse.getHeaders())
                .map(ClientResponse.Headers::asHttpHeaders)
                .map(httpHeaders -> httpHeaders.getFirst(ApimlConstants.HEADER_OIDC_TOKEN));
            String failureHeader = Optional.of(ticketResponse)
                .map(AuthorizationResponse::getHeaders)
                .map(headers -> headers.header(ApimlConstants.AUTH_FAIL_HEADER.toLowerCase()))
                .filter(list -> !list.isEmpty())
                .map(list -> list.get(0))
                .orElse(messageService.createMessage("org.zowe.apiml.security.ticket.generateFailed", "Invalid or missing authentication").mapToLogMessage());
            if (oidcToken.isPresent()) {
                request = cleanHeadersOnAuthSuccess(exchange);
                //In case ZAAS will return 401, and there is OIDC token that used for authentication. See use case with valid OIDC token, but missing user mapping.
                request = request.mutate().headers(httpHeaders -> {
                    httpHeaders.add(ApimlConstants.HEADER_OIDC_TOKEN, oidcToken.get());
                    httpHeaders.add(ApimlConstants.AUTH_FAIL_HEADER, failureHeader);
                }).build();
                exchange.getResponse().getHeaders().add(ApimlConstants.AUTH_FAIL_HEADER, failureHeader);
            } else {
                request = cleanHeadersOnAuthFail(exchange, failureHeader);
            }
        }

        exchange = exchange.mutate().request(request).build();
        return chain.filter(exchange);
    }

    @Override
    public GatewayFilter apply(Config config) {
        return createGatewayFilter(config);
    }

    @Data
    @EqualsAndHashCode(callSuper = true)
    public static class Config extends AbstractAuthSchemeFactory.AbstractConfig {
        private String applicationName;
    }

}
