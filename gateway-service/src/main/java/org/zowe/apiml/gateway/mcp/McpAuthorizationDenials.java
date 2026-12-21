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

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.product.opentelemetry.OtelRequestContext;
import reactor.core.publisher.Mono;

/**
 * Denial handling shared by every place that authorizes an MCP target against SAF: the route
 * filter of the MCP-enabled services (decision E5) and the execution of the tools generated from
 * OpenAPI documents (decision F9). Both record the decision in the OTel attributes of the
 * request, write the same INFO audit line and answer with HTTP 403 and the JSON-RPC error
 * {@value McpJsonRpc#ACCESS_DENIED_CODE}.
 * <p>
 * The audit line carries the target, the service ID, the mapped user ID and the agent ID, never
 * a tool argument, a result or a credential.
 */
@Slf4j
public final class McpAuthorizationDenials {

    /**
     * Message key of the INFO audit line logged for a denied MCP target.
     */
    public static final String AUTHORIZATION_DENIED_KEY = "org.zowe.apiml.gateway.mcp.authorizationDenied";

    /**
     * Message key of the INFO audit line logged for a denied {@code tools/call} of a tool whose
     * definition is not pinned as the Gateway requires (decision G2 of #5108).
     */
    public static final String DEFINITION_DENIED_KEY = "org.zowe.apiml.gateway.mcp.definitionDenied";

    /**
     * Message key of the INFO audit line logged for an MCP request denied by the embedded policy
     * engine (decision G6 of #5108).
     */
    public static final String POLICY_DENIED_KEY = "org.zowe.apiml.gateway.mcp.policyDenied";

    /**
     * OTel decision recorded when the target was authorized.
     */
    public static final String DECISION_ALLOWED = "allowed";

    /**
     * OTel decision recorded when the target was denied.
     */
    public static final String DECISION_DENIED = "denied";

    /**
     * OTel decision recorded when no authorization took place.
     */
    public static final String DECISION_NOT_EVALUATED = "not_evaluated";

    private McpAuthorizationDenials() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * Records a denial: the OTel decision of the request is set to {@value #DECISION_DENIED} and
     * the INFO audit line is written.
     *
     * @param exchange      exchange of the denied request
     * @param messageService message service of the Gateway
     * @param kind          kind of the denied target
     * @param targetName    name of the denied target (tool name, resource URI or prompt name)
     * @param serviceId     ID of the service the target belongs to
     * @param userId        mapped z/OS user ID of the request, may be {@code null}
     */
    public static void recordDenial(
        ServerWebExchange exchange,
        MessageService messageService,
        McpSafProfile.Kind kind,
        String targetName,
        String serviceId,
        String userId
    ) {
        recordDecision(exchange, DECISION_DENIED);
        log.info(messageService.createMessage(
            AUTHORIZATION_DENIED_KEY,
            kind.label(),
            auditText(targetName),
            auditText(serviceId),
            auditText(userId),
            auditText(McpAgentIdentity.recorded(exchange))
        ).mapToLogMessage());
    }

    /**
     * Builds the JSON-RPC denial of a target: HTTP 403 with the JSON-RPC error
     * {@value McpJsonRpc#ACCESS_DENIED_CODE} carrying the request id.
     *
     * @param exchange   exchange the denial is written to
     * @param rawId      JSON value of the request id, {@code null} for a notification
     * @param kind       kind of the denied target
     * @param targetName name of the denied target
     * @return completion of the denial response
     */
    public static Mono<Void> writeDenial(
        ServerWebExchange exchange,
        String rawId,
        McpSafProfile.Kind kind,
        String targetName
    ) {
        return McpJsonRpc.writeError(exchange, HttpStatus.FORBIDDEN, McpJsonRpc.ACCESS_DENIED_CODE,
            denialMessage(kind, targetName), rawId);
    }

    /**
     * Records the denial of a {@code tools/call} whose tool definition is changed, unpinned or was
     * never listed (decision G2 of #5108): the OTel decision of the request is set to
     * {@value #DECISION_DENIED} and the INFO audit line naming the reason is written.
     *
     * @param exchange       exchange of the denied request
     * @param messageService message service of the Gateway
     * @param toolName       name of the denied tool
     * @param serviceId      ID of the service the tool belongs to
     * @param userId         mapped z/OS user ID of the request, may be {@code null}
     * @param status         pin status that denied the call
     */
    public static void recordDefinitionDenial(
        ServerWebExchange exchange,
        MessageService messageService,
        String toolName,
        String serviceId,
        String userId,
        McpToolPinning.PinStatus status
    ) {
        recordDecision(exchange, DECISION_DENIED);
        log.info(messageService.createMessage(
            DEFINITION_DENIED_KEY,
            auditText(toolName),
            auditText(serviceId),
            auditText(userId),
            auditText(McpAgentIdentity.recorded(exchange)),
            auditText(definitionDenialMessage(status))
        ).mapToLogMessage());
    }

    /**
     * Builds the JSON-RPC denial of a {@code tools/call} whose tool definition is changed,
     * unpinned or was never listed: HTTP 403 with the JSON-RPC error
     * {@value McpJsonRpc#ACCESS_DENIED_CODE} carrying the request id.
     *
     * @param exchange exchange the denial is written to
     * @param rawId    JSON value of the request id, {@code null} for a notification
     * @param status   pin status that denies the call
     * @return completion of the denial response
     */
    public static Mono<Void> writeDefinitionDenial(
        ServerWebExchange exchange,
        String rawId,
        McpToolPinning.PinStatus status
    ) {
        return McpJsonRpc.writeError(exchange, HttpStatus.FORBIDDEN, McpJsonRpc.ACCESS_DENIED_CODE,
            definitionDenialMessage(status), rawId);
    }

    /**
     * Records the denial of an MCP request by the embedded policy engine (decision G6 of #5108):
     * the OTel decision of the request is set to {@value #DECISION_DENIED} and the INFO audit
     * line naming the denial is written.
     *
     * @param exchange       exchange of the denied request
     * @param messageService message service of the Gateway
     * @param targetKind     kind of the denied target ({@code tool}, {@code resource},
     *                       {@code prompt} or {@code request})
     * @param targetName     name of the denied target (tool name, resource URI, prompt name or
     *                       the MCP method of a request without a target)
     * @param serviceId      ID of the service the request targets
     * @param userId         mapped z/OS user ID of the request, may be {@code null}
     * @param denial         message of the denial naming the rule or the default policy
     */
    public static void recordPolicyDenial(
        ServerWebExchange exchange,
        MessageService messageService,
        String targetKind,
        String targetName,
        String serviceId,
        String userId,
        String denial
    ) {
        recordDecision(exchange, DECISION_DENIED);
        log.info(messageService.createMessage(
            POLICY_DENIED_KEY,
            auditText(targetKind),
            auditText(targetName),
            auditText(serviceId),
            auditText(userId),
            auditText(McpAgentIdentity.recorded(exchange)),
            auditText(denial)
        ).mapToLogMessage());
    }

    /**
     * Builds the JSON-RPC denial of a request the embedded policy engine denied (decision G6 of
     * #5108): HTTP 403 with the JSON-RPC error {@value McpJsonRpc#ACCESS_DENIED_CODE} carrying
     * the request id and the message naming the rule or the default policy.
     *
     * @param exchange exchange the denial is written to
     * @param rawId    JSON value of the request id, {@code null} for a notification
     * @param denial   message of the denial naming the rule or the default policy
     * @return completion of the denial response
     */
    public static Mono<Void> writePolicyDenial(ServerWebExchange exchange, String rawId, String denial) {
        return McpJsonRpc.writeError(exchange, HttpStatus.FORBIDDEN, McpJsonRpc.ACCESS_DENIED_CODE, denial, rawId);
    }

    /**
     * @param status pin status that denies the call
     * @return message of the JSON-RPC denial naming the reason: the definition changed since it was
     *     pinned, it is not pinned, or the tool was never listed
     */
    public static String definitionDenialMessage(McpToolPinning.PinStatus status) {
        return StringUtils.defaultString((status == null) ? null : status.reason());
    }

    /**
     * @param kind       kind of the denied target
     * @param targetName name of the denied target
     * @return message of the JSON-RPC denial
     */
    public static String denialMessage(McpSafProfile.Kind kind, String targetName) {
        return "Access to " + kind.label() + " '" + StringUtils.defaultString(targetName) + "' is denied";
    }

    /**
     * Records the authorization decision in the OTel attributes of the request.
     *
     * @param exchange exchange of the request
     * @param decision one of the {@code DECISION_*} constants
     */
    public static void recordDecision(ServerWebExchange exchange, String decision) {
        OtelRequestContext.of(exchange).mcpAuthorizationDecision(decision);
    }

    private static String auditText(String value) {
        return StringUtils.defaultString(value).replace('\r', '_').replace('\n', '_');
    }

}
