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
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.springframework.http.HttpHeaders;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * In-process HTTP server standing in for the Gateway loopback route (and, with its endpoints, for
 * the MCP servers behind it). Every endpoint behaves like a small Streamable-HTTP MCP server:
 * {@code initialize}, {@code notifications/initialized}, paginated {@code tools/list},
 * {@code tools/call} and {@code DELETE}. Requests are recorded for assertions (method, path,
 * headers, body).
 */
final class FakeMcpBackend implements AutoCloseable {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final HttpServer server;
    private final Map<String, Endpoint> endpoints = new ConcurrentHashMap<>();
    private final List<Recorded> requests = Collections.synchronizedList(new ArrayList<>());

    FakeMcpBackend() throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", this::handle);
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
    }

    String url() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    Endpoint endpoint(String path) {
        return endpoints.computeIfAbsent(path, Endpoint::new);
    }

    int port() {
        return server.getAddress().getPort();
    }

    @FunctionalInterface
    interface CallHandler {
        void accept(HttpExchange exchange, Recorded request) throws IOException;
    }

    List<Recorded> requests() {
        return List.copyOf(requests);
    }

    List<Recorded> requests(String path) {
        return requests.stream().filter(request -> request.path().equals(path)).toList();
    }

    List<Recorded> requests(String path, String method) {
        return requests.stream()
            .filter(request -> request.path().equals(path) && request.method().equals(method))
            .toList();
    }

    private void handle(HttpExchange exchange) {
        String path = exchange.getRequestURI().getPath();
        String method = exchange.getRequestMethod();
        String body = readBody(exchange);
        HttpHeaders headers = new HttpHeaders();
        exchange.getRequestHeaders().forEach((name, values) -> values.forEach(value -> headers.add(name, value)));
        Recorded recorded = new Recorded(method, path, headers, body);
        requests.add(recorded);

        Endpoint endpoint = endpoints.get(path);
        try {
            if (endpoint == null) {
                send(exchange, 404, "application/json", "");
            } else {
                endpoint.respond(exchange, recorded);
            }
        } catch (Exception e) {
            respondQuietly(exchange, 500, "application/json", "{\"error\":\"fake backend failure\"}");
        } finally {
            exchange.close();
        }
    }

    private static String readBody(HttpExchange exchange) {
        try (InputStream input = exchange.getRequestBody()) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    static void send(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        if (contentType != null) {
            exchange.getResponseHeaders().set("Content-Type", contentType);
        }
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            try (OutputStream output = exchange.getResponseBody()) {
                output.write(bytes);
            }
        }
    }

    private static void respondQuietly(HttpExchange exchange, int status, String contentType, String body) {
        try {
            send(exchange, status, contentType, body);
        } catch (IOException ignored) {
            // the exchange is closed in the finally block
        }
    }

    /**
     * One request received by the fake backend.
     */
    record Recorded(String method, String path, HttpHeaders headers, String body) {

        String header(String name) {
            return headers.getFirst(name);
        }

        JsonNode json() {
            try {
                return MAPPER.readTree(body);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }

    }

    /**
     * Endpoint of the fake backend emulating one MCP server.
     */
    final class Endpoint {

        private final String path;
        private String sessionId = "backend-session-1";
        private List<List<String>> toolPages = List.of(List.of());
        private boolean endlessCursor;
        private int failureStatus;
        private long delayMillis;
        private CallHandler onCall;
        private final List<String> initializeMethods = Collections.synchronizedList(new ArrayList<>());

        private Endpoint(String path) {
            this.path = path;
        }

        Endpoint sessionId(String sessionId) {
            this.sessionId = sessionId;
            return this;
        }

        Endpoint toolPages(List<List<String>> toolPages) {
            this.toolPages = toolPages;
            return this;
        }

        /**
         * Makes every {@code tools/list} page announce another page, so that the list never ends.
         */
        Endpoint endlessPages() {
            this.endlessCursor = true;
            return this;
        }

        Endpoint failureStatus(int failureStatus) {
            this.failureStatus = failureStatus;
            return this;
        }

        Endpoint delayMillis(long delayMillis) {
            this.delayMillis = delayMillis;
            return this;
        }

        Endpoint onCall(CallHandler onCall) {
            this.onCall = onCall;
            return this;
        }

        List<String> initializeMethods() {
            return List.copyOf(initializeMethods);
        }

        private void respond(HttpExchange exchange, Recorded request) throws IOException {
            if (delayMillis > 0) {
                try {
                    Thread.sleep(delayMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (failureStatus > 0) {
                send(exchange, failureStatus, "application/json", "{\"error\":\"backend failure\"}");
                return;
            }
            if ("DELETE".equals(request.method())) {
                send(exchange, 200, null, "");
                return;
            }
            if (!"POST".equals(request.method())) {
                send(exchange, 405, null, "");
                return;
            }

            JsonNode message = request.json();
            String method = message.path("method").asText();
            initializeMethods.add(method);
            switch (method) {
                case "initialize" -> initialize(exchange, message);
                case "notifications/initialized" -> send(exchange, 202, null, "");
                case "tools/list" -> toolsList(exchange, message);
                case "tools/call" -> toolsCall(exchange, request, message);
                default -> send(exchange, 200, "application/json", "{\"jsonrpc\":\"2.0\",\"id\":"
                    + message.get("id") + ",\"error\":{\"code\":-32601,\"message\":\"Method not found\"}}");
            }
        }

        private void initialize(HttpExchange exchange, JsonNode message) throws IOException {
            ObjectNode response = MAPPER.createObjectNode();
            response.put("jsonrpc", "2.0");
            response.set("id", message.get("id"));
            ObjectNode result = response.putObject("result");
            result.put("protocolVersion", "2025-11-25");
            result.putObject("capabilities").putObject("tools");
            result.putObject("serverInfo").put("name", "fake-backend").put("version", "1.0.0");
            if (sessionId != null) {
                exchange.getResponseHeaders().set(McpMessage.SESSION_ID_HEADER, sessionId);
            }
            send(exchange, 200, "application/json", response.toString());
        }

        private void toolsList(HttpExchange exchange, JsonNode message) throws IOException {
            JsonNode cursor = message.path("params").path("cursor");
            int index = 0;
            if (!cursor.isMissingNode() && !cursor.isNull()) {
                index = Integer.parseInt(cursor.asText().replace("page-", ""));
            }
            ObjectNode response = MAPPER.createObjectNode();
            response.put("jsonrpc", "2.0");
            response.set("id", message.get("id"));
            ObjectNode result = response.putObject("result");
            ArrayNode tools = result.putArray("tools");
            List<String> names = (index < toolPages.size()) ? toolPages.get(index) : List.of();
            for (String name : names) {
                ObjectNode tool = tools.addObject();
                tool.put("name", name);
                tool.put("description", "Tool " + name);
                tool.putObject("inputSchema").put("type", "object");
            }
            if (index + 1 < toolPages.size()) {
                result.put("nextCursor", "page-" + (index + 1));
            }
            if (endlessCursor) {
                result.put("nextCursor", "page-" + (index + 1));
            }
            send(exchange, 200, "application/json", response.toString());
        }

        private void toolsCall(HttpExchange exchange, Recorded request, JsonNode message) throws IOException {
            if (onCall != null) {
                onCall.accept(exchange, request);
                return;
            }
            ObjectNode response = MAPPER.createObjectNode();
            response.put("jsonrpc", "2.0");
            response.set("id", message.get("id"));
            response.putObject("result").putArray("content")
                .addObject().put("type", "text").put("text", "called " + message.path("params").path("name").asText());
            send(exchange, 200, "application/json", response.toString());
        }

    }

    /**
     * Waits for the given latch, used by Server-Sent Events endpoints that hold the stream open.
     */
    static void await(CountDownLatch latch) throws IOException {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IOException("timed out waiting for the test latch");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while waiting for the test latch", e);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }

}
