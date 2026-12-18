/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.product.opentelemetry;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.annotations.VisibleForTesting;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.common.AttributesBuilder;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.auth.AuthenticationScheme;
import org.zowe.apiml.product.logging.OpenTelemetryLogsFilter;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
public final class OtelRequestContext {

    public static final String OTEL_CONTEXT = "otel-context";

    private static final String OK = "OK";
    private static final String ERROR = "ERROR";
    public static final String BASIC_AUTH_TYPE = "BASIC";

    private static final String OTEL_ATTRIBUTE_METHOD = "http.request.method";
    private static final String OTEL_ATTRIBUTE_SCHEME = "url.scheme";
    private static final String OTEL_ATTRIBUTE_PATH = "url.path";
    private static final String OTEL_ATTRIBUTE_RESPONSE_CODE = "service.response_code";
    private static final String OTEL_ATTRIBUTE_SERVICE_ID = "service.id";
    private static final String OTEL_ATTRIBUTE_INSTANCE_ID = "service.instance.id";
    private static final String OTEL_ATTRIBUTE_AUTH_METHOD = "auth.service.auth.method";
    private static final String OTEL_ATTRIBUTE_AUTH_SOURCE_TYPE = "auth.method";
    private static final String OTEL_ATTRIBUTE_AUTH_STATUS = "auth.status";
    private static final String OTEL_ATTRIBUTE_AUTH_ERROR_TYPE = "auth.error.type";
    private static final String OTEL_ATTRIBUTE_AUTH_ERROR_MESSAGE = "auth.error.message";
    private static final String OTEL_ATTRIBUTE_USER_ID = "user.id";
    private static final String OTEL_ATTRIBUTE_DISTRIBUTED_USER_ID = "user.distributed.id";
    /**
     * Agent identity of the request: the OAuth client of the validated access token
     * (name pending alignment with the OTel MCP semantic conventions).
     */
    public static final String OTEL_ATTRIBUTE_AGENT_ID = "zowe.apiml.agent.id";

    /**
     * MCP attributes of the request span (OTel MCP semantic conventions, development status).
     */
    public static final String OTEL_ATTRIBUTE_MCP_METHOD_NAME = "mcp.method.name";
    public static final String OTEL_ATTRIBUTE_MCP_SESSION_ID = "mcp.session.id";
    public static final String OTEL_ATTRIBUTE_MCP_PROTOCOL_VERSION = "mcp.protocol.version";
    public static final String OTEL_ATTRIBUTE_JSONRPC_REQUEST_ID = "jsonrpc.request.id";
    public static final String OTEL_ATTRIBUTE_GEN_AI_TOOL_NAME = "gen_ai.tool.name";
    /**
     * URI of the resource a {@code resources/read} or {@code resources/subscribe} request reads.
     */
    public static final String OTEL_ATTRIBUTE_MCP_RESOURCE_URI = "mcp.resource.uri";
    /**
     * Name of the prompt a {@code prompts/get} request asks for.
     */
    public static final String OTEL_ATTRIBUTE_GEN_AI_PROMPT_NAME = "gen_ai.prompt.name";
    /**
     * Decision of the per-target SAF authorization: {@code allowed}, {@code denied} or
     * {@code not_evaluated}.
     */
    public static final String OTEL_ATTRIBUTE_MCP_AUTHORIZATION_DECISION = "zowe.apiml.mcp.authorization.decision";
    /**
     * Service ID of the MCP-enabled service the aggregated MCP request is forwarded to.
     */
    public static final String OTEL_ATTRIBUTE_MCP_TARGET_SERVICE = "zowe.apiml.mcp.target.service";
    /**
     * Workload limit that rejected a {@code tools/call}: {@code rate} or {@code concurrency}.
     */
    public static final String OTEL_ATTRIBUTE_MCP_LIMIT = "zowe.apiml.mcp.limit";
    /**
     * Pin status of the tool a {@code tools/call} targets: {@code pinned}, {@code changed},
     * {@code unpinned} or {@code never_listed}.
     */
    public static final String OTEL_ATTRIBUTE_MCP_PIN_STATUS = "zowe.apiml.mcp.pin.status";
    /**
     * Rule of the embedded policy engine that decided a request: the ID of the rule, or
     * {@code default} when the default effect of the policy decided.
     */
    public static final String OTEL_ATTRIBUTE_MCP_POLICY_RULE = "zowe.apiml.mcp.policy.rule";
    /**
     * Decision of the embedded policy engine about a request: {@code allowed} or {@code denied}.
     */
    public static final String OTEL_ATTRIBUTE_MCP_POLICY_DECISION = "zowe.apiml.mcp.policy.decision";

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private AttributesBuilder attributesBuilder = Attributes.builder();

    // this mart is for other codes to mark a specific call of creating. By marking a specific version could be selected
    private AtomicBoolean marked = new AtomicBoolean(false);

    private OtelRequestContext() {
    }

    public static OtelRequestContext of(ServerWebExchange exchange) {
        return (OtelRequestContext) exchange.getAttributes().computeIfAbsent(OTEL_CONTEXT, key -> new OtelRequestContext());
    }

    public boolean mark() {
        return marked.compareAndSet(false, true);
    }

    public OtelRequestContext put(final String key, final String value) {
        attributesBuilder.put(key, value);
        return this;
    }

    public OtelRequestContext method(HttpMethod httpMethod) {
        return put(OTEL_ATTRIBUTE_METHOD, String.valueOf(httpMethod));
    }

    public OtelRequestContext scheme(String scheme) {
        return put(OTEL_ATTRIBUTE_SCHEME, scheme);
    }

    public OtelRequestContext path(String path) {
        return put(OTEL_ATTRIBUTE_PATH, path);
    }

    public OtelRequestContext responseCode(int status) {
        return put(OTEL_ATTRIBUTE_RESPONSE_CODE, String.valueOf(status));
    }

    public OtelRequestContext serviceId(String serviceId) {
        return put(OTEL_ATTRIBUTE_SERVICE_ID, StringUtils.lowerCase(serviceId));
    }

    public OtelRequestContext instanceId(String instanceId) {
        return put(OTEL_ATTRIBUTE_INSTANCE_ID, StringUtils.lowerCase(instanceId));
    }

    public OtelRequestContext authMethod(AuthenticationScheme authenticationScheme) {
        return put(OTEL_ATTRIBUTE_AUTH_METHOD, String.valueOf(authenticationScheme));
    }

    public OtelRequestContext authMethod(String authenticationScheme) {
        return put(OTEL_ATTRIBUTE_AUTH_METHOD, authenticationScheme);
    }

    public OtelRequestContext authenticationFailed() {
        return put(OTEL_ATTRIBUTE_AUTH_STATUS, ERROR);
    }

    public OtelRequestContext authErrorType(String authErrorType) {
        return put(OTEL_ATTRIBUTE_AUTH_ERROR_TYPE, authErrorType);
    }

    public OtelRequestContext authErrorMessage(String authErrorMessage) {
        return put(OTEL_ATTRIBUTE_AUTH_ERROR_MESSAGE, authErrorMessage);
    }

    public OtelRequestContext authenticationSuccess() {
        return put(OTEL_ATTRIBUTE_AUTH_STATUS, OK);
    }

    public OtelRequestContext userId(String userId) {
        return put(OTEL_ATTRIBUTE_USER_ID, StringUtils.upperCase(userId));
    }

    public OtelRequestContext distributedIds(List<String> distributedIds) {
        attributesBuilder.put(OTEL_ATTRIBUTE_DISTRIBUTED_USER_ID, distributedIds.toArray(new String[0]));
        return this;
    }

    public OtelRequestContext authSourceType(String authSourceType) {
        return put(OTEL_ATTRIBUTE_AUTH_SOURCE_TYPE, authSourceType);
    }

    public OtelRequestContext agentId(String agentId) {
        return put(OTEL_ATTRIBUTE_AGENT_ID, agentId);
    }

    public OtelRequestContext mcpMethodName(String methodName) {
        return put(OTEL_ATTRIBUTE_MCP_METHOD_NAME, methodName);
    }

    public OtelRequestContext mcpSessionId(String sessionId) {
        return put(OTEL_ATTRIBUTE_MCP_SESSION_ID, sessionId);
    }

    public OtelRequestContext mcpProtocolVersion(String protocolVersion) {
        return put(OTEL_ATTRIBUTE_MCP_PROTOCOL_VERSION, protocolVersion);
    }

    public OtelRequestContext jsonRpcRequestId(String requestId) {
        return put(OTEL_ATTRIBUTE_JSONRPC_REQUEST_ID, requestId);
    }

    public OtelRequestContext genAiToolName(String toolName) {
        return put(OTEL_ATTRIBUTE_GEN_AI_TOOL_NAME, toolName);
    }

    public OtelRequestContext mcpResourceUri(String resourceUri) {
        return put(OTEL_ATTRIBUTE_MCP_RESOURCE_URI, resourceUri);
    }

    public OtelRequestContext genAiPromptName(String promptName) {
        return put(OTEL_ATTRIBUTE_GEN_AI_PROMPT_NAME, promptName);
    }

    public OtelRequestContext mcpAuthorizationDecision(String decision) {
        return put(OTEL_ATTRIBUTE_MCP_AUTHORIZATION_DECISION, decision);
    }

    /**
     * Records the MCP-enabled service a request of the aggregated MCP endpoint targets.
     *
     * @param serviceId ID of the target service, recorded in lower case like the MCP tool names
     */
    public OtelRequestContext mcpTargetService(String serviceId) {
        return put(OTEL_ATTRIBUTE_MCP_TARGET_SERVICE, StringUtils.lowerCase(serviceId));
    }

    /**
     * Records the workload limit that rejected a {@code tools/call}.
     *
     * @param limit {@code rate} or {@code concurrency}
     */
    public OtelRequestContext mcpLimit(String limit) {
        return put(OTEL_ATTRIBUTE_MCP_LIMIT, limit);
    }

    /**
     * Records the pin status of the tool a {@code tools/call} targets.
     *
     * @param status {@code pinned}, {@code changed}, {@code unpinned} or {@code never_listed}
     */
    public OtelRequestContext mcpPinStatus(String status) {
        return put(OTEL_ATTRIBUTE_MCP_PIN_STATUS, status);
    }

    /**
     * Records the rule of the embedded policy engine that decided the request.
     *
     * @param rule ID of the rule, or {@code default} when the default effect decided
     */
    public OtelRequestContext mcpPolicyRule(String rule) {
        return put(OTEL_ATTRIBUTE_MCP_POLICY_RULE, rule);
    }

    /**
     * Records the decision of the embedded policy engine about the request.
     *
     * @param decision {@code allowed} or {@code denied}
     */
    public OtelRequestContext mcpPolicyDecision(String decision) {
        return put(OTEL_ATTRIBUTE_MCP_POLICY_DECISION, decision);
    }

    @VisibleForTesting
    ObjectMapper getObjectMapper() {
        return OBJECT_MAPPER;
    }

    @Override
    public String toString() {
        var attributes = attributesBuilder.build();
        try {
            return getObjectMapper().writeValueAsString(attributes.asMap());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize attributes", e);
        }
    }

    protected Logger getOtelLogger() {
        return LoggerFactory.getLogger(OpenTelemetryLogsFilter.OTEL_LOGGER_NAME);
    }

    public void issue() {
        var logger = getOtelLogger();
        if (logger.isInfoEnabled()) {
            logger.info(toString());
        }
    }

}
