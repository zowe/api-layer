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
import org.zowe.apiml.gateway.mcp.McpAuditLog;
import org.zowe.apiml.gateway.mcp.McpAuthorizationDenials;
import org.zowe.apiml.gateway.mcp.McpAuthorizationProperties;
import org.zowe.apiml.gateway.mcp.McpAuthorizer;
import org.zowe.apiml.gateway.mcp.McpJsonRpc;
import org.zowe.apiml.gateway.mcp.McpMessage;
import org.zowe.apiml.gateway.mcp.McpMessageParser;
import org.zowe.apiml.gateway.mcp.McpRequestUserId;
import org.zowe.apiml.gateway.mcp.McpTarget;
import org.zowe.apiml.gateway.mcp.McpToolCallArguments;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.product.opentelemetry.OtelRequestContext;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Route filter of MCP-enabled services: when {@code apiml.mcp.authorization.enabled} is on,
 * authorizes the target of an MCP request against SAF after the authentication scheme
 * established the caller's z/OS user id and before the request is forwarded.
 * <p>
 * Authorized targets (see {@link McpTarget}): the tool of a {@code tools/call}, the resource
 * ({@code params.uri}) of a {@code resources/read} and a {@code resources/subscribe}, the prompt
 * ({@code params.name}) of a {@code prompts/get} and the prompt reference
 * ({@code params.ref.name}, {@code params.ref.type} = {@code ref/prompt}) of a
 * {@code completion/complete}. A request of an authorized method without a usable uri or name is
 * denied. Other methods (for example {@code resources/unsubscribe},
 * {@code resources/templates/list} and a {@code completion/complete} of a resource reference)
 * are never authorized by this filter.
 * <p>
 * The caller needs READ access to the profile of the target in the configured resource class:
 * {@code <resourceNamePrefix>MCP.<SERVICEID>.<TOOL>}, {@code ...RESOURCE.<URI>} or
 * {@code ...PROMPT.<NAME>}. A denied request is answered with HTTP 403 and the JSON-RPC error
 * {@value McpJsonRpc#ACCESS_DENIED_CODE} carrying the request id; it is never forwarded. The
 * decision is recorded in the OTel attribute
 * {@value OtelRequestContext#OTEL_ATTRIBUTE_MCP_AUTHORIZATION_DECISION}; every failure is a
 * denial (fail closed).
 */
@Service
@Slf4j
public class McpAuthorizationFilterFactory extends AbstractGatewayFilterFactory<McpAuthorizationFilterFactory.Config> {

    public static final String NAME = "McpAuthorizationFilterFactory";

    /**
     * Message key of the INFO audit line logged for a denied MCP target.
     */
    public static final String AUTHORIZATION_DENIED_KEY = McpAuthorizationDenials.AUTHORIZATION_DENIED_KEY;

    /**
     * OTel decision recorded when the target was authorized.
     */
    public static final String DECISION_ALLOWED = McpAuthorizationDenials.DECISION_ALLOWED;

    /**
     * OTel decision recorded when the target was denied.
     */
    public static final String DECISION_DENIED = McpAuthorizationDenials.DECISION_DENIED;

    /**
     * OTel decision recorded when no authorization took place (switch off, or the method is
     * not authorized by this filter).
     */
    public static final String DECISION_NOT_EVALUATED = McpAuthorizationDenials.DECISION_NOT_EVALUATED;

    private final McpAuthorizationProperties properties;
    private final McpAuthorizer authorizer;
    private final MessageService messageService;
    private final McpAuditLog auditLog;

    public McpAuthorizationFilterFactory(
        McpAuthorizationProperties properties,
        McpAuthorizer authorizer,
        MessageService messageService,
        McpAuditLog auditLog
    ) {
        super(Config.class);
        this.properties = properties;
        this.authorizer = authorizer;
        this.messageService = messageService;
        this.auditLog = auditLog;
    }

    @Override
    public GatewayFilter apply(Config config) {
        String serviceId = (config == null) ? null : config.getServiceId();
        return (exchange, chain) -> {
            McpMessage message = exchange.getAttribute(McpMessage.EXCHANGE_ATTRIBUTE);
            if (message == null) {
                return chain.filter(exchange);
            }
            McpTarget target = message.target();
            if (!properties.isEnabled()
                || (exchange.getResponse().getHeaders().getFirst(ApimlConstants.AUTH_FAIL_HEADER) != null)
                || (target == null)) {
                // a failed authentication is answered by McpAuthFailureFilterFactory, not here
                recordDecision(exchange, DECISION_NOT_EVALUATED);
                return chain.filter(exchange);
            }

            String userId = McpRequestUserId.recorded(exchange);
            return Mono.fromCallable(() ->
                    authorizer.isAllowed(serviceId, target.kind(), target.name(), userId))
                .subscribeOn(Schedulers.boundedElastic())
                .onErrorResume(e -> {
                    log.debug("MCP authorization of {} '{}' failed closed: {}",
                        target.kind().label(), target.name(), e.getClass().getName());
                    return Mono.just(false);
                })
                .flatMap(allowed -> Boolean.TRUE.equals(allowed)
                    ? allow(exchange, chain)
                    : deny(exchange, message, target, serviceId, userId));
        };
    }

    private static Mono<Void> allow(ServerWebExchange exchange, GatewayFilterChain chain) {
        recordDecision(exchange, DECISION_ALLOWED);
        return chain.filter(exchange);
    }

    private Mono<Void> deny(
        ServerWebExchange exchange,
        McpMessage message,
        McpTarget target,
        String serviceId,
        String userId
    ) {
        McpAuthorizationDenials.recordDenial(exchange, messageService, target.kind(),
            StringUtils.defaultString(target.name()), serviceId, userId);
        if (McpMessageParser.METHOD_TOOLS_CALL.equals(message.method())) {
            auditLog.write(messageService, new McpAuditLog.Entry(serviceId, target.name(), userId,
                McpAgentIdentity.recorded(exchange), McpAuditLog.DECISION_DENIED, McpAuditLog.REASON_SAF,
                McpToolCallArguments.recorded(exchange)));
        }
        if (message.isNotification()) {
            return McpJsonRpc.writeEmpty(exchange, HttpStatus.FORBIDDEN);
        }
        return McpAuthorizationDenials.writeDenial(exchange, message.rawId(), target.kind(), target.name());
    }

    private static void recordDecision(ServerWebExchange exchange, String decision) {
        OtelRequestContext.of(exchange).mcpAuthorizationDecision(decision);
    }

    @Data
    @Validated
    public static class Config {

        private String serviceId;

    }

}
