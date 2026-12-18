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
import lombok.Data;
import org.apache.commons.lang3.StringUtils;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.gateway.mcp.McpAgentIdentity;
import org.zowe.apiml.gateway.mcp.McpAuditLog;
import org.zowe.apiml.gateway.mcp.McpJsonRpc;
import org.zowe.apiml.gateway.mcp.McpMessage;
import org.zowe.apiml.gateway.mcp.McpMessageParser;
import org.zowe.apiml.gateway.mcp.McpPolicyDecision;
import org.zowe.apiml.gateway.mcp.McpPolicyEnforcement;
import org.zowe.apiml.gateway.mcp.McpRequestParams;
import org.zowe.apiml.gateway.mcp.McpRequestUserId;
import org.zowe.apiml.gateway.mcp.McpToolCallArguments;
import org.zowe.apiml.message.core.MessageService;
import reactor.core.publisher.Mono;

/**
 * Route filter of MCP-enabled services: when {@code apiml.mcp.policy.enabled} is on, evaluates
 * the policy of the embedded policy engine (decision G6 of #5108) for every request of the
 * service. It runs after the SAF authorization of {@link McpAuthorizationFilterFactory} and the
 * pinning of the tool definitions of {@link McpPinningFilterFactory}, and before the workload
 * limits of {@link McpLimitsFilterFactory}, so a call either of them denied is never evaluated
 * by the policy and a call the policy denies never consumes a token or a slot.
 * <p>
 * A {@code tools/call} is evaluated with the tool as the target and its arguments as the document
 * of the {@code when} conditions; every other allow-listed method is evaluated with its target
 * name (the resource URI, the prompt name or the tool of a {@code completion/complete}) and its
 * params — the method itself when it has no target, for example {@code tools/list}. A denied
 * request is answered with HTTP 403 and the JSON-RPC error {@value McpJsonRpc#ACCESS_DENIED_CODE}
 * carrying the request id and the message naming the rule (or the default policy); it is never
 * forwarded. The shared {@link McpPolicyEnforcement} writes the denial: the INFO audit line, the
 * audit line of the argument logging for a {@code tools/call}, the OTel attributes of the
 * decision and the response. A decision that allows the request is only recorded in the OTel
 * attributes.
 * <p>
 * With the switch off, and for a request without a parsed message or a failed authentication,
 * the filter forwards the request unchanged and records nothing.
 */
@Service
public class McpPolicyFilterFactory extends AbstractGatewayFilterFactory<McpPolicyFilterFactory.Config> {

    public static final String NAME = "McpPolicyFilterFactory";

    private final McpPolicyEnforcement policy;

    public McpPolicyFilterFactory(McpPolicyEnforcement policy) {
        super(Config.class);
        this.policy = policy;
    }

    @Override
    public GatewayFilter apply(Config config) {
        String serviceId = (config == null) ? null : config.getServiceId();
        return (exchange, chain) -> {
            McpMessage message = exchange.getAttribute(McpMessage.EXCHANGE_ATTRIBUTE);
            if (!policy.isEnabled() || (message == null) || (message.method() == null)
                || StringUtils.isBlank(serviceId)
                || (exchange.getResponse().getHeaders().getFirst(ApimlConstants.AUTH_FAIL_HEADER) != null)) {
                // a failed authentication is answered by McpAuthFailureFilterFactory, not here
                return chain.filter(exchange);
            }

            JsonNode arguments = McpToolCallArguments.recorded(exchange);
            JsonNode argumentsOrParams = McpMessageParser.METHOD_TOOLS_CALL.equals(message.method())
                ? arguments
                : McpRequestParams.recorded(exchange);
            String targetName = McpPolicyEnforcement.targetName(message);
            String userId = McpRequestUserId.recorded(exchange);
            String agentId = McpAgentIdentity.recorded(exchange);
            McpPolicyDecision decision = policy.decideCall(exchange, serviceId, message.method(), targetName,
                userId, agentId, argumentsOrParams);
            if (!decision.isDeny()) {
                return chain.filter(exchange);
            }
            return deny(exchange, message, serviceId, targetName, userId, agentId, arguments, decision);
        };
    }

    private Mono<Void> deny(
        ServerWebExchange exchange,
        McpMessage message,
        String serviceId,
        String targetName,
        String userId,
        String agentId,
        JsonNode arguments,
        McpPolicyDecision decision
    ) {
        return policy.deny(exchange, message, McpPolicyEnforcement.targetKind(message), targetName, serviceId,
            userId, agentId, arguments, decision);
    }

    @Data
    @Validated
    public static class Config {

        private String serviceId;

    }

}
