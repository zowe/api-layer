/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.product.opentelemetry.OtelRequestContext;
import reactor.core.publisher.Mono;

/**
 * Enforcement of the embedded policy engine (decision G6 of #5108): the one shared component
 * the MCP route filters, the execution of the tools generated from OpenAPI documents, the
 * aggregated endpoint and the catalog endpoint consult to decide about a call and about the
 * visibility of a tool in a tool list.
 * <p>
 * A denied call is answered with HTTP 403 and the JSON-RPC error
 * {@value McpJsonRpc#ACCESS_DENIED_CODE} carrying the request id and the message
 * {@value #DENIED_BY_RULE_PREFIX} {@code <id>} (or {@value #DENIED_BY_DEFAULT}); it is never
 * forwarded. The denial is recorded by {@link McpAuthorizationDenials} (INFO audit line, OTel
 * decision) and, for a {@code tools/call}, by the shared {@link McpAuditLog} with the reason
 * {@code policy:<id>} ({@code policy:default} when the default effect of the policy decided).
 * Every evaluated request carries the OTel attributes
 * {@value OtelRequestContext#OTEL_ATTRIBUTE_MCP_POLICY_RULE} (the rule id or {@value
 * #DEFAULT_RULE_LABEL}) and {@value OtelRequestContext#OTEL_ATTRIBUTE_MCP_POLICY_DECISION}.
 * <p>
 * A tool list omits only a tool whose {@code tools/call} would be denied by a rule WITHOUT
 * {@code when} conditions: such a rule decides every call of the tool of the request fields
 * alone, no matter the arguments. A tool denied only by a rule with {@code when} conditions, and
 * a tool whose call the default effect denies, stay listed — the decision is per call.
 * <p>
 * A failure of the evaluation is a denial (fail closed): the request is denied by the default
 * policy and a tool whose visibility cannot be decided is omitted from the list.
 * <p>
 * With {@code apiml.mcp.policy.enabled} off every method leaves the exchange untouched.
 */
@Slf4j
@Component
public class McpPolicyEnforcement {

    /**
     * Label of the decision the default effect of the policy made (no rule matched), used in the
     * OTel attribute {@value OtelRequestContext#OTEL_ATTRIBUTE_MCP_POLICY_RULE}, in the audit
     * reason and in the denial message.
     */
    public static final String DEFAULT_RULE_LABEL = "default";

    /**
     * Start of the message of a denial by a rule; the id of the rule follows.
     */
    public static final String DENIED_BY_RULE_PREFIX = "denied by policy rule ";

    /**
     * Message of a denial the default effect of the policy made (no rule matched, or the policy
     * engine fails closed).
     */
    public static final String DENIED_BY_DEFAULT = "denied by default policy";

    /**
     * Kind reported in the audit line of a denied method that has no authorization target, for
     * example {@code tools/list}.
     */
    public static final String REQUEST_LABEL = "request";

    /**
     * A call the policy denied.
     *
     * @param serviceId  ID of the service the request targets
     * @param targetName name of the denied target, the method when it has none
     * @param userId     user ID of the request, may be {@code null}
     * @param agentId    agent ID of the request, may be {@code null}
     * @param arguments  {@code params.arguments} of a {@code tools/call}, may be {@code null}
     * @param decision   decision of the policy
     */
    public record DeniedCall(
        String serviceId,
        String targetName,
        String userId,
        String agentId,
        JsonNode arguments,
        McpPolicyDecision decision
    ) {
    }

    private final McpPolicyEngine engine;
    private final MessageService messageService;
    private final McpAuditLog auditLog;

    public McpPolicyEnforcement(McpPolicyEngine engine, MessageService messageService, McpAuditLog auditLog) {
        this.engine = engine;
        this.messageService = messageService;
        this.auditLog = auditLog;
    }

    /**
     * @return {@code true} when the policy is switched on, with a loaded policy or failing closed
     */
    public boolean isEnabled() {
        return engine.isEnabled();
    }

    /**
     * Evaluates the policy for one request and records the OTel attributes of the decision.
     * Never called when the policy is switched off: the caller checks {@link #isEnabled()}
     * first.
     *
     * @param exchange          exchange of the request
     * @param serviceId         ID of the service the request targets
     * @param method            MCP method of the request, for example {@code tools/call}
     * @param targetName        name of the tool or of the other target of the request
     * @param userId            user ID of the request, {@code null} when there is none
     * @param agentId           agent ID of the request, {@code null} when there is none
     * @param argumentsOrParams arguments of a {@code tools/call} or params of another method
     * @return effect the policy decided and the ID of the rule that decided it
     */
    public McpPolicyDecision decideCall(
        ServerWebExchange exchange,
        String serviceId,
        String method,
        String targetName,
        String userId,
        String agentId,
        JsonNode argumentsOrParams
    ) {
        McpPolicyDecision decision;
        try {
            decision = engine.evaluate(serviceId, method, targetName, userId, agentId, argumentsOrParams);
        } catch (RuntimeException e) {
            log.debug("Evaluation of the MCP policy failed closed: {}", e.getClass().getName());
            decision = McpPolicyDecision.DENY_BY_DEFAULT;
        }
        if (decision == null) {
            // a policy evaluator without a decision never allows the call
            decision = McpPolicyDecision.DENY_BY_DEFAULT;
        }
        OtelRequestContext.of(exchange)
            .mcpPolicyRule(ruleLabel(decision))
            .mcpPolicyDecision(decision.isDeny()
                ? McpAuthorizationDenials.DECISION_DENIED
                : McpAuthorizationDenials.DECISION_ALLOWED);
        return decision;
    }

    /**
     * Decides whether a tool is omitted from a tool list of the caller: only a {@code tools/call}
     * the caller would be denied by a rule WITHOUT {@code when} conditions is hidden. The
     * decision is evaluated for a call without arguments; it is never recorded on the span of
     * the list request.
     *
     * @param serviceId ID of the service the tool belongs to
     * @param toolName  name of the tool as the policy sees it (the tool name before the prefix
     *                  of the aggregated endpoint)
     * @param userId    user ID of the caller, {@code null} when there is none
     * @param agentId   agent ID of the caller, {@code null} when there is none
     * @return {@code true} when the tool is omitted from the list
     */
    public boolean isHidden(String serviceId, String toolName, String userId, String agentId) {
        if (!engine.isEnabled()) {
            return false;
        }
        McpPolicyDecision decision;
        try {
            decision = engine.evaluate(serviceId, McpMessageParser.METHOD_TOOLS_CALL, toolName, userId, agentId,
                null);
        } catch (RuntimeException e) {
            log.debug("Evaluation of the MCP policy failed closed: {}", e.getClass().getName());
            return true;
        }
        if (!decision.isDeny() || (decision.ruleId() == null)) {
            return false;
        }
        return engine.rule(decision.ruleId()).map(rule -> !rule.hasConditions()).orElse(false);
    }

    /**
     * Answers a request the policy denied, after {@link #decideCall} recorded the OTel attributes
     * of the decision: sets the OTel authorization decision and writes the INFO audit line and the
     * audit line of a denied {@code tools/call} for the shared {@link McpAuditLog}, then answers
     * with HTTP 403 and the JSON-RPC error {@value McpJsonRpc#ACCESS_DENIED_CODE}.
     *
     * @param exchange  exchange of the request
     * @param message   parsed request, its id is restored in the response
     * @param kindLabel kind of the denied target, {@value #REQUEST_LABEL} when it has none
     * @param call      the denied call and the decision of the policy
     * @return completion of the denial response
     */
    public Mono<Void> deny(ServerWebExchange exchange, McpMessage message, String kindLabel, DeniedCall call) {
        String denial = denialMessage(call.decision());
        McpAuthorizationDenials.recordPolicyDenial(exchange, messageService, kindLabel, call.targetName(),
            call.serviceId(), call.userId(), denial);
        if (McpMessageParser.METHOD_TOOLS_CALL.equals(message.method())) {
            auditLog.write(messageService, new McpAuditLog.Entry(call.serviceId(), call.targetName(),
                call.userId(), call.agentId(), McpAuditLog.DECISION_DENIED,
                McpAuditLog.policyReason(call.decision()), call.arguments()));
        }
        if (message.isNotification()) {
            // a notification must not receive a JSON-RPC response
            return McpJsonRpc.writeEmpty(exchange, HttpStatus.FORBIDDEN);
        }
        return McpAuthorizationDenials.writePolicyDenial(exchange, message.rawId(), denial);
    }

    /**
     * @param decision decision of the policy
     * @return id of the deciding rule or {@value #DEFAULT_RULE_LABEL} when the default effect decided
     */
    public static String ruleLabel(McpPolicyDecision decision) {
        return StringUtils.defaultIfBlank((decision == null) ? null : decision.ruleId(), DEFAULT_RULE_LABEL);
    }

    /**
     * @param decision decision of the policy
     * @return message of the denial: the rule that denied the call, or the default policy
     */
    public static String denialMessage(McpPolicyDecision decision) {
        String ruleId = (decision == null) ? null : decision.ruleId();
        return StringUtils.isBlank(ruleId) ? DENIED_BY_DEFAULT : DENIED_BY_RULE_PREFIX + ruleId;
    }

    /**
     * @param message parsed request
     * @return kind of the target of the request for the audit line, {@value #REQUEST_LABEL} when
     *     the method has no authorization target
     */
    public static String targetKind(McpMessage message) {
        McpTarget target = message.target();
        return (target == null) ? REQUEST_LABEL : target.kind().label();
    }

    /**
     * @param message parsed request
     * @return name of the target of the request for the audit line: the tool of a
     *     {@code tools/call}, the uri or prompt name of an authorized method, and the method
     *     itself when the method has no authorization target
     */
    public static String targetName(McpMessage message) {
        McpTarget target = message.target();
        if (McpMessageParser.METHOD_TOOLS_CALL.equals(message.method())) {
            return message.toolName();
        }
        return (target == null) ? message.method() : target.name();
    }

}
