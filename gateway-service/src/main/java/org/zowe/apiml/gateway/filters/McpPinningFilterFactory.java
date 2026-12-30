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
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.gateway.mcp.McpAgentIdentity;
import org.zowe.apiml.gateway.mcp.McpAuditLog;
import org.zowe.apiml.gateway.mcp.McpAuthorizationDenials;
import org.zowe.apiml.gateway.mcp.McpJsonRpc;
import org.zowe.apiml.gateway.mcp.McpMessage;
import org.zowe.apiml.gateway.mcp.McpMessageParser;
import org.zowe.apiml.gateway.mcp.McpRequestUserId;
import org.zowe.apiml.gateway.mcp.McpToolCallArguments;
import org.zowe.apiml.gateway.mcp.McpToolPinning;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.product.opentelemetry.OtelRequestContext;
import reactor.core.publisher.Mono;

/**
 * Route filter of MCP-enabled services enforcing the pinning of the MCP tool definitions
 * (decision G2 of #5108) of every {@code tools/call}. It runs after the SAF authorization of
 * {@link McpAuthorizationFilterFactory} and before the workload limits of
 * {@link McpLimitsFilterFactory}, so a call the caller is not allowed to make never reveals the
 * pin status and a denied call never consumes a token or a slot.
 * <p>
 * With {@code apiml.mcp.pinning.mode=enforce} a call of a tool whose definition changed since it
 * was pinned, of an unpinned tool, or of a tool the Gateway never saw listed is answered with
 * HTTP 403 and the JSON-RPC error {@value McpJsonRpc#ACCESS_DENIED_CODE} carrying the request id
 * and the reason ({@code tool definition changed since it was pinned}, {@code tool definition is
 * not pinned} or {@code list tools first}); it is never forwarded. The denial is recorded by
 * {@link McpAuthorizationDenials} (INFO audit line, OTel decision). With
 * {@code apiml.mcp.pinning.mode=warn} the call is forwarded and the mismatch is warned about once.
 * The pin status is recorded in the OTel attribute
 * {@value OtelRequestContext#OTEL_ATTRIBUTE_MCP_PIN_STATUS}.
 * <p>
 * With the switch off, and for every method other than {@code tools/call}, the filter forwards
 * the request unchanged.
 */
@Service
@Slf4j
public class McpPinningFilterFactory extends AbstractGatewayFilterFactory<McpPinningFilterFactory.Config> {

    public static final String NAME = "McpPinningFilterFactory";

    private final McpToolPinning pinning;
    private final MessageService messageService;
    private final McpAuditLog auditLog;

    public McpPinningFilterFactory(McpToolPinning pinning, MessageService messageService, McpAuditLog auditLog) {
        super(Config.class);
        this.pinning = pinning;
        this.messageService = messageService;
        this.auditLog = auditLog;
    }

    @Override
    public GatewayFilter apply(Config config) {
        String serviceId = (config == null) ? null : config.getServiceId();
        return (exchange, chain) -> {
            McpMessage message = exchange.getAttribute(McpMessage.EXCHANGE_ATTRIBUTE);
            if (!pinning.isActive() || (message == null)
                || !McpMessageParser.METHOD_TOOLS_CALL.equals(message.method())
                || StringUtils.isBlank(serviceId) || StringUtils.isBlank(message.toolName())
                || (exchange.getResponse().getHeaders().getFirst(ApimlConstants.AUTH_FAIL_HEADER) != null)) {
                // a failed authentication is answered by McpAuthFailureFilterFactory, not here
                return chain.filter(exchange);
            }

            String userId = McpRequestUserId.recorded(exchange);
            McpToolPinning.PinStatus status = pinning.statusOfCall(serviceId, message.toolName());
            OtelRequestContext.of(exchange).mcpPinStatus(status.label());
            if (pinning.isEnforce() && (status != McpToolPinning.PinStatus.PINNED)) {
                return deny(exchange, message, serviceId, userId, status);
            }
            return chain.filter(exchange);
        };
    }

    private Mono<Void> deny(
        ServerWebExchange exchange,
        McpMessage message,
        String serviceId,
        String userId,
        McpToolPinning.PinStatus status
    ) {
        McpAuthorizationDenials.recordDefinitionDenial(exchange, messageService, message.toolName(),
            serviceId, userId, status);
        auditLog.write(messageService, new McpAuditLog.Entry(serviceId, message.toolName(), userId,
            McpAgentIdentity.recorded(exchange), McpAuditLog.DECISION_DENIED, McpAuditLog.pinningReason(status),
            McpToolCallArguments.recorded(exchange)));
        if (message.isNotification()) {
            // a notification must not receive a JSON-RPC response
            return McpJsonRpc.writeEmpty(exchange, HttpStatus.FORBIDDEN);
        }
        return McpAuthorizationDenials.writeDefinitionDenial(exchange, message.rawId(), status);
    }

    @Data
    @Validated
    public static class Config {

        private String serviceId;

    }

}
