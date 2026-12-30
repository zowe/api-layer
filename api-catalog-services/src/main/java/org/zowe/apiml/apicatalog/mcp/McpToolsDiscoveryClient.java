/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.zowe.apiml.apicatalog.model.McpCatalogTool;
import org.zowe.apiml.mcp.McpResponseDecoder;
import org.zowe.apiml.product.gateway.GatewayClient;
import org.zowe.apiml.product.instance.ServiceAddress;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Runs the MCP Streamable HTTP discovery ({@code initialize} ->
 * {@code notifications/initialized} -> {@code tools/list} with paging -> {@code DELETE} of the
 * session) against the Gateway path of an MCP-enabled service as the technical user.
 * <p>
 * JSON and Server-Sent Events responses are decoded by {@link McpResponseDecoder}. A request
 * rejected with HTTP 401 causes one new login of the technical user and one retry. Failures are
 * reported as {@link McpDiscoveryException} with a short reason only.
 */
@Slf4j
@Component
public class McpToolsDiscoveryClient {

    /**
     * Version of the MCP protocol requested in {@code initialize}.
     */
    public static final String PROTOCOL_VERSION = "2025-11-25";

    static final String SESSION_ID_HEADER = "Mcp-Session-Id";
    static final String PROTOCOL_VERSION_HEADER = "MCP-Protocol-Version";
    static final String ACCEPT_HEADER_VALUE = "application/json, text/event-stream";
    static final String CLIENT_NAME = "apiml-api-catalog";
    static final String CLIENT_VERSION = "1.0.0";

    private static final String JSONRPC_VERSION = "2.0";
    private static final String FIELD_JSONRPC = "jsonrpc";
    private static final String FIELD_METHOD = "method";
    private static final String METHOD_INITIALIZE = "initialize";
    private static final String METHOD_INITIALIZED = "notifications/initialized";
    private static final String METHOD_TOOLS_LIST = "tools/list";
    private static final String FIELD_TOOLS = "tools";
    private static final String FIELD_NEXT_CURSOR = "nextCursor";
    private static final String FIELD_NAME = "name";
    private static final String FIELD_TITLE = "title";
    private static final String FIELD_DESCRIPTION = "description";
    private static final String FIELD_INPUT_SCHEMA = "inputSchema";
    private static final String TOO_LARGE = "response body exceeds 10 MiB";
    private static final Duration BLOCK_TIMEOUT = McpDiscoveryLimits.READ_TIMEOUT.plusSeconds(15);

    private final Supplier<WebClient> webClientSupplier;
    private final McpTechnicalUserAuthenticator authenticator;
    private final GatewayClient gatewayClient;
    private final ObjectMapper objectMapper;
    private final McpResponseDecoder decoder;

    @Autowired
    public McpToolsDiscoveryClient(
        McpDiscoveryWebClients webClients,
        McpTechnicalUserAuthenticator authenticator,
        GatewayClient gatewayClient,
        ObjectMapper objectMapper
    ) {
        this(webClients::discoveryClient, authenticator, gatewayClient, objectMapper);
    }

    McpToolsDiscoveryClient(
        Supplier<WebClient> webClientSupplier,
        McpTechnicalUserAuthenticator authenticator,
        GatewayClient gatewayClient,
        ObjectMapper objectMapper
    ) {
        this.webClientSupplier = webClientSupplier;
        this.authenticator = authenticator;
        this.gatewayClient = gatewayClient;
        this.objectMapper = objectMapper;
        this.decoder = new McpResponseDecoder(objectMapper);
    }

    /**
     * Discovers the tools of an MCP-enabled service.
     *
     * @param serviceId ID of the service (for logging only)
     * @param mcpPath   Gateway URL path of the service's MCP endpoint
     * @return the tools of every {@code tools/list} page and the technical user id
     * @throws McpDiscoveryException when the discovery fails
     */
    public DiscoveryResult discover(String serviceId, String mcpPath) {
        String url = gatewayBaseUrl() + normalizePath(mcpPath);
        String sessionId = null;
        try {
            int requestId = 1;
            HttpResponse initialize = execute(HttpMethod.POST, url, null, initializeBody(requestId));
            sessionId = sessionId(initialize);
            requireSuccess(initialize, METHOD_INITIALIZE);
            decodeResult(initialize, requestId, METHOD_INITIALIZE);

            HttpResponse initialized = execute(HttpMethod.POST, url, sessionId, initializedBody());
            requireSuccess(initialized, METHOD_INITIALIZED);

            List<McpCatalogTool> tools = listTools(url, sessionId);
            log.debug("MCP discovery of service '{}' found {} tool(s) as '{}'",
                serviceId, tools.size(), authenticator.currentUserId());
            return new DiscoveryResult(tools, authenticator.currentUserId());
        } finally {
            if (sessionId != null) {
                deleteSession(url, sessionId);
            }
        }
    }

    private List<McpCatalogTool> listTools(String url, String sessionId) {
        List<McpCatalogTool> tools = new ArrayList<>();
        Set<String> requestedCursors = new HashSet<>();
        String cursor = null;
        int pages = 0;
        int requestId = 1;
        while (true) {
            pages++;
            requestId++;
            HttpResponse response = execute(HttpMethod.POST, url, sessionId, toolsListBody(requestId, cursor));
            requireSuccess(response, METHOD_TOOLS_LIST);
            JsonNode result = decodeResult(response, requestId, METHOD_TOOLS_LIST);
            JsonNode toolsNode = result.get(FIELD_TOOLS);
            if ((toolsNode == null) || !toolsNode.isArray()) {
                throw new McpDiscoveryException(METHOD_TOOLS_LIST + " response has no tools array");
            }
            for (JsonNode toolNode : toolsNode) {
                McpCatalogTool tool = parseTool(toolNode, objectMapper);
                if (tool != null) {
                    tools.add(tool);
                }
            }
            String nextCursor = textOrNull(result.get(FIELD_NEXT_CURSOR));
            if (StringUtils.isBlank(nextCursor)) {
                return List.copyOf(tools);
            }
            if (pages >= McpDiscoveryLimits.MAX_PAGES) {
                throw new McpDiscoveryException(METHOD_TOOLS_LIST + " exceeded the limit of " + McpDiscoveryLimits.MAX_PAGES + " pages");
            }
            requestedCursors.add(StringUtils.defaultString(cursor));
            if (!requestedCursors.add(nextCursor)) {
                throw new McpDiscoveryException(METHOD_TOOLS_LIST + " returned a repeated cursor");
            }
            cursor = nextCursor;
        }
    }

    private void deleteSession(String url, String sessionId) {
        try {
            HttpResponse response = execute(HttpMethod.DELETE, url, sessionId, null);
            if (!isSuccessful(response.status())) {
                log.debug("MCP session DELETE answered with {}", McpHttpUtils.statusReason(response.status()));
            }
        } catch (RuntimeException e) {
            log.debug("MCP session DELETE failed ({})", McpHttpUtils.shortThrowable(e));
        }
    }

    private HttpResponse execute(HttpMethod method, String url, String sessionId, String body) {
        for (int attempt = 0; ; attempt++) {
            McpTechnicalUserAuthenticator.Token token = authenticator.token();
            HttpResponse response = send(method, url, token.jwt(), sessionId, body);
            if ((response.status() == HttpStatus.UNAUTHORIZED.value()) && (attempt == 0)) {
                authenticator.reauthenticate(token);
                continue;
            }
            return response;
        }
    }

    private HttpResponse send(HttpMethod method, String url, String bearer, String sessionId, String body) {
        try {
            WebClient.RequestBodySpec spec = webClientSupplier.get()
                .method(method)
                .uri(url)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer)
                .header(HttpHeaders.ACCEPT, ACCEPT_HEADER_VALUE)
                .header(PROTOCOL_VERSION_HEADER, PROTOCOL_VERSION);
            if (sessionId != null) {
                spec.header(SESSION_ID_HEADER, sessionId);
            }
            WebClient.RequestHeadersSpec<?> ready = (body == null)
                ? spec
                : spec.contentType(MediaType.APPLICATION_JSON).bodyValue(body);
            HttpResponse response = ready.exchangeToMono(clientResponse -> clientResponse.bodyToMono(String.class)
                    .defaultIfEmpty("")
                    .map(text -> new HttpResponse(clientResponse.statusCode().value(), clientResponse.headers().asHttpHeaders(), text)))
                .block(BLOCK_TIMEOUT);
            if (response == null) {
                throw new McpDiscoveryException("Gateway returned no response");
            }
            if (response.body().getBytes(StandardCharsets.UTF_8).length > McpDiscoveryLimits.MAX_RESPONSE_BYTES) {
                throw new McpDiscoveryException(TOO_LARGE);
            }
            return response;
        } catch (McpDiscoveryException e) {
            throw e;
        } catch (DataBufferLimitException e) {
            throw new McpDiscoveryException(TOO_LARGE);
        } catch (RuntimeException e) {
            throw new McpDiscoveryException("Gateway request failed (" + McpHttpUtils.shortThrowable(e) + ")");
        }
    }

    private JsonNode decodeResult(HttpResponse response, int requestId, String step) {
        McpResponseDecoder.Decoded decoded = decoder.decode(
            response.headers().getFirst(HttpHeaders.CONTENT_TYPE),
            response.body(),
            String.valueOf(requestId)
        );
        if (!decoded.hasResponse()) {
            throw new McpDiscoveryException(step + " response did not contain a matching JSON-RPC response");
        }
        JsonNode rpcResponse = decoded.response();
        if (rpcResponse.has("error")) {
            JsonNode code = rpcResponse.get("error").get("code");
            throw new McpDiscoveryException(step + " returned JSON-RPC error" + ((code != null) && code.isNumber() ? " " + code.asInt() : ""));
        }
        JsonNode result = rpcResponse.get("result");
        if ((result == null) || !result.isObject()) {
            throw new McpDiscoveryException(step + " response has no result object");
        }
        return result;
    }

    static McpCatalogTool parseTool(JsonNode node, ObjectMapper objectMapper) {
        if ((node == null) || !node.isObject()) {
            return null;
        }
        JsonNode name = node.get(FIELD_NAME);
        if ((name == null) || !name.isTextual() || StringUtils.isBlank(name.asText())) {
            return null;
        }
        JsonNode inputSchema = node.get(FIELD_INPUT_SCHEMA);
        return new McpCatalogTool(
            name.asText(),
            textOrNull(node.get(FIELD_TITLE)),
            textOrNull(node.get(FIELD_DESCRIPTION)),
            (inputSchema == null) ? null : objectMapper.convertValue(inputSchema, Object.class)
        );
    }

    private static String textOrNull(JsonNode node) {
        return ((node == null) || !node.isTextual()) ? null : node.asText();
    }

    private static String sessionId(HttpResponse response) {
        String sessionId = response.headers().getFirst(SESSION_ID_HEADER);
        return StringUtils.isBlank(sessionId) ? null : sessionId;
    }

    private String gatewayBaseUrl() {
        try {
            ServiceAddress address = gatewayClient.getGatewayConfigProperties();
            String baseUrl = address.getScheme() + "://" + address.getHostname();
            return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        } catch (RuntimeException e) {
            throw new McpDiscoveryException("Gateway is not available");
        }
    }

    private static String normalizePath(String path) {
        return ((path == null) || path.isEmpty() || path.startsWith("/")) ? StringUtils.defaultString(path) : "/" + path;
    }

    private static void requireSuccess(HttpResponse response, String step) {
        if (!isSuccessful(response.status())) {
            throw new McpDiscoveryException(step + " failed: " + McpHttpUtils.statusReason(response.status()));
        }
    }

    private static boolean isSuccessful(int status) {
        return (status >= 200) && (status < 300);
    }

    private String initializeBody(int requestId) {
        ObjectNode request = objectMapper.createObjectNode();
        request.put(FIELD_JSONRPC, JSONRPC_VERSION);
        request.put("id", requestId);
        request.put(FIELD_METHOD, METHOD_INITIALIZE);
        ObjectNode params = request.putObject("params");
        params.put("protocolVersion", PROTOCOL_VERSION);
        params.putObject("capabilities");
        ObjectNode clientInfo = params.putObject("clientInfo");
        clientInfo.put("name", CLIENT_NAME);
        clientInfo.put("version", CLIENT_VERSION);
        return request.toString();
    }

    private String initializedBody() {
        ObjectNode notification = objectMapper.createObjectNode();
        notification.put(FIELD_JSONRPC, JSONRPC_VERSION);
        notification.put(FIELD_METHOD, METHOD_INITIALIZED);
        return notification.toString();
    }

    private String toolsListBody(int requestId, String cursor) {
        ObjectNode request = objectMapper.createObjectNode();
        request.put(FIELD_JSONRPC, JSONRPC_VERSION);
        request.put("id", requestId);
        request.put(FIELD_METHOD, METHOD_TOOLS_LIST);
        ObjectNode params = request.putObject("params");
        if (cursor != null) {
            params.put("cursor", cursor);
        }
        return request.toString();
    }

    /**
     * Result of a successful discovery.
     *
     * @param tools        tools of every page of the {@code tools/list} response
     * @param discoveredAs user id of the technical user the tools were discovered as
     */
    public record DiscoveryResult(List<McpCatalogTool> tools, String discoveredAs) {
    }

    private record HttpResponse(int status, HttpHeaders headers, String body) {
    }

}
