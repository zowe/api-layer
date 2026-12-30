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
import org.springframework.stereotype.Component;
import org.zowe.apiml.message.core.MessageService;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Startup and state of the embedded policy engine (decision G5 of #5108): one shared component the
 * MCP route filters and the aggregated endpoint (including the generated OpenAPI tools) will
 * consult in the enforcement step (decision G6).
 * <p>
 * With {@code apiml.mcp.policy.enabled} off no policy file is read and the evaluator is never
 * consulted. With the switch on the file {@code apiml.mcp.policy.file} is read and validated at
 * startup; a file that cannot be read or is not valid is logged as an error and every evaluated
 * call is denied (fail closed) until the Gateway is restarted with a valid file, while the
 * Gateway keeps starting. The policy file content, its rules and the arguments of any call are
 * never logged.
 */
@Slf4j
@Component
public class McpPolicyEngine {

    /**
     * Message key of the error logged when the policy file cannot be read or is not valid.
     */
    public static final String POLICY_INVALID_KEY = "org.zowe.apiml.gateway.mcp.policyInvalid";

    private final McpPolicyEvaluator evaluator;

    public McpPolicyEngine(McpPolicyProperties properties, MessageService messageService) {
        this.evaluator = properties.isEnabled() ? load(properties.getFile(), messageService) : null;
    }

    private static McpPolicyEvaluator load(String file, MessageService messageService) {
        try {
            if (file == null) {
                throw new McpPolicyException("no policy file is configured in 'apiml.mcp.policy.file'");
            }
            return new McpRuleEvaluator(McpPolicyLoader.load(Files.readString(Path.of(file),
                StandardCharsets.UTF_8)));
        } catch (IOException | RuntimeException e) {
            log.error(messageService.createMessage(POLICY_INVALID_KEY, auditText(file), auditText(reasonOf(e)))
                .mapToLogMessage());
            return new McpDenyAllPolicyEvaluator();
        }
    }

    /**
     * @return {@code true} when the policy is switched on, with a loaded policy or failing closed
     */
    public boolean isEnabled() {
        return evaluator != null;
    }

    /**
     * @return the evaluator to consult, empty when the policy is switched off
     */
    public Optional<McpPolicyEvaluator> evaluator() {
        return Optional.ofNullable(evaluator);
    }

    /**
     * Looks up a rule of the loaded policy, for the enforcement that has to know whether the
     * rule that decided a call is conditional on the arguments (decision G6 of #5108).
     *
     * @param ruleId ID of the rule
     * @return the rule, empty when the policy is switched off, fails closed, or has no such rule
     */
    public Optional<McpPolicyRule> rule(String ruleId) {
        if ((ruleId == null) || !(evaluator instanceof McpRuleEvaluator ruleEvaluator)) {
            return Optional.empty();
        }
        for (McpPolicyRule rule : ruleEvaluator.getPolicy().rules()) {
            if (ruleId.equals(rule.id())) {
                return Optional.of(rule);
            }
        }
        return Optional.empty();
    }

    /**
     * Evaluates the policy for one MCP request. Never called when the policy is switched off:
     * the caller checks {@link #isEnabled()} first.
     *
     * @param serviceId         ID of the service the request targets
     * @param method            MCP method of the request, for example {@code tools/call}
     * @param target            name of the tool or of the other target of the request
     * @param userId            user ID of the request, {@code null} when there is none
     * @param agentId           agent ID of the request, {@code null} when there is none
     * @param argumentsOrParams arguments of a {@code tools/call} or params of another method
     * @return effect the policy decided and the ID of the rule that decided it
     * @throws IllegalStateException when the policy is switched off
     */
    public McpPolicyDecision evaluate(String serviceId, String method, String target, String userId, String agentId,
                                      JsonNode argumentsOrParams) {
        if (evaluator == null) {
            throw new IllegalStateException("The MCP policy engine is off: 'apiml.mcp.policy.enabled' is false");
        }
        return evaluator.evaluate(serviceId, method, target, userId, agentId, argumentsOrParams);
    }

    private static String reasonOf(Exception e) {
        if (e instanceof McpPolicyException) {
            return StringUtils.defaultString(e.getMessage());
        }
        String message = e.getMessage();
        return e.getClass().getSimpleName() + ((message == null) ? "" : ": " + message);
    }

    private static String auditText(String value) {
        return StringUtils.defaultString(value).replace('\r', '_').replace('\n', '_');
    }

}
