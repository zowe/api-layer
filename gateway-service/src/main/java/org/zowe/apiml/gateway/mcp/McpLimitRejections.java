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
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.product.opentelemetry.OtelRequestContext;
import reactor.core.publisher.Mono;

/**
 * Rejection handling shared by every place that enforces the per-tool workload limits: the route
 * filter of the MCP-enabled services and the execution of the tools generated from OpenAPI
 * documents.
 * <p>
 * Both record the limit in the OTel attributes of the request ({@code zowe.apiml.mcp.limit}),
 * write the same INFO audit line and answer with HTTP 429, the {@code Retry-After} header and
 * the JSON-RPC error {@value McpJsonRpc#LIMIT_EXCEEDED_CODE} carrying the request id. The audit
 * line carries the service, the tool, the user, the agent and the limit, never a tool argument,
 * a result or a credential.
 */
@Slf4j
public final class McpLimitRejections {

    private McpLimitRejections() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * Records a rejection: the OTel attribute of the limit is set and the INFO audit line is
     * written.
     *
     * @param exchange       exchange of the rejected request
     * @param messageService message service of the Gateway
     * @param limit          limit that rejected the call ({@value McpWorkloadLimiter#LIMIT_RATE} or
     *                       {@value McpWorkloadLimiter#LIMIT_CONCURRENCY})
     * @param serviceId      ID of the service the tool belongs to
     * @param tool           name of the tool
     * @param userId         mapped z/OS user id of the request, may be {@code null}
     * @param agentId        agent id of the request, may be {@code null}
     */
    public static void recordRejection(
        ServerWebExchange exchange,
        MessageService messageService,
        String limit,
        String serviceId,
        String tool,
        String userId,
        String agentId
    ) {
        OtelRequestContext.of(exchange).mcpLimit(limit);
        log.info(messageService.createMessage(
            McpWorkloadLimiter.LIMIT_EXCEEDED_KEY,
            auditText(tool),
            auditText(serviceId),
            auditText(userId),
            auditText(agentId),
            auditText(limit)
        ).mapToLogMessage());
    }

    /**
     * Builds the rejection of a call: HTTP 429, the {@code Retry-After} header and the JSON-RPC
     * error {@value McpJsonRpc#LIMIT_EXCEEDED_CODE} carrying the request id.
     *
     * @param exchange          exchange the rejection is written to
     * @param rawId             JSON value of the request id, {@code null} for a notification
     * @param limit             limit that rejected the call
     * @param retryAfterSeconds seconds the caller should wait before retrying
     * @return completion of the rejection response
     */
    public static Mono<Void> writeRejection(
        ServerWebExchange exchange,
        String rawId,
        String limit,
        long retryAfterSeconds
    ) {
        exchange.getResponse().getHeaders().set(HttpHeaders.RETRY_AFTER,
            String.valueOf(retryAfterSeconds(retryAfterSeconds)));
        return McpJsonRpc.writeError(exchange, HttpStatus.TOO_MANY_REQUESTS,
            McpJsonRpc.LIMIT_EXCEEDED_CODE, message(limit), rawId);
    }

    /**
     * @param limit limit that rejected the call
     * @return message of the JSON-RPC rejection, naming the limit
     */
    public static String message(String limit) {
        return "Tool call rejected: the " + StringUtils.defaultString(limit) + " limit of the tool was exceeded";
    }

    private static long retryAfterSeconds(long retryAfterSeconds) {
        return Math.max(1L, retryAfterSeconds);
    }

    private static String auditText(String value) {
        return StringUtils.defaultIfBlank(value, McpWorkloadLimiter.MISSING_ID).replace('\r', '_').replace('\n', '_');
    }

}
