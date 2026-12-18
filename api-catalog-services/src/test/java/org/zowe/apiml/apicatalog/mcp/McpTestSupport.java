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

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.reactive.MockClientHttpRequest;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;
import org.zowe.apiml.product.gateway.GatewayClient;
import org.zowe.apiml.product.instance.ServiceAddress;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * Shared helpers of the MCP discovery unit tests: a mocked Gateway as an {@link ExchangeFunction}
 * and fake tokens.
 */
final class McpTestSupport {

    static final String GATEWAY_BASE = "https://gateway:10010";
    static final String USER_ID = "ZWEUSER";
    static final String COOKIE_NAME = "apimlAuthenticationToken";
    static final String SERVICE_ID = "mcpservice";
    static final String MCP_PATH = "/mcpservice/api/v1/mcp";
    static final String MCP_URL = GATEWAY_BASE + MCP_PATH;
    static final String LOGIN_URL = McpTechnicalUserAuthenticator.LOGIN_PATH;

    private static final ExchangeStrategies TEST_STRATEGIES = ExchangeStrategies.builder()
        .codecs(configurer -> configurer.defaultCodecs().maxInMemorySize(20 * 1024 * 1024))
        .build();

    private McpTestSupport() {
    }

    static GatewayClient gatewayClient() {
        return new GatewayClient(ServiceAddress.builder().scheme("https").hostname("gateway:10010").build());
    }

    static WebClient webClient(ExchangeFunction exchangeFunction) {
        return WebClient.builder()
            .exchangeFunction(exchangeFunction)
            .codecs(configurer -> configurer.defaultCodecs().maxInMemorySize(20 * 1024 * 1024))
            .build();
    }

    static ClientResponse response(int status, String contentType, String body) {
        ClientResponse.Builder builder = ClientResponse.create(HttpStatusCode.valueOf(status), TEST_STRATEGIES);
        if (contentType != null) {
            builder.header(HttpHeaders.CONTENT_TYPE, contentType);
        }
        if (body != null) {
            builder.body(body);
        }
        return builder.build();
    }

    static ClientResponse json(int status, String body) {
        return response(status, MediaType.APPLICATION_JSON_VALUE, body);
    }

    static ClientResponse sse(int status, String body) {
        return response(status, MediaType.TEXT_EVENT_STREAM_VALUE, body);
    }

    static ClientResponse jsonWithHeader(int status, String headerName, String headerValue, String body) {
        return ClientResponse.create(HttpStatusCode.valueOf(status), TEST_STRATEGIES)
            .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
            .header(headerName, headerValue)
            .body(body)
            .build();
    }

    static ClientResponse sseWithHeader(int status, String headerName, String headerValue, String body) {
        return ClientResponse.create(HttpStatusCode.valueOf(status), TEST_STRATEGIES)
            .header(HttpHeaders.CONTENT_TYPE, MediaType.TEXT_EVENT_STREAM_VALUE)
            .header(headerName, headerValue)
            .body(body)
            .build();
    }

    static ClientResponse loginResponse(String jwt) {
        return ClientResponse.create(HttpStatusCode.valueOf(204), TEST_STRATEGIES)
            .header(HttpHeaders.SET_COOKIE, COOKIE_NAME + "=" + jwt + "; Path=/; HttpOnly")
            .build();
    }

    static String jwt(String userId, Instant expiresAt) {
        String header = base64Url("{\"alg\":\"HS256\",\"typ\":\"JWT\"}");
        String payload = base64Url("{\"sub\":\"" + userId + "\""
            + ((expiresAt == null) ? "" : ",\"exp\":" + expiresAt.getEpochSecond()) + "}");
        return header + "." + payload + ".signature";
    }

    static String toolsResult(int id, String... toolNames) {
        StringBuilder tools = new StringBuilder();
        for (int i = 0; i < toolNames.length; i++) {
            if (i > 0) {
                tools.append(',');
            }
            tools.append("{\"name\":\"").append(toolNames[i])
                .append("\",\"title\":\"Title of ").append(toolNames[i])
                .append("\",\"description\":\"Description of ").append(toolNames[i])
                .append("\",\"inputSchema\":{\"type\":\"object\",\"properties\":{\"arg\":{\"type\":\"string\"}}}}");
        }
        return "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"result\":{\"tools\":[" + tools + "]}}";
    }

    static String toolsResultWithCursor(int id, String nextCursor, String... toolNames) {
        String base = toolsResult(id, toolNames);
        return base.substring(0, base.length() - 2) + ",\"nextCursor\":\"" + nextCursor + "\"}}";
    }

    static String initializeResult(int id) {
        return "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"result\":{\"protocolVersion\":\"2025-11-25\","
            + "\"capabilities\":{\"tools\":{}},\"serverInfo\":{\"name\":\"mcp\",\"version\":\"1.0.0\"}}}";
    }

    static RecordedRequest record(ClientRequest request) {
        String body;
        try {
            MockClientHttpRequest mockRequest = new MockClientHttpRequest(request.method(), request.url());
            request.writeTo(mockRequest, TEST_STRATEGIES).block(Duration.ofSeconds(5));
            body = mockRequest.getBodyAsString().block(Duration.ofSeconds(5));
        } catch (RuntimeException e) {
            throw e;
        }
        HttpHeaders headers = new HttpHeaders();
        request.headers().forEach((name, values) -> headers.addAll(name, values));
        return new RecordedRequest(request.method(), request.url().toString(), headers, (body == null) ? "" : body);
    }

    private static String base64Url(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Mocked Gateway recording every request it receives.
     */
    static final class Recorder {

        private final List<RecordedRequest> requests = new CopyOnWriteArrayList<>();
        private Function<RecordedRequest, Mono<ClientResponse>> handler = request -> Mono.error(
            new IllegalStateException("No Gateway response configured for " + request.method() + " " + request.url()));

        void respond(Function<RecordedRequest, ClientResponse> responder) {
            this.handler = request -> Mono.just(responder.apply(request));
        }

        void respondMono(Function<RecordedRequest, Mono<ClientResponse>> handler) {
            this.handler = handler;
        }

        WebClient webClient() {
            return McpTestSupport.webClient(request -> {
                RecordedRequest recorded = record(request);
                requests.add(recorded);
                return handler.apply(recorded);
            });
        }

        List<RecordedRequest> requests() {
            return requests;
        }

    }

    /**
     * Request observed by the mocked Gateway.
     */
    record RecordedRequest(HttpMethod method, String url, HttpHeaders headers, String body) {

        String header(String name) {
            return headers.getFirst(name);
        }

    }

}
