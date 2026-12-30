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
import org.apache.commons.lang3.StringUtils;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.gateway.mcp.McpAgentIdentity;
import org.zowe.apiml.gateway.mcp.McpAuditLog;
import org.zowe.apiml.gateway.mcp.McpMessage;
import org.zowe.apiml.gateway.mcp.McpMessageParser;
import org.zowe.apiml.gateway.mcp.McpRequestUserId;
import org.zowe.apiml.gateway.mcp.McpToolCallArguments;
import org.zowe.apiml.message.core.MessageService;

/**
 * Route filter of MCP-enabled services writing the audit line of a {@code tools/call} the Gateway
 * allowed (decision G3 of #5108). It runs after the SAF authorization of
 * {@link McpAuthorizationFilterFactory}, the pinning of the tool definitions of
 * {@link McpPinningFilterFactory} and the workload limits of {@link McpLimitsFilterFactory}, so a
 * call any of them denied never reaches this filter — each denial writes its own audit line — and
 * an allowed call reaches it exactly once.
 * <p>
 * The audit line is written by the shared {@link McpAuditLog}. With
 * {@code apiml.mcp.audit.arguments.enabled} false, and for every method other than
 * {@code tools/call}, the filter forwards the request unchanged and logs nothing.
 */
@Service
public class McpAuditFilterFactory extends AbstractGatewayFilterFactory<McpAuditFilterFactory.Config> {

    public static final String NAME = "McpAuditFilterFactory";

    private final McpAuditLog auditLog;
    private final MessageService messageService;

    public McpAuditFilterFactory(McpAuditLog auditLog, MessageService messageService) {
        super(Config.class);
        this.auditLog = auditLog;
        this.messageService = messageService;
    }

    @Override
    public GatewayFilter apply(Config config) {
        String serviceId = (config == null) ? null : config.getServiceId();
        return (exchange, chain) -> {
            McpMessage message = exchange.getAttribute(McpMessage.EXCHANGE_ATTRIBUTE);
            if (!auditLog.isEnabled() || (message == null)
                || !McpMessageParser.METHOD_TOOLS_CALL.equals(message.method())
                || StringUtils.isBlank(serviceId)
                || (exchange.getResponse().getHeaders().getFirst(ApimlConstants.AUTH_FAIL_HEADER) != null)) {
                // a failed authentication never reached a decision about the tool
                return chain.filter(exchange);
            }

            auditLog.write(messageService, new McpAuditLog.Entry(
                serviceId,
                message.toolName(),
                McpRequestUserId.recorded(exchange),
                McpAgentIdentity.recorded(exchange),
                McpAuditLog.DECISION_ALLOWED,
                McpAuditLog.REASON_NONE,
                McpToolCallArguments.recorded(exchange)
            ));
            return chain.filter(exchange);
        };
    }

    @Data
    @Validated
    public static class Config {

        private String serviceId;

    }

}
