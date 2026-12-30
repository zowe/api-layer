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
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;
import org.zowe.apiml.message.core.Message;
import org.zowe.apiml.message.core.MessageService;

/**
 * Audit of the MCP tool calls (decision G3 of #5108): one INFO line on the dedicated logger
 * {@value #LOGGER_NAME} for every {@code tools/call} that reached a Gateway decision — allowed,
 * or denied by SAF authorization, the pinning of the tool definitions, the policy or the workload
 * limits — carrying the service, the tool, the user, the agent, the decision, the reason and the
 * REDACTED arguments of the call (see {@link McpArgumentRedactor}).
 * <p>
 * This is the one shared component of the audit of both {@code tools/call} requests on the MCP
 * routes and the calls of the tools generated from OpenAPI documents on the aggregated endpoint.
 * The result of a tool call and every request or response body are never passed to it.
 * <p>
 * With {@code apiml.mcp.audit.arguments.enabled} false (the default) nothing is logged and the
 * denial lines of the individual controls stay the only lines.
 */
@Component
public class McpAuditLog {

    /**
     * Name of the dedicated logger of the MCP tool call audit.
     */
    public static final String LOGGER_NAME = "org.zowe.apiml.gateway.mcp.audit";

    /**
     * Message key of the audit line of one MCP tool call.
     */
    public static final String AUDIT_KEY = "org.zowe.apiml.gateway.mcp.toolCallAudit";

    /**
     * Decision of a call the Gateway let through.
     */
    public static final String DECISION_ALLOWED = McpAuthorizationDenials.DECISION_ALLOWED;

    /**
     * Decision of a call the Gateway denied.
     */
    public static final String DECISION_DENIED = McpAuthorizationDenials.DECISION_DENIED;

    /**
     * Reason of a call no control restricted.
     */
    public static final String REASON_NONE = McpWorkloadLimiter.MISSING_ID;

    /**
     * Reason of a call denied by the SAF authorization.
     */
    public static final String REASON_SAF = "saf";

    /**
     * Start of the reason of a call rejected by a workload limit: {@code limit:rate} or
     * {@code limit:concurrency}.
     */
    public static final String REASON_LIMIT_PREFIX = "limit:";

    /**
     * Start of the reason of a call denied by the pinning of the tool definitions:
     * {@code pinning:changed}, {@code pinning:unpinned} or {@code pinning:never_listed}.
     */
    public static final String REASON_PINNING_PREFIX = "pinning:";

    /**
     * Start of the reason of a call denied by the embedded policy engine: {@code policy:<id>} for
     * the rule that denied the call, {@code policy:default} when the default effect of the
     * policy decided.
     */
    public static final String REASON_POLICY_PREFIX = "policy:";

    private static final Logger AUDIT = LoggerFactory.getLogger(LOGGER_NAME);

    /**
     * One {@code tools/call} that reached a Gateway decision.
     *
     * @param serviceId ID of the service the tool belongs to
     * @param tool      name of the tool
     * @param userId    mapped z/OS user ID of the request, may be {@code null}
     * @param agentId   agent ID of the request, may be {@code null}
     * @param decision  {@value #DECISION_ALLOWED} or {@value #DECISION_DENIED}
     * @param reason    reason of the decision ({@value #REASON_NONE}, {@value #REASON_SAF}, a
     *                  {@value #REASON_LIMIT_PREFIX}, {@value #REASON_PINNING_PREFIX} or
     *                  {@value #REASON_POLICY_PREFIX} reason)
     * @param arguments {@code params.arguments} of the request, {@code null} when absent
     */
    public record Entry(
        String serviceId,
        String tool,
        String userId,
        String agentId,
        String decision,
        String reason,
        JsonNode arguments
    ) {
    }

    private final McpAuditProperties properties;
    private final McpArgumentRedactor redactor;

    public McpAuditLog(McpAuditProperties properties) {
        this.properties = properties;
        this.redactor = new McpArgumentRedactor(properties);
    }

    /**
     * @return reason of a call denied by the pin status of its tool
     */
    public static String pinningReason(McpToolPinning.PinStatus status) {
        return REASON_PINNING_PREFIX + ((status == null) ? McpWorkloadLimiter.MISSING_ID : status.label());
    }

    /**
     * @param decision decision of the embedded policy engine denying the call
     * @return reason of a call denied by the policy: {@code policy:<id>}, or {@code policy:default}
     *     when the default effect of the policy decided
     */
    public static String policyReason(McpPolicyDecision decision) {
        return REASON_POLICY_PREFIX + McpPolicyEnforcement.ruleLabel(decision);
    }

    /**
     * @param limit limit that rejected the call ({@value McpWorkloadLimiter#LIMIT_RATE} or
     *              {@value McpWorkloadLimiter#LIMIT_CONCURRENCY})
     * @return reason of a call rejected by a workload limit
     */
    public static String limitReason(String limit) {
        return REASON_LIMIT_PREFIX + StringUtils.defaultIfBlank(limit, McpWorkloadLimiter.MISSING_ID);
    }

    /**
     * @return {@code true} when the audit line is written
     */
    public boolean isEnabled() {
        return properties.isEnabled();
    }

    /**
     * Writes the audit line of one {@code tools/call} that reached a Gateway decision; with the
     * switch off it writes nothing.
     * <p>
     * The message service escapes its text into HTML entities (it serves the API responses as
     * well); the audit line is a plain log line whose arguments have to stay a JSON document, so
     * the escaping of the message is undone before it is logged.
     *
     * @param messageService message service of the Gateway
     * @param entry          the audited call and its decision
     */
    public void write(MessageService messageService, Entry entry) {
        if (!properties.isEnabled() || !AUDIT.isInfoEnabled()) {
            return;
        }
        Message message = messageService.createMessage(
            AUDIT_KEY,
            auditText(entry.tool()),
            auditText(entry.serviceId()),
            auditText(entry.userId()),
            auditText(entry.agentId()),
            auditText(entry.decision()),
            auditText(entry.reason()),
            redactor.redact(entry.arguments())
        );
        AUDIT.info(HtmlUtils.htmlUnescape(message.mapToLogMessage()));
    }

    private static String auditText(String value) {
        return StringUtils.defaultIfBlank(value, McpWorkloadLimiter.MISSING_ID).replace('\r', '_').replace('\n', '_');
    }

}
