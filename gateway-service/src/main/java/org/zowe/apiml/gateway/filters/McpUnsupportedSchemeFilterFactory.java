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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Getter;
import lombok.Setter;
import org.apache.commons.lang3.StringUtils;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.zowe.apiml.gateway.mcp.McpAuthenticationPolicy;
import org.zowe.apiml.message.core.Message;
import org.zowe.apiml.message.core.MessageService;
import reactor.core.publisher.Mono;

/**
 * Rejects every request routed to an MCP-enabled service whose authentication scheme would
 * forward the credentials of the caller ({@code bypass} or no scheme). The client token is
 * never forwarded, not even inspected: the request is answered by the Gateway.
 */
@Service
public class McpUnsupportedSchemeFilterFactory extends AbstractGatewayFilterFactory<McpUnsupportedSchemeFilterFactory.Config> {

    public static final String NAME = "McpUnsupportedSchemeFilterFactory";

    /**
     * Message key of the rejection returned to the caller.
     */
    public static final String REJECTED_KEY = "org.zowe.apiml.gateway.mcp.unsupportedAuthenticationSchemeRejected";

    private final MessageService messageService;
    private final ObjectMapper objectMapper;

    public McpUnsupportedSchemeFilterFactory(MessageService messageService, ObjectMapper objectMapper) {
        super(Config.class);
        this.messageService = messageService;
        this.objectMapper = objectMapper;
    }

    @Override
    public GatewayFilter apply(Config config) {
        return (exchange, chain) -> {
            Message message = messageService.createMessage(
                REJECTED_KEY,
                config.getServiceId(),
                schemeName(config.getAuthenticationScheme())
            );
            exchange.getResponse().setStatusCode(HttpStatus.FORBIDDEN);
            exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
            try {
                return exchange.getResponse().writeWith(Mono.just(exchange.getResponse().bufferFactory()
                    .wrap(objectMapper.writeValueAsBytes(message.mapToView()))));
            } catch (JsonProcessingException e) {
                return Mono.error(e);
            }
        };
    }

    @Getter
    @Setter
    public static class Config {

        private String serviceId;
        private String authenticationScheme;

    }

    private static String schemeName(String scheme) {
        return StringUtils.isBlank(scheme) ? McpAuthenticationPolicy.NO_SCHEME : scheme;
    }

}
