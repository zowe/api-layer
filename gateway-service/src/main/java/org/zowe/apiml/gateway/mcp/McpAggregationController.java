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
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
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
import org.zowe.apiml.product.version.VersionInfo;
import org.zowe.apiml.product.version.VersionService;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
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
 * Behaviour of this step (session and method handling, no backend fan-out yet):
 * <ul>
 *     <li>{@code initialize} creates an in-memory session bound to the calling principal and
 *     returns the {@code Mcp-Session-Id}; over {@code apiml.mcp.aggregation.maxSessions} the
 *     request is answered with HTTP 503.</li>
 *     <li>Every other message (including notifications) needs a live {@code Mcp-Session-Id} of
 *     the same principal; a missing, expired, unknown or foreign session is answered with HTTP
 *     404.</li>
 *     <li>{@code notifications/initialized} and {@code notifications/cancelled} are accepted
 *     with HTTP 202; {@code ping} answers an empty result; {@code tools/list} answers an empty
 *     tool list; {@code tools/call} answers JSON-RPC error {@code -32602}.</li>
 *     <li>Any other method is answered with JSON-RPC error {@code -32601} (HTTP 200 for a
 *     request, HTTP 400 for a notification, which must not receive a JSON-RPC response).</li>
 *     <li>Messages are parsed and limited with the Epic B {@link McpMessageParser},
 *     {@code apiml.mcp.maxRequestBodySize} (HTTP 413) and the
 *     {@code apiml.mcp.allowedMethods} allow-list; JSON-RPC errors reuse {@link McpJsonRpc}.</li>
 *     <li>GET is answered with HTTP 405: the endpoint offers no server-initiated SSE stream;
 *     DELETE ends the session and answers HTTP 204.</li>
 * </ul>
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
    private static final String FIELD_VERSION = "version";
    private static final String ALLOWED_METHODS_GET = "POST, DELETE";

    private final McpAggregationProperties properties;
    private final McpAggregationSessionRegistry sessions;
    private final McpMessageProperties messageProperties;
    private final McpMessageParser parser;
    private final ObjectMapper objectMapper;
    private final VersionService versionService;
    private final McpProperties mcpProperties;

    public McpAggregationController(
        McpAggregationProperties properties,
        McpAggregationSessionRegistry sessions,
        McpMessageProperties messageProperties,
        ObjectMapper objectMapper,
        VersionService versionService,
        McpProperties mcpProperties
    ) {
        this.properties = properties;
        this.sessions = sessions;
        this.messageProperties = messageProperties;
        this.objectMapper = objectMapper;
        this.parser = new McpMessageParser(objectMapper);
        this.versionService = versionService;
        this.mcpProperties = mcpProperties;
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
            if (!sessions.remove(sessionId(exchange), principal)) {
                return sessionNotFound(exchange);
            }
            log.debug("Aggregated MCP session ended");
            return McpJsonRpc.writeEmpty(exchange, HttpStatus.NO_CONTENT);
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

        if (sessions.find(message.sessionId(), principal) == null) {
            return sessionNotFound(exchange);
        }
        if (!isSupported(message.method()) || !messageProperties.isAllowed(message.method())) {
            return methodNotFound(exchange, message);
        }
        if (message.isNotification()) {
            return notification(exchange, message);
        }
        return request(exchange, message);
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

    private Mono<Void> request(ServerWebExchange exchange, McpMessage message) {
        if (isNotificationMethod(message.method())) {
            return invalidRequest(exchange, message.rawId());
        }
        if (METHOD_PING.equals(message.method())) {
            return writeResult(exchange, HttpStatus.OK, message.rawId(), objectMapper.createObjectNode());
        }
        if (McpMessageParser.METHOD_TOOLS_LIST.equals(message.method())) {
            ObjectNode result = objectMapper.createObjectNode();
            result.putArray(FIELD_TOOLS);
            return writeResult(exchange, HttpStatus.OK, message.rawId(), result);
        }
        if (McpMessageParser.METHOD_TOOLS_CALL.equals(message.method())) {
            log.debug("Aggregated tools/call is not served yet: no backend aggregation in this step");
            return McpJsonRpc.writeError(exchange, HttpStatus.OK,
                McpJsonRpc.INVALID_PARAMS_CODE, McpJsonRpc.INVALID_PARAMS_MESSAGE, message.rawId());
        }
        return methodNotFound(exchange, message);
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
        ObjectNode document = objectMapper.createObjectNode();
        document.put(McpJsonRpc.FIELD_JSONRPC, McpJsonRpc.VERSION);
        document.set(McpJsonRpc.FIELD_ID, idNode(rawId));
        document.set(McpJsonRpc.FIELD_RESULT, result);
        byte[] body;
        try {
            body = objectMapper.writeValueAsBytes(document);
        } catch (JsonProcessingException e) {
            log.debug("Cannot serialize an aggregated MCP response");
            return McpJsonRpc.writeEmpty(exchange, HttpStatus.INTERNAL_SERVER_ERROR);
        }
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(body)));
    }

    private JsonNode idNode(String rawId) {
        if (rawId == null) {
            return NullNode.getInstance();
        }
        try {
            return objectMapper.readTree(rawId);
        } catch (JsonProcessingException e) {
            return NullNode.getInstance();
        }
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
            DataBufferUtils.release(buffer);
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
