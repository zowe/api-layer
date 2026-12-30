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
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBuffers;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.product.opentelemetry.OtelRequestContext;
import org.zowe.apiml.product.version.VersionInfo;
import org.zowe.apiml.product.version.VersionService;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Aggregated MCP endpoint of the Gateway: one Streamable-HTTP MCP server (specification
 * 2025-11-25) at {@value #MCP_URL} exposing the MCP-enabled services. The endpoint exists only
 * when {@code apiml.mcp.aggregation.enabled} is true; with the switch off no mapping is
 * registered, exactly like any other unknown Gateway path.
 * <p>
 * The endpoint is protected like the other Gateway-owned endpoints: an unauthenticated request
 * is answered with HTTP 401 and the {@code WWW-Authenticate} challenge pointing to the RFC 9728
 * Protected Resource Metadata of this endpoint (see {@link McpUnauthorizedResponder}).
 * <p>
 * Behaviour of the endpoint:
 * <ul>
 *     <li>{@code initialize} creates an in-memory session bound to the calling principal and
 *     returns the {@code Mcp-Session-Id}; over {@code apiml.mcp.aggregation.maxSessions} the
 *     request is answered with HTTP 503.</li>
 *     <li>Every other message (including notifications) needs a live {@code Mcp-Session-Id} of
 *     the same principal; a missing, expired, unknown or foreign session is answered with HTTP
 *     404.</li>
 *     <li>{@code notifications/initialized} and {@code notifications/cancelled} are accepted
 *     with HTTP 202; {@code ping} answers an empty result.</li>
 *     <li>{@code tools/list} merges all pages of every backend MCP server (UP instances of
 *     MCP-enabled services with a valid {@code apiml.mcp.path}) and the tools generated from
 *     the OpenAPI documents of the REST services that opted in with
 *     {@code apiml.mcp.openapi.enabled} (named {@code <serviceId><separator><name>}, filtered
 *     with the SAF authorization when {@code apiml.mcp.authorization.enabled} is on) into one
 *     page without {@code nextCursor}, names each backend tool
 *     {@code <serviceId><separator><tool>} and omits a failing or timed-out backend with one
 *     WARN; the list never fails as a whole.</li>
 *     <li>{@code tools/call} splits the tool name on the first separator, answers JSON-RPC
 *     error {@code -32602} for an unknown service or a malformed name and relays the answer of
 *     the backend (JSON or Server-Sent Events, streamed) with the status of the backend, so a
 *     {@code 403} and a {@code -32003} error are relayed as they are. A tool generated from
 *     the OpenAPI document of a service that is not an MCP server is executed by
 *     {@link McpOpenApiToolExecutor} (decision F9 of #5108); an unknown service or tool is
 *     answered with {@code -32602}. A backend failure that produced no response is answered
 *     with JSON-RPC error {@code -32603}.</li>
 *     <li>Backend calls go through the Gateway's own route (loopback to the external URL plus
 *     {@code apiml.mcp.path}) carrying the credential of the client, so the authentication
 *     scheme, allow-list, per-tool SAF authorization, list filtering, OTel attributes and audit
 *     of the MCP-enabled services apply unchanged. The sessions of the backends are opened
 *     lazily on first use of the aggregated session and reused; DELETE ends them (best effort).</li>
 *     <li>Any other method is answered with JSON-RPC error {@code -32601} (HTTP 200 for a
 *     request, HTTP 400 for a notification, which must not receive a JSON-RPC response).</li>
 *     <li>Messages are parsed and limited with the Epic B {@link McpMessageParser},
 *     {@code apiml.mcp.maxRequestBodySize} (HTTP 413) and the
 *     {@code apiml.mcp.allowedMethods} allow-list; JSON-RPC errors reuse {@link McpJsonRpc}.</li>
 *     <li>GET is answered with HTTP 405: the endpoint offers no server-initiated SSE stream;
 *     DELETE ends the session and answers HTTP 204.</li>
 * </ul>
 * <p>
 * The parsed message records its OTel attributes through {@link McpOtelAttributes}; a
 * {@code tools/call} that targets a backend service also records
 * {@code zowe.apiml.mcp.target.service}.
 */
@Slf4j
@RestController
@Tag(name = "MCP")
@RequestMapping(McpAggregationController.MCP_URL)
@ConditionalOnProperty(name = "apiml.mcp.aggregation.enabled", havingValue = "true")
public class McpAggregationController {

    /**
     * Gateway URL path of the aggregated MCP endpoint.
     */
    public static final String MCP_URL = "/gateway/api/v1/mcp";

    /**
     * Name of the MCP server reported in {@code serverInfo.name}.
     */
    public static final String SERVER_NAME = "zowe-apiml-mcp";

    /**
     * Version of the MCP specification implemented by the endpoint, reported in
     * {@code initialize}.
     */
    public static final String PROTOCOL_VERSION = "2025-11-25";

    /**
     * Version reported in {@code serverInfo.version} when the API ML version is not available.
     */
    public static final String UNKNOWN_VERSION = "unknown";

    /**
     * Method of the MCP initialization handshake.
     */
    public static final String METHOD_INITIALIZE = "initialize";

    /**
     * Method of the MCP ping request.
     */
    public static final String METHOD_PING = "ping";

    /**
     * Notification acknowledging the initialization of the session.
     */
    public static final String METHOD_NOTIFICATIONS_INITIALIZED = "notifications/initialized";

    /**
     * Notification cancelling a pending request of the session.
     */
    public static final String METHOD_NOTIFICATIONS_CANCELLED = "notifications/cancelled";

    /**
     * Methods the aggregated endpoint serves in this step. Resources and prompts are not
     * aggregated.
     */
    private static final Set<String> SUPPORTED_METHODS = Set.of(
        METHOD_INITIALIZE,
        METHOD_PING,
        METHOD_NOTIFICATIONS_INITIALIZED,
        METHOD_NOTIFICATIONS_CANCELLED,
        McpMessageParser.METHOD_TOOLS_LIST,
        McpMessageParser.METHOD_TOOLS_CALL
    );

    private static final byte[] EMPTY_BODY = new byte[0];
    private static final String FIELD_PROTOCOL_VERSION = "protocolVersion";
    private static final String FIELD_CAPABILITIES = "capabilities";
    private static final String FIELD_TOOLS = "tools";
    private static final String FIELD_LIST_CHANGED = "listChanged";
    private static final String FIELD_SERVER_INFO = "serverInfo";
    private static final String FIELD_NAME = "name";
    private static final String FIELD_PARAMS = "params";
    private static final String FIELD_ARGUMENTS = "arguments";
    private static final String FIELD_VERSION = "version";
    private static final String ALLOWED_METHODS_GET = "POST, DELETE";

    private final McpAggregationProperties properties;
    private final McpAggregationSessionRegistry sessions;
    private final McpMessageProperties messageProperties;
    private final McpMessageParser parser;
    private final ObjectMapper objectMapper;
    private final VersionService versionService;
    private final McpProperties mcpProperties;
    private final McpAggregationBackends backends;
    private final McpAggregationBackendClient backendClient;
    private final McpOpenApiTools openApiTools;
    private final McpOpenApiToolExecutor openApiToolExecutor;

    @SuppressWarnings("squid:S107") // constructor injection of the collaborators of the endpoint
    public McpAggregationController(
        McpAggregationProperties properties,
        McpAggregationSessionRegistry sessions,
        McpMessageProperties messageProperties,
        ObjectMapper objectMapper,
        VersionService versionService,
        McpProperties mcpProperties,
        McpAggregationBackends backends,
        McpAggregationBackendClient backendClient,
        McpOpenApiTools openApiTools,
        McpOpenApiToolExecutor openApiToolExecutor
    ) {
        this.properties = properties;
        this.sessions = sessions;
        this.messageProperties = messageProperties;
        this.objectMapper = objectMapper;
        this.parser = new McpMessageParser(objectMapper);
        this.versionService = versionService;
        this.mcpProperties = mcpProperties;
        this.backends = backends;
        this.backendClient = backendClient;
        this.openApiTools = openApiTools;
        this.openApiToolExecutor = openApiToolExecutor;
    }

    @PostMapping
    @Operation(summary = "Aggregated MCP endpoint of the Gateway",
        operationId = "mcpAggregationPost",
        description = "Streamable-HTTP MCP endpoint aggregating the tools of the MCP-enabled services. " +
            "Requires 'apiml.mcp.aggregation.enabled' and an authenticated caller.")
    public Mono<Void> handlePost(ServerWebExchange exchange) {
        if (!properties.isEnabled()) {
            return McpJsonRpc.writeEmpty(exchange, HttpStatus.NOT_FOUND);
        }
        return authenticatedPrincipal(exchange).flatMap(principal -> post(exchange, principal));
    }

    @GetMapping
    @Operation(summary = "Server-initiated stream of the aggregated MCP endpoint",
        operationId = "mcpAggregationGet",
        description = "The aggregated MCP endpoint does not offer a server-initiated SSE stream; " +
            "a GET with a live session is answered with HTTP 405.")
    public Mono<Void> handleGet(ServerWebExchange exchange) {
        if (!properties.isEnabled()) {
            return McpJsonRpc.writeEmpty(exchange, HttpStatus.NOT_FOUND);
        }
        return authenticatedPrincipal(exchange).flatMap(principal -> {
            if (sessions.find(sessionId(exchange), principal) == null) {
                return sessionNotFound(exchange);
            }
            exchange.getResponse().getHeaders().set(HttpHeaders.ALLOW, ALLOWED_METHODS_GET);
            return McpJsonRpc.writeEmpty(exchange, HttpStatus.METHOD_NOT_ALLOWED);
        });
    }

    @DeleteMapping
    @Operation(summary = "Ends a session of the aggregated MCP endpoint",
        operationId = "mcpAggregationDelete",
        description = "Ends the session identified by the 'Mcp-Session-Id' header. The session is only " +
            "ended by the principal that created it.")
    public Mono<Void> handleDelete(ServerWebExchange exchange) {
        if (!properties.isEnabled()) {
            return McpJsonRpc.writeEmpty(exchange, HttpStatus.NOT_FOUND);
        }
        return authenticatedPrincipal(exchange).flatMap(principal -> {
            McpAggregationSession session = sessions.find(sessionId(exchange), principal);
            if ((session == null) || !sessions.remove(session.id(), principal)) {
                return sessionNotFound(exchange);
            }
            log.debug("Aggregated MCP session ended");
            return endBackendSessions(exchange, session)
                .then(McpJsonRpc.writeEmpty(exchange, HttpStatus.NO_CONTENT));
        });
    }

    private Mono<String> authenticatedPrincipal(ServerWebExchange exchange) {
        return ReactiveSecurityContextHolder.getContext()
            .map(SecurityContext::getAuthentication)
            .filter(McpAggregationController::isAuthenticated)
            .map(Authentication::getName)
            .switchIfEmpty(Mono.defer(() -> unauthorized(exchange)));
    }

    private static boolean isAuthenticated(Authentication authentication) {
        return (authentication != null)
            && authentication.isAuthenticated()
            && !(authentication instanceof AnonymousAuthenticationToken)
            && StringUtils.isNotBlank(authentication.getName());
    }

    private <T> Mono<T> unauthorized(ServerWebExchange exchange) {
        log.debug("Aggregated MCP request rejected: no authenticated principal");
        return McpUnauthorizedResponder.writeUnauthorized(exchange, mcpProperties).then(Mono.empty());
    }

    private Mono<Void> post(ServerWebExchange exchange, String principal) {
        int limit = messageProperties.getMaxRequestBodySize();
        if (exchange.getRequest().getHeaders().getContentLength() > limit) {
            return rejectTooLarge(exchange, limit);
        }
        return DataBufferUtils.join(exchange.getRequest().getBody(), limit)
            .map(McpAggregationController::readBytes)
            .defaultIfEmpty(EMPTY_BODY)
            .flatMap(bytes -> dispatch(exchange, principal, bytes))
            .onErrorResume(DataBufferLimitException.class, e -> rejectTooLarge(exchange, limit));
    }

    private Mono<Void> dispatch(ServerWebExchange exchange, String principal, byte[] bytes) {
        McpMessageParser.Result result = parser.parse(new String(bytes, StandardCharsets.UTF_8));
        if (!result.isValid()) {
            if (result.error() == McpMessageParser.Error.PARSE_ERROR) {
                log.debug("Rejected an aggregated MCP request with a malformed JSON body");
                return McpJsonRpc.writeError(exchange, HttpStatus.BAD_REQUEST,
                    McpJsonRpc.PARSE_ERROR_CODE, McpJsonRpc.PARSE_ERROR_MESSAGE, null);
            }
            log.debug("Rejected an aggregated MCP request that is not a single JSON-RPC 2.0 message");
            return McpJsonRpc.writeError(exchange, HttpStatus.BAD_REQUEST,
                McpJsonRpc.INVALID_REQUEST_CODE, McpJsonRpc.INVALID_REQUEST_MESSAGE, null);
        }

        McpMessage message = result.message().withDelivery(sessionId(exchange), protocolVersion(exchange));
        McpOtelAttributes.recordOn(exchange, message);
        log.debug("Aggregated MCP message received: kind={}, method={}", message.kind(), message.method());

        if (message.isResponse()) {
            return invalidRequest(exchange, message.rawId());
        }
        if (METHOD_INITIALIZE.equals(message.method())) {
            if (message.isNotification()) {
                return invalidRequest(exchange, null);
            }
            if (!messageProperties.isAllowed(METHOD_INITIALIZE)) {
                return methodNotFound(exchange, message);
            }
            return initialize(exchange, principal, message);
        }

        McpAggregationSession session = sessions.find(message.sessionId(), principal);
        if (session == null) {
            return sessionNotFound(exchange);
        }
        if (!isSupported(message.method()) || !messageProperties.isAllowed(message.method())) {
            return methodNotFound(exchange, message);
        }
        if (message.isNotification()) {
            return notification(exchange, message);
        }
        return request(exchange, session, message, bytes, principal);
    }

    private Mono<Void> initialize(ServerWebExchange exchange, String principal, McpMessage message) {
        Optional<McpAggregationSession> created = sessions.create(principal);
        if (created.isEmpty()) {
            log.debug("Aggregated MCP initialize rejected: the session cap is reached");
            return McpJsonRpc.writeEmpty(exchange, HttpStatus.SERVICE_UNAVAILABLE);
        }
        McpAggregationSession session = created.get();
        ObjectNode result = objectMapper.createObjectNode();
        result.put(FIELD_PROTOCOL_VERSION, PROTOCOL_VERSION);
        result.putObject(FIELD_CAPABILITIES).putObject(FIELD_TOOLS).put(FIELD_LIST_CHANGED, false);
        ObjectNode serverInfo = result.putObject(FIELD_SERVER_INFO);
        serverInfo.put(FIELD_NAME, SERVER_NAME);
        serverInfo.put(FIELD_VERSION, apiMlVersion());
        exchange.getResponse().getHeaders().set(McpMessage.SESSION_ID_HEADER, session.id());
        return writeResult(exchange, HttpStatus.OK, message.rawId(), result);
    }

    private Mono<Void> notification(ServerWebExchange exchange, McpMessage message) {
        if (!isNotificationMethod(message.method())) {
            return invalidRequest(exchange, null);
        }
        // notifications/initialized and notifications/cancelled need no action in this step
        return McpJsonRpc.writeEmpty(exchange, HttpStatus.ACCEPTED);
    }

    private Mono<Void> request(
        ServerWebExchange exchange, McpAggregationSession session, McpMessage message, byte[] bytes, String principal
    ) {
        if (isNotificationMethod(message.method())) {
            return invalidRequest(exchange, message.rawId());
        }
        if (METHOD_PING.equals(message.method())) {
            return writeResult(exchange, HttpStatus.OK, message.rawId(), objectMapper.createObjectNode());
        }
        if (McpMessageParser.METHOD_TOOLS_LIST.equals(message.method())) {
            return toolsList(exchange, session, message, principal);
        }
        if (McpMessageParser.METHOD_TOOLS_CALL.equals(message.method())) {
            return toolsCall(exchange, session, message, bytes, principal);
        }
        return methodNotFound(exchange, message);
    }

    private Mono<Void> toolsList(
        ServerWebExchange exchange, McpAggregationSession session, McpMessage message, String principal
    ) {
        HttpHeaders credentials = McpAggregationCredentials.forwardable(exchange.getRequest());
        Mono<List<JsonNode>> backendToolList = backends.discover()
            .onErrorResume(error -> {
                log.warn("Cannot discover the MCP backends of tools/list: {}", error.getClass().getSimpleName());
                return Mono.just(List.of());
            })
            .flatMapMany(Flux::fromIterable)
            .flatMapSequential(backend -> backendTools(session, backend, credentials))
            .collectList()
            .map(McpAggregationController::flatten);
        Mono<List<JsonNode>> generatedToolList = openApiTools.list(principal, McpAgentIdentity.recorded(exchange))
            .onErrorResume(error -> {
                log.warn("Cannot list the MCP tools generated from OpenAPI documents: {}",
                    error.getClass().getSimpleName());
                return Mono.just(List.of());
            });
        return Mono.zip(backendToolList, generatedToolList)
            .flatMap(toolLists -> {
                ArrayNode tools = objectMapper.createArrayNode();
                toolLists.getT1().forEach(tools::add);
                toolLists.getT2().forEach(tools::add);
                ObjectNode result = objectMapper.createObjectNode();
                result.set(FIELD_TOOLS, tools);
                return writeResult(exchange, HttpStatus.OK, message.rawId(), result);
            });
    }

    private static List<JsonNode> flatten(List<List<JsonNode>> toolLists) {
        List<JsonNode> tools = new ArrayList<>();
        for (List<JsonNode> toolList : toolLists) {
            tools.addAll(toolList);
        }
        return tools;
    }

    private Mono<List<JsonNode>> backendTools(
        McpAggregationSession session, McpAggregationBackend backend, HttpHeaders credentials
    ) {
        return session.backendSession(backend, () -> backendClient.initialize(backend, credentials, apiMlVersion()))
            .flatMap(backendSessionId -> backendClient.listTools(backend, backendSessionId, credentials))
            .timeout(properties.getBackendTimeout())
            .onErrorResume(error -> {
                log.warn("Omitted MCP backend '{}' from tools/list: {}", backend.serviceId(),
                    error.getClass().getSimpleName());
                return Mono.just(List.of());
            });
    }

    private Mono<Void> toolsCall(
        ServerWebExchange exchange, McpAggregationSession session, McpMessage message, byte[] bytes, String principal
    ) {
        String aggregatedName = message.toolName();
        if (StringUtils.isBlank(aggregatedName)) {
            return invalidParams(exchange, message.rawId());
        }
        String separator = properties.getSeparator();
        int index = aggregatedName.indexOf(separator);
        if (index <= 0) {
            log.debug("Aggregated tools/call with an unknown tool name: it carries no service prefix");
            return invalidParams(exchange, message.rawId());
        }
        String serviceId = aggregatedName.substring(0, index).toLowerCase(Locale.ROOT);
        String toolName = aggregatedName.substring(index + separator.length());
        if (StringUtils.isBlank(toolName)) {
            return invalidParams(exchange, message.rawId());
        }
        JsonNode request;
        try {
            request = objectMapper.readTree(bytes);
        } catch (IOException e) {
            return invalidRequest(exchange, message.rawId());
        }
        if (!(request instanceof ObjectNode root)) {
            return invalidRequest(exchange, message.rawId());
        }

        HttpHeaders credentials = McpAggregationCredentials.forwardable(exchange.getRequest());
        return backends.discover()
            .flatMap(list -> {
                McpAggregationBackend backend = findBackend(list, serviceId);
                if (backend == null) {
                    return generatedToolCall(exchange, message, serviceId, toolName, root, principal);
                }
                byte[] rewritten = renameTool(root, toolName);
                if (rewritten.length == 0) {
                    return invalidParams(exchange, message.rawId());
                }
                OtelRequestContext.of(exchange).mcpTargetService(serviceId);
                return session.backendSession(backend,
                        () -> backendClient.initialize(backend, credentials, apiMlVersion())
                            .timeout(properties.getBackendTimeout()))
                    .flatMap(backendSessionId ->
                        backendClient.callTool(exchange, backend, backendSessionId, credentials, rewritten));
            })
            .onErrorResume(error -> backendCallFailed(exchange, message, serviceId, error));
    }

    /**
     * Executes a {@code tools/call} of a tool generated from the OpenAPI document of a REST
     * service (decision F9 of #5108). A service that also runs an MCP server is always served by
     * the backend MCP server, the generated tools are tried for the other services.
     */
    private Mono<Void> generatedToolCall(
        ServerWebExchange exchange,
        McpMessage message,
        String serviceId,
        String toolName,
        ObjectNode request,
        String principal
    ) {
        JsonNode params = request.get(FIELD_PARAMS);
        if (!(params instanceof ObjectNode paramsObject)) {
            return invalidParams(exchange, message.rawId());
        }
        JsonNode arguments = paramsObject.get(FIELD_ARGUMENTS);
        return openApiTools.find(serviceId, toolName)
            .map(Optional::of)
            .defaultIfEmpty(Optional.empty())
            .flatMap(found -> {
                if (found.isEmpty()) {
                    log.debug("Aggregated tools/call for an unknown MCP service or generated tool: {}", serviceId);
                    return invalidParams(exchange, message.rawId());
                }
                OtelRequestContext.of(exchange).mcpTargetService(serviceId);
                return openApiToolExecutor.call(exchange, message, found.get(), arguments, principal);
            })
            .onErrorResume(error -> {
                log.warn("Cannot resolve a generated MCP tool of service '{}': {}", serviceId,
                    error.getClass().getSimpleName());
                if (exchange.getResponse().isCommitted()) {
                    return Mono.error(error);
                }
                return McpJsonRpc.writeError(exchange, HttpStatus.OK,
                    McpJsonRpc.INTERNAL_ERROR_CODE, McpJsonRpc.INTERNAL_ERROR_MESSAGE, message.rawId());
            });
    }

    private Mono<Void> backendCallFailed(
        ServerWebExchange exchange, McpMessage message, String serviceId, Throwable error
    ) {
        log.warn("Aggregated MCP tools/call failed for backend '{}': {}", serviceId,
            error.getClass().getSimpleName());
        if (exchange.getResponse().isCommitted()) {
            return Mono.error(error);
        }
        return McpJsonRpc.writeError(exchange, HttpStatus.OK,
            McpJsonRpc.INTERNAL_ERROR_CODE, McpJsonRpc.INTERNAL_ERROR_MESSAGE, message.rawId());
    }

    private static McpAggregationBackend findBackend(List<McpAggregationBackend> list, String serviceId) {
        for (McpAggregationBackend backend : list) {
            if (backend.serviceId().equals(serviceId)) {
                return backend;
            }
        }
        return null;
    }

    /**
     * Replaces the aggregated tool name of a {@code tools/call} request with the tool name of the
     * backend. The id of the request and every other field are kept, so the response of the
     * backend already carries the original id, also inside a Server-Sent Events stream that is
     * relayed without being buffered.
     *
     * @return the rewritten request, {@code null} when the request carries no usable params
     */
    private byte[] renameTool(ObjectNode request, String toolName) {
        JsonNode params = request.get(FIELD_PARAMS);
        if (!(params instanceof ObjectNode paramsObject)) {
            return new byte[0];
        }
        paramsObject.put(FIELD_NAME, toolName);
        try {
            return objectMapper.writeValueAsBytes(request);
        } catch (JsonProcessingException e) {
            log.debug("Cannot serialize an aggregated tools/call request: {}", e.getClass().getName());
            return new byte[0];
        }
    }

    private Mono<Void> endBackendSessions(ServerWebExchange exchange, McpAggregationSession session) {
        List<McpAggregationSession.BackendSession> backendSessions = session.backendSessions();
        if (backendSessions.isEmpty()) {
            return Mono.empty();
        }
        HttpHeaders credentials = McpAggregationCredentials.forwardable(exchange.getRequest());
        return Flux.fromIterable(backendSessions)
            .flatMap(backendSession -> backendClient
                .endSession(backendSession.backend(), backendSession.sessionId(), credentials)
                .timeout(properties.getBackendTimeout())
                .onErrorResume(error -> {
                    log.debug("Ending the MCP backend session of '{}' failed: {}",
                        backendSession.backend().serviceId(), error.getClass().getSimpleName());
                    return Mono.empty();
                }))
            .then();
    }

    private static boolean isSupported(String method) {
        return (method != null) && SUPPORTED_METHODS.contains(method);
    }

    private static boolean isNotificationMethod(String method) {
        return METHOD_NOTIFICATIONS_INITIALIZED.equals(method) || METHOD_NOTIFICATIONS_CANCELLED.equals(method);
    }

    private Mono<Void> methodNotFound(ServerWebExchange exchange, McpMessage message) {
        log.debug("Aggregated MCP method not supported: {}", message.method());
        if (message.isNotification()) {
            // a notification must not receive a JSON-RPC response
            return McpJsonRpc.writeError(exchange, HttpStatus.BAD_REQUEST,
                McpJsonRpc.METHOD_NOT_FOUND_CODE, McpJsonRpc.METHOD_NOT_FOUND_MESSAGE, null);
        }
        return McpJsonRpc.writeError(exchange, HttpStatus.OK,
            McpJsonRpc.METHOD_NOT_FOUND_CODE, McpJsonRpc.METHOD_NOT_FOUND_MESSAGE, message.rawId());
    }

    private Mono<Void> invalidParams(ServerWebExchange exchange, String rawId) {
        return McpJsonRpc.writeError(exchange, HttpStatus.OK,
            McpJsonRpc.INVALID_PARAMS_CODE, McpJsonRpc.INVALID_PARAMS_MESSAGE, rawId);
    }

    private Mono<Void> invalidRequest(ServerWebExchange exchange, String rawId) {
        log.debug("Rejected an aggregated MCP message that is not a valid JSON-RPC request");
        return McpJsonRpc.writeError(exchange, HttpStatus.BAD_REQUEST,
            McpJsonRpc.INVALID_REQUEST_CODE, McpJsonRpc.INVALID_REQUEST_MESSAGE, rawId);
    }

    private Mono<Void> sessionNotFound(ServerWebExchange exchange) {
        log.debug("Aggregated MCP request rejected: session missing, expired, unknown or of another principal");
        return McpJsonRpc.writeEmpty(exchange, HttpStatus.NOT_FOUND);
    }

    private Mono<Void> rejectTooLarge(ServerWebExchange exchange, int limit) {
        log.debug("Rejected an aggregated MCP request body larger than {} bytes", limit);
        return McpJsonRpc.writeEmpty(exchange, HttpStatus.PAYLOAD_TOO_LARGE);
    }

    private Mono<Void> writeResult(ServerWebExchange exchange, HttpStatus status, String rawId, ObjectNode result) {
        return McpJsonRpc.writeResult(exchange, status, objectMapper, rawId, result);
    }

    private String apiMlVersion() {
        try {
            VersionInfo version = versionService.getVersion();
            if ((version != null) && (version.getApiml() != null)
                && StringUtils.isNotBlank(version.getApiml().getVersion())) {
                return version.getApiml().getVersion();
            }
        } catch (RuntimeException e) {
            log.debug("Cannot establish the API ML version: {}", e.getClass().getName());
        }
        return UNKNOWN_VERSION;
    }

    private static String sessionId(ServerWebExchange exchange) {
        return exchange.getRequest().getHeaders().getFirst(McpMessage.SESSION_ID_HEADER);
    }

    private static String protocolVersion(ServerWebExchange exchange) {
        return exchange.getRequest().getHeaders().getFirst(McpMessage.PROTOCOL_VERSION_HEADER);
    }

    private static byte[] readBytes(DataBuffer buffer) {
        try {
            byte[] bytes = new byte[buffer.readableByteCount()];
            buffer.read(bytes);
            return bytes;
        } finally {
            DataBuffers.release(buffer);
        }
    }

    /**
     * @param exchange current exchange
     * @return {@code true} when the request targets the aggregated MCP endpoint
     */
    public static boolean isAggregationPath(ServerWebExchange exchange) {
        return MCP_URL.equals(exchange.getRequest().getPath().pathWithinApplication().value());
    }

}
