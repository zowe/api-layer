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
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.gateway.mcp.McpAgentIdentity;
import org.zowe.apiml.gateway.mcp.McpAuthorizationProperties;
import org.zowe.apiml.gateway.mcp.McpAuthorizer;
import org.zowe.apiml.gateway.mcp.McpJsonRpc;
import org.zowe.apiml.gateway.mcp.McpMessage;
import org.zowe.apiml.gateway.mcp.McpMessageParser;
import org.zowe.apiml.gateway.mcp.McpRequestUserId;
import org.zowe.apiml.gateway.mcp.McpSafProfile;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.product.opentelemetry.OtelRequestContext;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Route filter of MCP-enabled services: when {@code apiml.mcp.authorization.enabled} is on,
 * authorizes a {@code tools/call} request against SAF after the authentication scheme
 * established the caller's z/OS user id and before the request is forwarded.
 * <p>
 * The caller needs READ access to the profile {@code <resourceNamePrefix>MCP.<SERVICEID>.<TOOL>}
 * in the configured resource class. A denied call is answered with HTTP 403 and the JSON-RPC
 * error {@value McpJsonRpc#ACCESS_DENIED_CODE} carrying the request id; it is never forwarded.
 * The decision is recorded in the OTel attribute
 * {@value OtelRequestContext#OTEL_ATTRIBUTE_MCP_AUTHORIZATION_DECISION}; every failure is a
 * denial (fail closed). Other MCP methods are never authorized by this filter.
 */
@Service
@Slf4j
public class McpAuthorizationFilterFactory extends AbstractGatewayFilterFactory<McpAuthorizationFilterFactory.Config> {

    public static final String NAME = "McpAuthorizationFilterFactory";

    /**
     * Message key of the INFO audit line logged for a denied MCP target.
     */
    public static final String AUTHORIZATION_DENIED_KEY = "org.zowe.apiml.gateway.mcp.authorizationDenied";

    /**
     * OTel decision recorded when the target was authorized.
     */
    public static final String DECISION_ALLOWED = "allowed";

    /**
     * OTel decision recorded when the target was denied.
     */
    public static final String DECISION_DENIED = "denied";

    /**
     * OTel decision recorded when no authorization took place (switch off, or the method is
     * not authorized by this filter).
     */
    public static final String DECISION_NOT_EVALUATED = "not_evaluated";

    private final McpAuthorizationProperties properties;
    private final McpAuthorizer authorizer;
    private final MessageService messageService;

    public McpAuthorizationFilterFactory(
        McpAuthorizationProperties properties,
        McpAuthorizer authorizer,
        MessageService messageService
    ) {
        super(Config.class);
        this.properties = properties;
        this.authorizer = authorizer;
        this.messageService = messageService;
    }

    @Override
    public GatewayFilter apply(Config config) {
        String serviceId = (config == null) ? null : config.getServiceId();
        return (exchange, chain) -> {
            McpMessage message = exchange.getAttribute(McpMessage.EXCHANGE_ATTRIBUTE);
            if (message == null) {
                return chain.filter(exchange);
            }
            if (!properties.isEnabled()
                || (exchange.getResponse().getHeaders().getFirst(ApimlConstants.AUTH_FAIL_HEADER) != null)
                || !McpMessageParser.METHOD_TOOLS_CALL.equals(message.method())) {
                // a failed authentication is answered by McpAuthFailureFilterFactory, not here
                recordDecision(exchange, DECISION_NOT_EVALUATED);
                return chain.filter(exchange);
            }

            String userId = McpRequestUserId.recorded(exchange);
            String agentId = McpAgentIdentity.recorded(exchange);
            return Mono.fromCallable(() ->
                    authorizer.isAllowed(serviceId, McpSafProfile.Kind.TOOL, message.toolName(), userId))
                .subscribeOn(Schedulers.boundedElastic())
                .onErrorResume(e -> {
                    log.debug("MCP authorization of tool '{}' failed closed: {}",
                        message.toolName(), e.getClass().getName());
                    return Mono.just(false);
                })
                .flatMap(allowed -> allowed
                    ? allow(exchange, chain)
                    : deny(exchange, message, serviceId, userId, agentId));
        };
    }

    private static Mono<Void> allow(ServerWebExchange exchange, GatewayFilterChain chain) {
        recordDecision(exchange, DECISION_ALLOWED);
        return chain.filter(exchange);
    }

    private Mono<Void> deny(
        ServerWebExchange exchange,
        McpMessage message,
        String serviceId,
        String userId,
        String agentId
    ) {
        recordDecision(exchange, DECISION_DENIED);
        String toolName = StringUtils.defaultString(message.toolName());
        log.info(messageService.createMessage(AUTHORIZATION_DENIED_KEY,
            McpSafProfile.Kind.TOOL.label(), auditText(toolName), auditText(serviceId),
            auditText(userId), auditText(agentId)).mapToLogMessage());
        if (message.isNotification()) {
            return McpJsonRpc.writeEmpty(exchange, HttpStatus.FORBIDDEN);
        }
        String denial = "Access to " + McpSafProfile.Kind.TOOL.label() + " '" + toolName + "' is denied";
        return McpJsonRpc.writeError(exchange, HttpStatus.FORBIDDEN,
            McpJsonRpc.ACCESS_DENIED_CODE, denial, message.rawId());
    }

    private static void recordDecision(ServerWebExchange exchange, String decision) {
        OtelRequestContext.of(exchange).mcpAuthorizationDecision(decision);
    }

    private static String auditText(String value) {
        return StringUtils.defaultString(value).replace('\r', '_').replace('\n', '_');
    }

    @Data
    @Validated
    public static class Config {

        private String serviceId;

    }

}
