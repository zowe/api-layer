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
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.gateway.mcp.McpAgentIdentity;
import org.zowe.apiml.gateway.mcp.McpAuditLog;
import org.zowe.apiml.gateway.mcp.McpJsonRpc;
import org.zowe.apiml.gateway.mcp.McpLimitRejections;
import org.zowe.apiml.gateway.mcp.McpMessage;
import org.zowe.apiml.gateway.mcp.McpMessageParser;
import org.zowe.apiml.gateway.mcp.McpRequestUserId;
import org.zowe.apiml.gateway.mcp.McpToolCallArguments;
import org.zowe.apiml.gateway.mcp.McpWorkloadLimiter;
import org.zowe.apiml.message.core.MessageService;
import reactor.core.publisher.Mono;

/**
 * Route filter of MCP-enabled services: when {@code apiml.mcp.limits.enabled} is on, enforces
 * the per-tool workload limits (decision G1 of #5108) of every {@code tools/call} after the
 * SAF authorization of {@link McpAuthorizationFilterFactory} and before the request is
 * forwarded, so a call denied by SAF never consumes a token or a slot.
 * <p>
 * A call whose rate bucket (per service, tool, user and agent) or concurrency slots (per
 * service and tool) are exhausted is answered with HTTP 429, the {@code Retry-After} header and
 * the JSON-RPC error {@value McpJsonRpc#LIMIT_EXCEEDED_CODE} carrying the request id; the
 * rejection is recorded in the OTel attribute
 * {@value org.zowe.apiml.product.opentelemetry.OtelRequestContext#OTEL_ATTRIBUTE_MCP_LIMIT} and
 * in the INFO audit line. The concurrency slot is held until the response completes, errors or
 * is cancelled, so a Server-Sent Events response holds it until the stream ends.
 * <p>
 * Nothing else is limited: with the switch off, and for every method other than
 * {@code tools/call}, the filter forwards the request unchanged.
 */
@Service
@Slf4j
public class McpLimitsFilterFactory extends AbstractGatewayFilterFactory<McpLimitsFilterFactory.Config> {

    public static final String NAME = "McpLimitsFilterFactory";

    private final McpWorkloadLimiter limiter;
    private final MessageService messageService;
    private final McpAuditLog auditLog;

    public McpLimitsFilterFactory(McpWorkloadLimiter limiter, MessageService messageService, McpAuditLog auditLog) {
        super(Config.class);
        this.limiter = limiter;
        this.messageService = messageService;
        this.auditLog = auditLog;
    }

    @Override
    public GatewayFilter apply(Config config) {
        String serviceId = (config == null) ? null : config.getServiceId();
        return (exchange, chain) -> {
            McpMessage message = exchange.getAttribute(McpMessage.EXCHANGE_ATTRIBUTE);
            if (!limiter.isEnabled() || (message == null)
                || !McpMessageParser.METHOD_TOOLS_CALL.equals(message.method())
                || StringUtils.isBlank(serviceId) || StringUtils.isBlank(message.toolName())
                || (exchange.getResponse().getHeaders().getFirst(ApimlConstants.AUTH_FAIL_HEADER) != null)) {
                // a failed authentication is answered by McpAuthFailureFilterFactory, not here
                return chain.filter(exchange);
            }

            String userId = McpRequestUserId.recorded(exchange);
            String agentId = McpAgentIdentity.recorded(exchange);
            McpWorkloadLimiter.Admission admission =
                limiter.tryAcquire(serviceId, message.toolName(), userId, agentId);
            if (!admission.allowed()) {
                return reject(exchange, message, serviceId, userId, agentId, admission);
            }

            McpWorkloadLimiter.Permit permit = admission.permit();
            Mono<Void> forward = chain.filter(exchange);
            return (permit == null) ? forward : forward.doFinally(signal -> permit.release());
        };
    }

    private Mono<Void> reject(
        ServerWebExchange exchange,
        McpMessage message,
        String serviceId,
        String userId,
        String agentId,
        McpWorkloadLimiter.Admission admission
    ) {
        McpLimitRejections.recordRejection(exchange, messageService, admission.limit(), serviceId,
            message.toolName(), userId, agentId);
        auditLog.write(messageService, new McpAuditLog.Entry(serviceId, message.toolName(), userId, agentId,
            McpAuditLog.DECISION_DENIED, McpAuditLog.limitReason(admission.limit()),
            McpToolCallArguments.recorded(exchange)));
        if (message.isNotification()) {
            // a notification must not receive a JSON-RPC response
            exchange.getResponse().getHeaders().set(HttpHeaders.RETRY_AFTER,
                String.valueOf(admission.retryAfterSeconds()));
            return McpJsonRpc.writeEmpty(exchange, HttpStatus.TOO_MANY_REQUESTS);
        }
        return McpLimitRejections.writeRejection(exchange, message.rawId(), admission.limit(),
            admission.retryAfterSeconds());
    }

    @Data
    @Validated
    public static class Config {

        private String serviceId;

    }

}
