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

import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.gateway.mcp.McpJsonRpc;
import org.zowe.apiml.gateway.mcp.McpMessage;
import org.zowe.apiml.gateway.mcp.McpMessageProperties;
import org.zowe.apiml.message.core.MessageService;
import reactor.core.publisher.Mono;

/**
 * Route filter of MCP-enabled services: only forwards methods listed in
 * {@code apiml.mcp.allowedMethods} to the service. JSON-RPC responses always pass.
 * <p>
 * A rejected request is answered with HTTP 403 and the JSON-RPC Method not found error carrying
 * the request id, a rejected notification with HTTP 403 and no body. Nothing is forwarded.
 */
@Service
@Slf4j
public class McpMethodAllowListFilterFactory extends AbstractGatewayFilterFactory<McpMethodAllowListFilterFactory.Config> {

    public static final String NAME = "McpMethodAllowListFilterFactory";

    /**
     * Message key of the rejection logged for a disallowed MCP method.
     */
    public static final String METHOD_NOT_ALLOWED_KEY = "org.zowe.apiml.gateway.mcp.methodNotAllowed";

    private final McpMessageProperties properties;
    private final MessageService messageService;

    public McpMethodAllowListFilterFactory(McpMessageProperties properties, MessageService messageService) {
        super(Config.class);
        this.properties = properties;
        this.messageService = messageService;
    }

    @Override
    public GatewayFilter apply(Config config) {
        return (exchange, chain) -> {
            McpMessage message = exchange.getAttribute(McpMessage.EXCHANGE_ATTRIBUTE);
            if (message == null) {
                if (HttpMethod.POST.equals(exchange.getRequest().getMethod())) {
                    // a POST without a parsed message must never reach the service
                    return reject(exchange, null);
                }
                return chain.filter(exchange);
            }
            if (message.isResponse()) {
                return chain.filter(exchange);
            }
            if (!properties.isAllowed(message.method())) {
                return reject(exchange, message);
            }
            return chain.filter(exchange);
        };
    }

    private Mono<Void> reject(ServerWebExchange exchange, McpMessage message) {
        String method = (message == null) ? null : message.method();
        log.debug(messageService.createMessage(METHOD_NOT_ALLOWED_KEY, String.valueOf(method)).mapToLogMessage());
        if ((message != null) && message.isNotification()) {
            return McpJsonRpc.writeEmpty(exchange, HttpStatus.FORBIDDEN);
        }
        return McpJsonRpc.writeError(exchange, HttpStatus.FORBIDDEN,
            McpJsonRpc.METHOD_NOT_FOUND_CODE, McpJsonRpc.METHOD_NOT_FOUND_MESSAGE,
            (message == null) ? null : message.rawId());
    }

    @SuppressWarnings("squid:S2094")
    public static class Config {
    }

}
