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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.util.UriUtils;
import org.zowe.apiml.eurekaservice.client.util.EurekaMetadataParser;
import org.zowe.apiml.gateway.mcp.McpOpenApiToolGenerator.Operation;
import org.zowe.apiml.gateway.mcp.McpOpenApiToolGenerator.Parameter;
import org.zowe.apiml.gateway.mcp.McpOpenApiTools.ResolvedTool;
import org.zowe.apiml.mcp.ConditionalOnMcpEnabled;
import org.zowe.apiml.mcp.McpDelegation;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.product.routing.RoutedService;
import org.zowe.apiml.product.routing.RoutedServices;
import org.zowe.apiml.product.routing.ServiceType;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Executes a {@code tools/call} of a tool generated from an OpenAPI document (decision F9 of
 * #5108).
 * <p>
 * The arguments of the call are validated against the operation the tool was generated from
 * before any HTTP request is made: a missing required argument, a path parameter of another type
 * than the document declares and an argument that is not an object are answered with JSON-RPC
 * error {@code -32602}. The request is built from the operation: path parameters are substituted
 * and URL-encoded, query and header parameters are added and an {@code application/json} request
 * body is serialized from the {@code body} argument.
 * <p>
 * The request goes through the Gateway's own route for the service (loopback to the Gateway's
 * external URL, the gateway path derived from the path of the operation with the routes of the
 * service, see {@link RoutedServices}) carrying the credential of the originating client, so the
 * authentication scheme of the service applies. When {@code apiml.mcp.authorization.enabled} is
 * on, the call is authorized against SAF with the E5 profile of the tool
 * ({@code <prefix>MCP.<SERVICEID>.<TOOL>} with the generated name before prefixing) for the
 * authenticated principal of the aggregated request; a denied or failing authorization never
 * reaches the service and is answered with HTTP 403 and JSON-RPC error {@code -32003} after the
 * shared INFO audit line (see {@link McpAuthorizationDenials}).
 * <p>
 * Every {@code tools/call} of a generated tool that reached a Gateway decision — allowed, or
 * denied by the SAF authorization, the embedded policy engine or the workload limits — writes
 * one audit line with its REDACTED arguments through the shared {@link McpAuditLog}, exactly
 * like a call of a real MCP tool on an MCP route (decision G3 of #5108). The policy is
 * evaluated after the SAF decision and before the workload limits (decision G6 of #5108), so
 * a call SAF denied never reaches the policy and a denied call never consumes a token or a
 * slot. The result of the call is never logged.
 * <p>
 * The result is {@code content=[{type:"text", text:<body>}]}, with {@code structuredContent} when
 * the body is a JSON object, {@code isError=true} for an HTTP status of 400 or above and for a
 * body longer than {@code apiml.mcp.maxResponseBodySize} (which is truncated to the limit).
 * Never logs arguments or bodies above debug level.
 */
@Slf4j
@ConditionalOnMcpEnabled
@Component
public class McpOpenApiToolExecutor {

    private static final String FIELD_BODY = "body";
    private static final String FIELD_CONTENT = "content";
    private static final String FIELD_TYPE = "type";
    private static final String FIELD_TEXT = "text";
    private static final String FIELD_IS_ERROR = "isError";
    private static final String FIELD_STRUCTURED_CONTENT = "structuredContent";
    private static final String CONTENT_TYPE_TEXT = "text";
    private static final String TYPE_STRING = "string";
    private static final String TYPE_INTEGER = "integer";
    private static final String TYPE_NUMBER = "number";
    private static final String TYPE_BOOLEAN = "boolean";
    private static final int HTTP_ERROR_STATUS = 400;

    /**
     * Headers that are never taken from a tool argument: the credential and the routing of the
     * request are owned by the Gateway.
     */
    private static final Set<String> RESERVED_HEADERS = Set.of(
        "authorization", "cookie", "client-cert", "x-forward-to", McpDelegation.ROUTE_HEADER.toLowerCase(Locale.ROOT)
    );

    private final WebClient client;
    private final McpProperties mcpProperties;
    private final McpResponseProperties responseProperties;
    private final McpAggregationProperties aggregationProperties;
    private final McpAuthorizer authorizer;
    private final McpAuthorizationProperties authorizationProperties;
    private final McpWorkloadLimiter limiter;
    private final McpPolicyEnforcement policy;
    private final ObjectMapper objectMapper;
    private final MessageService messageService;
    private final McpAuditLog auditLog;
    private final McpDelegationProperties delegationProperties;

    /**
     * Creates the executor with the Gateway service HTTP client (client certificate, mTLS).
     *
     * @param webClient              Gateway service HTTP client
     * @param mcpProperties          configuration with the external URL of the Gateway
     * @param responseProperties     configuration of the response body limit
     * @param aggregationProperties  configuration of the generated tool call timeout
     * @param authorizer             MCP SAF authorizer
     * @param authorizationProperties configuration of the per-tool SAF authorization
     * @param limiter                per-tool workload limits shared with the MCP routes
     * @param policy                 embedded policy engine shared with the MCP routes
     * @param objectMapper           JSON mapper
     * @param messageService         message service of the Gateway
     * @param auditLog               audit of the tool calls shared with the MCP routes
     * @param delegationProperties   configuration of the delegation actor claim
     */
    @Autowired
    public McpOpenApiToolExecutor(
        @Qualifier("webClientClientCert") WebClient webClient,
        McpProperties mcpProperties,
        McpResponseProperties responseProperties,
        McpAggregationProperties aggregationProperties,
        McpAuthorizer authorizer,
        McpAuthorizationProperties authorizationProperties,
        McpWorkloadLimiter limiter,
        McpPolicyEnforcement policy,
        ObjectMapper objectMapper,
        MessageService messageService,
        McpAuditLog auditLog,
        McpDelegationProperties delegationProperties
    ) {
        this.mcpProperties = mcpProperties;
        this.responseProperties = responseProperties;
        this.aggregationProperties = aggregationProperties;
        this.authorizer = authorizer;
        this.authorizationProperties = authorizationProperties;
        this.limiter = limiter;
        this.policy = policy;
        this.objectMapper = objectMapper;
        this.messageService = messageService;
        this.auditLog = auditLog;
        this.delegationProperties = delegationProperties;
        this.client = webClient.mutate()
            .codecs(configurer -> configurer.defaultCodecs().maxInMemorySize(responseProperties.getMaxResponseBodySize()))
            .build();
    }

    /**
     * Executes a {@code tools/call} of a generated tool and writes its JSON-RPC response.
     *
     * @param exchange  exchange of the aggregated {@code tools/call} request
     * @param message   parsed request, its id is restored in the response
     * @param resolved  the generated tool and the instance whose document it was generated from
     * @param arguments {@code params.arguments} of the request, may be {@code null} or missing
     * @param principal authenticated principal of the aggregated request, the user of the SAF
     *                  authorization
     * @return completion of the response
     */
    public Mono<Void> call(
        ServerWebExchange exchange,
        McpMessage message,
        ResolvedTool resolved,
        JsonNode arguments,
        String principal
    ) {
        return authorizeAndExecute(exchange, message, resolved, arguments, principal)
            .onErrorResume(error -> failed(exchange, message, resolved.tool().serviceId(), error));
    }

    private Mono<Void> authorizeAndExecute(
        ServerWebExchange exchange,
        McpMessage message,
        ResolvedTool resolved,
        JsonNode arguments,
        String principal
    ) {
        if (!authorizationProperties.isEnabled()) {
            McpAuthorizationDenials.recordDecision(exchange, McpAuthorizationDenials.DECISION_NOT_EVALUATED);
            return policyChecked(exchange, message, resolved, arguments, principal);
        }
        return Mono.fromCallable(() -> authorizer.isAllowed(
                resolved.tool().serviceId(), McpSafProfile.Kind.TOOL, resolved.tool().name(), principal))
            .subscribeOn(Schedulers.boundedElastic())
            .onErrorResume(error -> {
                log.debug("SAF authorization of generated MCP tool '{}' of service '{}' failed closed: {}",
                    resolved.tool().name(), resolved.tool().serviceId(), error.getClass().getSimpleName());
                return Mono.just(false);
            })
            .flatMap(allowed -> allowed
                ? allow(exchange, message, resolved, arguments, principal)
                : deny(exchange, message, resolved, arguments, principal));
    }

    private Mono<Void> allow(
        ServerWebExchange exchange,
        McpMessage message,
        ResolvedTool resolved,
        JsonNode arguments,
        String principal
    ) {
        McpAuthorizationDenials.recordDecision(exchange, McpAuthorizationDenials.DECISION_ALLOWED);
        return policyChecked(exchange, message, resolved, arguments, principal);
    }

    /**
     * Enforces the embedded policy engine of the generated tools (decision G6 of #5108) with the
     * enforcement shared with the MCP routes, after the SAF decision and before the workload
     * limits: a call SAF denied never reaches the policy, and a call the policy denies never
     * consumes a token or a slot and never reaches the service. The tool is evaluated by its
     * generated name before the prefix of the aggregated endpoint, like its SAF profile.
     */
    private Mono<Void> policyChecked(
        ServerWebExchange exchange,
        McpMessage message,
        ResolvedTool resolved,
        JsonNode arguments,
        String principal
    ) {
        if (!policy.isEnabled()) {
            return limited(exchange, message, resolved, arguments, principal);
        }
        String serviceId = resolved.tool().serviceId();
        String toolName = resolved.tool().name();
        String agentId = McpAgentIdentity.recorded(exchange);
        McpPolicyDecision decision = policy.decideCall(exchange, serviceId, McpMessageParser.METHOD_TOOLS_CALL,
            toolName, principal, agentId, arguments);
        if (decision.isDeny()) {
            return policy.deny(exchange, message, McpSafProfile.Kind.TOOL.label(), toolName, serviceId, principal,
                agentId, arguments, decision);
        }
        return limited(exchange, message, resolved, arguments, principal);
    }

    /**
     * Enforces the per-tool workload limits of the generated tools (decision G1 of #5108) with
     * the limiter shared with the MCP routes, after the SAF decision: a denied call never
     * consumes a token or a slot. A limited call is answered with HTTP 429, the
     * {@code Retry-After} header and the JSON-RPC error {@code -32029} carrying the request id.
     * The concurrency slot is held until the response is written, errors or is cancelled.
     */
    private Mono<Void> limited(
        ServerWebExchange exchange,
        McpMessage message,
        ResolvedTool resolved,
        JsonNode arguments,
        String principal
    ) {
        if (!limiter.isEnabled()) {
            audit(exchange, resolved, arguments, principal, McpAuditLog.DECISION_ALLOWED, McpAuditLog.REASON_NONE);
            return execute(exchange, message, resolved, arguments);
        }
        String serviceId = resolved.tool().serviceId();
        String toolName = resolved.tool().name();
        String agentId = McpAgentIdentity.recorded(exchange);
        McpWorkloadLimiter.Admission admission =
            limiter.tryAcquire(serviceId, toolName, principal, agentId, resolved.instance().getMetadata());
        if (!admission.allowed()) {
            McpLimitRejections.recordRejection(exchange, messageService, admission.limit(), serviceId,
                toolName, principal, agentId);
            audit(exchange, resolved, arguments, principal, McpAuditLog.DECISION_DENIED,
                McpAuditLog.limitReason(admission.limit()));
            return McpLimitRejections.writeRejection(exchange, message.rawId(), admission.limit(),
                admission.retryAfterSeconds());
        }
        audit(exchange, resolved, arguments, principal, McpAuditLog.DECISION_ALLOWED, McpAuditLog.REASON_NONE);
        McpWorkloadLimiter.Permit permit = admission.permit();
        Mono<Void> execution = execute(exchange, message, resolved, arguments);
        return (permit == null) ? execution : execution.doFinally(signal -> permit.release());
    }

    private Mono<Void> deny(
        ServerWebExchange exchange,
        McpMessage message,
        ResolvedTool resolved,
        JsonNode arguments,
        String principal
    ) {
        McpAuthorizationDenials.recordDenial(exchange, messageService, McpSafProfile.Kind.TOOL,
            resolved.tool().name(), resolved.tool().serviceId(), principal);
        audit(exchange, resolved, arguments, principal, McpAuditLog.DECISION_DENIED, McpAuditLog.REASON_SAF);
        return McpAuthorizationDenials.writeDenial(exchange, message.rawId(), McpSafProfile.Kind.TOOL,
            resolved.tool().name());
    }

    private void audit(
        ServerWebExchange exchange,
        ResolvedTool resolved,
        JsonNode arguments,
        String principal,
        String decision,
        String reason
    ) {
        auditLog.record(messageService, resolved.tool().serviceId(), resolved.tool().name(), principal,
            McpAgentIdentity.recorded(exchange), decision, reason, arguments);
    }

    private Mono<Void> execute(
        ServerWebExchange exchange, McpMessage message, ResolvedTool resolved, JsonNode arguments
    ) {
        Operation operation = resolved.tool().operation();
        String serviceId = resolved.tool().serviceId();
        PreparedRequest request;
        try {
            request = prepare(operation, arguments);
        } catch (InvalidArgumentsException e) {
            log.debug("Rejected generated MCP tool '{}' of service '{}': invalid arguments", resolved.tool().name(),
                serviceId);
            return invalidParams(exchange, message.rawId());
        }
        String gatewayPath = gatewayPath(resolved.instance(), request.path());
        if (gatewayPath == null) {
            log.warn("Generated MCP tool '{}' of service '{}' cannot be mapped onto a route of the service",
                resolved.tool().name(), serviceId);
            return internalError(exchange, message.rawId());
        }
        String url = mcpProperties.getBaseUrl() + gatewayPath
            + (StringUtils.isBlank(request.query()) ? "" : "?" + request.query());
        HttpHeaders credentials = McpAggregationCredentials.forwardable(exchange.getRequest());
        return send(request, url, credentials)
            .timeout(aggregationProperties.getBackendTimeout())
            .flatMap(result -> writeResult(exchange, message.rawId(), result));
    }

    private Mono<HttpResult> send(PreparedRequest request, String url, HttpHeaders credentials) {
        URI target;
        try {
            target = URI.create(url);
        } catch (IllegalArgumentException e) {
            return Mono.error(new IllegalTargetException());
        }
        WebClient.RequestBodySpec spec = client.method(HttpMethod.valueOf(request.method()))
            .uri(target)
            .headers(headers -> {
                request.headers().forEach(headers::set);
                credentials.forEach((name, values) -> headers.put(name, new ArrayList<>(values)));
                if (delegationProperties.isActorClaim()) {
                    // the loopback call of a generated tool is an MCP call: the route tells ZAAS so
                    // over its client-certificate channel and the minted Zowe JWT carries the actor claim
                    headers.set(McpDelegation.ROUTE_HEADER, McpDelegation.ROUTE_HEADER_VALUE);
                }
            });
        WebClient.RequestHeadersSpec<?> ready = (request.body() == null)
            ? spec
            : spec.contentType(MediaType.APPLICATION_JSON).bodyValue(request.body());
        return ready.exchangeToMono(response ->
            readBody(response).map(body -> new HttpResult(response.statusCode(), body.bytes(), body.truncated())));
    }

    /**
     * Reads the body of the service response, bounded by
     * {@code apiml.mcp.maxResponseBodySize}: the bytes over the limit are never buffered and the
     * rest of the stream is cancelled.
     */
    private Mono<LimitedBody> readBody(ClientResponse response) {
        int limit = responseProperties.getMaxResponseBodySize();
        return Mono.defer(() -> {
            ByteArrayOutputStream collected = new ByteArrayOutputStream();
            AtomicBoolean truncated = new AtomicBoolean(false);
            return response.bodyToFlux(DataBuffer.class)
                .takeWhile(buffer -> {
                    int remaining = limit - collected.size();
                    int readable = buffer.readableByteCount();
                    int toCopy = Math.min(readable, Math.max(remaining, 0));
                    if (toCopy > 0) {
                        byte[] copy = new byte[toCopy];
                        buffer.read(copy);
                        collected.writeBytes(copy);
                    }
                    DataBufferUtils.release(buffer);
                    boolean within = readable <= remaining;
                    if (!within) {
                        truncated.set(true);
                    }
                    return within;
                })
                .doOnDiscard(DataBuffer.class, DataBufferUtils::release)
                .then(Mono.fromSupplier(() -> new LimitedBody(collected.toByteArray(), truncated.get())));
        });
    }

    private Mono<Void> writeResult(ServerWebExchange exchange, String rawId, HttpResult result) {
        boolean isError = (result.status().value() >= HTTP_ERROR_STATUS) || result.truncated();
        String text = new String(result.body(), StandardCharsets.UTF_8);
        ObjectNode resultNode = objectMapper.createObjectNode();
        ArrayNode content = resultNode.putArray(FIELD_CONTENT);
        ObjectNode textContent = content.addObject();
        textContent.put(FIELD_TYPE, CONTENT_TYPE_TEXT);
        textContent.put(FIELD_TEXT, text);
        ObjectNode structured = structuredContent(result.body(), result.truncated());
        if (structured != null) {
            resultNode.set(FIELD_STRUCTURED_CONTENT, structured);
        }
        resultNode.put(FIELD_IS_ERROR, isError);
        return McpJsonRpc.writeResult(exchange, HttpStatus.OK, objectMapper, rawId, resultNode);
    }

    /**
     * @return the body as a JSON object for {@code structuredContent}, {@code null} when the body
     *     is truncated by the response body limit or is not a JSON object
     */
    private ObjectNode structuredContent(byte[] body, boolean truncated) {
        if (truncated || (body.length == 0)) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(body);
            return (node instanceof ObjectNode object) ? object : null;
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Builds the HTTP request of a generated tool from its arguments.
     *
     * @param operation HTTP operation of the tool
     * @param arguments arguments of the {@code tools/call} request
     * @return the request to send to the Gateway route of the service
     * @throws InvalidArgumentsException when the arguments do not satisfy the operation
     */
    PreparedRequest prepare(Operation operation, JsonNode arguments) {
        ObjectNode args = argumentsObject(arguments);
        for (Parameter parameter : operation.parameters()) {
            if (parameter.required() && absent(args.get(parameter.name()))) {
                throw new InvalidArgumentsException();
            }
        }
        return new PreparedRequest(
            operation.method(),
            substitutePath(operation, args),
            query(operation, args),
            headers(operation, args),
            body(operation, args)
        );
    }

    private ObjectNode argumentsObject(JsonNode arguments) {
        if (absent(arguments)) {
            return objectMapper.createObjectNode();
        }
        if (arguments instanceof ObjectNode object) {
            return object;
        }
        throw new InvalidArgumentsException();
    }

    private String substitutePath(Operation operation, ObjectNode args) {
        String template = StringUtils.defaultString(operation.path());
        StringBuilder path = new StringBuilder(template.length());
        int index = 0;
        while (index < template.length()) {
            int open = template.indexOf('{', index);
            int close = (open < 0) ? -1 : template.indexOf('}', open);
            if ((open < 0) || (close < 0)) {
                path.append(template, index, template.length());
                break;
            }
            path.append(template, index, open);
            String name = template.substring(open + 1, close);
            JsonNode value = args.get(name);
            if (absent(value)) {
                throw new InvalidArgumentsException();
            }
            String type = null;
            for (Parameter parameter : operation.parameters()) {
                if (Operation.LOCATION_PATH.equals(parameter.location()) && name.equals(parameter.name())) {
                    type = parameter.type();
                }
            }
            path.append(UriUtils.encodePathSegment(scalarValue(value, type), StandardCharsets.UTF_8));
            index = close + 1;
        }
        return path.toString();
    }

    private String scalarValue(JsonNode value, String type) {
        if (value.isContainerNode()) {
            throw new InvalidArgumentsException();
        }
        if (type != null) {
            boolean matches = switch (type) {
                case TYPE_STRING -> value.isTextual();
                case TYPE_INTEGER -> value.isIntegralNumber();
                case TYPE_NUMBER -> value.isNumber();
                case TYPE_BOOLEAN -> value.isBoolean();
                default -> true;
            };
            if (!matches) {
                throw new InvalidArgumentsException();
            }
        }
        return value.asText();
    }

    private String query(Operation operation, ObjectNode args) {
        StringBuilder query = new StringBuilder();
        for (Parameter parameter : operation.parameters()) {
            if (!Operation.LOCATION_QUERY.equals(parameter.location())) {
                continue;
            }
            JsonNode value = args.get(parameter.name());
            if (absent(value)) {
                continue;
            }
            if (value.isArray()) {
                for (JsonNode element : value) {
                    appendQuery(query, parameter.name(), scalarValue(element, parameter.type()));
                }
            } else {
                appendQuery(query, parameter.name(), scalarValue(value, parameter.type()));
            }
        }
        return query.toString();
    }

    private static void appendQuery(StringBuilder query, String name, String value) {
        if (query.length() > 0) {
            query.append('&');
        }
        query.append(UriUtils.encodeQueryParam(name, StandardCharsets.UTF_8))
            .append('=')
            .append(UriUtils.encodeQueryParam(value, StandardCharsets.UTF_8));
    }

    private Map<String, String> headers(Operation operation, ObjectNode args) {
        Map<String, String> headers = new LinkedHashMap<>();
        for (Parameter parameter : operation.parameters()) {
            if (!Operation.LOCATION_HEADER.equals(parameter.location())) {
                continue;
            }
            JsonNode value = args.get(parameter.name());
            if (absent(value)) {
                continue;
            }
            if (RESERVED_HEADERS.contains(parameter.name().toLowerCase(Locale.ROOT))) {
                log.debug("Ignored generated MCP tool argument '{}': the header is owned by the Gateway",
                    parameter.name());
                continue;
            }
            headers.put(parameter.name(), scalarValue(value, parameter.type()));
        }
        return headers;
    }

    private byte[] body(Operation operation, ObjectNode args) {
        if (!operation.hasBody()) {
            return null;
        }
        JsonNode value = args.get(FIELD_BODY);
        if (absent(value)) {
            return null;
        }
        try {
            return objectMapper.writeValueAsBytes(value);
        } catch (JsonProcessingException e) {
            throw new InvalidArgumentsException();
        }
    }

    /**
     * Derives the Gateway path of an operation from the path of the operation as the service
     * expects it, using the routes the service announced: the longest route whose
     * {@code serviceUrl} is a prefix of the path wins and its {@code gatewayUrl} replaces the
     * {@code serviceUrl}, under the service ID.
     *
     * @param instance    service instance carrying the routes
     * @param servicePath path of the operation as the service expects it
     * @return path on the Gateway ({@code /<serviceId>/<gatewayUrl><remaining>}), {@code null}
     *     when no route of the service matches the path
     */
    static String gatewayPath(ServiceInstance instance, String servicePath) {
        Map<String, String> metadata = instance.getMetadata();
        if ((metadata == null) || StringUtils.isBlank(servicePath)) {
            return null;
        }
        RoutedServices routes = new EurekaMetadataParser().parseRoutes(metadata);
        RoutedService route = routes.getBestMatchingServiceUrl(servicePath, ServiceType.ALL);
        if (route == null) {
            return null;
        }
        String prefix = StringUtils.stripEnd(StringUtils.defaultString(route.getServiceUrl()), "/");
        if (!servicePath.regionMatches(true, 0, prefix, 0, prefix.length())) {
            return null;
        }
        String remaining = servicePath.substring(prefix.length());
        if (!remaining.isEmpty() && !remaining.startsWith("/")) {
            return null;
        }
        String gatewayUrl = StringUtils.strip(StringUtils.defaultString(route.getGatewayUrl()), "/");
        StringBuilder gatewayPath = new StringBuilder("/").append(instance.getServiceId());
        if (StringUtils.isNotBlank(gatewayUrl)) {
            gatewayPath.append('/').append(gatewayUrl);
        }
        return gatewayPath.append(remaining).toString();
    }

    private static boolean absent(JsonNode node) {
        return (node == null) || node.isNull() || node.isMissingNode();
    }

    private Mono<Void> notFound(ServerWebExchange exchange, McpMessage message, String serviceId, String toolName) {
        log.debug("Aggregated tools/call for an unknown generated tool '{}' of service '{}'", toolName, serviceId);
        return invalidParams(exchange, message.rawId());
    }

    private Mono<Void> invalidParams(ServerWebExchange exchange, String rawId) {
        return McpJsonRpc.writeError(exchange, HttpStatus.OK,
            McpJsonRpc.INVALID_PARAMS_CODE, McpJsonRpc.INVALID_PARAMS_MESSAGE, rawId);
    }

    private Mono<Void> internalError(ServerWebExchange exchange, String rawId) {
        return McpJsonRpc.writeError(exchange, HttpStatus.OK,
            McpJsonRpc.INTERNAL_ERROR_CODE, McpJsonRpc.INTERNAL_ERROR_MESSAGE, rawId);
    }

    private Mono<Void> failed(ServerWebExchange exchange, McpMessage message, String serviceId, Throwable error) {
        log.warn("Generated MCP tool call for service '{}' failed: {}", serviceId, error.getClass().getSimpleName());
        if (exchange.getResponse().isCommitted()) {
            return Mono.error(error);
        }
        return internalError(exchange, message.rawId());
    }

    /**
     * Request built from a {@code tools/call} of a generated tool, relative to the Gateway.
     *
     * @param method  HTTP method of the operation
     * @param path    path of the operation as the service expects it, path parameters substituted
     *                and URL-encoded
     * @param query   encoded query string without the leading {@code ?}, empty when there is none
     * @param headers header parameters of the arguments, without the reserved headers
     * @param body    serialized JSON body, {@code null} when the operation has none
     */
    record PreparedRequest(
        String method,
        String path,
        String query,
        Map<String, String> headers,
        byte[] body
    ) {

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof PreparedRequest that)) {
                return false;
            }
            return Objects.equals(method, that.method)
                && Objects.equals(path, that.path)
                && Objects.equals(query, that.query)
                && Objects.equals(headers, that.headers)
                && Arrays.equals(body, that.body);
        }

        @Override
        public int hashCode() {
            return (31 * Objects.hash(method, path, query, headers)) + Arrays.hashCode(body);
        }

        @Override
        public String toString() {
            return "PreparedRequest[method=" + method + ", path=" + path + ", query=" + query
                + ", headers=" + headers + ", body=" + Arrays.toString(body) + "]";
        }

    }

    /**
     * The arguments of the {@code tools/call} request do not satisfy the operation of the tool.
     */
    static class InvalidArgumentsException extends RuntimeException {

        InvalidArgumentsException() {
            super(null, null, false, false);
        }

    }

    /**
     * The request cannot be sent to the Gateway route: the arguments built an invalid URL.
     */
    static class IllegalTargetException extends RuntimeException {

        IllegalTargetException() {
            super(null, null, false, false);
        }

    }

    private record LimitedBody(byte[] bytes, boolean truncated) {

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof LimitedBody that)) {
                return false;
            }
            return (truncated == that.truncated) && Arrays.equals(bytes, that.bytes);
        }

        @Override
        public int hashCode() {
            return (31 * Arrays.hashCode(bytes)) + Boolean.hashCode(truncated);
        }

        @Override
        public String toString() {
            return "LimitedBody[bytes=" + Arrays.toString(bytes) + ", truncated=" + truncated + "]";
        }

    }

    private record HttpResult(HttpStatusCode status, byte[] body, boolean truncated) {

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof HttpResult that)) {
                return false;
            }
            return Objects.equals(status, that.status)
                && (truncated == that.truncated)
                && Arrays.equals(body, that.body);
        }

        @Override
        public int hashCode() {
            return (31 * Objects.hash(status, truncated)) + Arrays.hashCode(body);
        }

        @Override
        public String toString() {
            return "HttpResult[status=" + status + ", body=" + Arrays.toString(body)
                + ", truncated=" + truncated + "]";
        }

    }

}
