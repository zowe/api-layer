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
import java.util.concurrent.Executors;

/**
 * In-process HTTP server standing in for the Gateway loopback route and the REST services behind
 * it (and, with another path, for the OpenAPI documents of the services). Every request is
 * recorded with the method, the raw (still encoded) path, the raw query, the headers and the
 * body; responses are configured per raw path.
 */
final class FakeRestService implements AutoCloseable {

    private final HttpServer server;
    private final Map<String, Response> responses = new ConcurrentHashMap<>();
    private final List<Recorded> requests = Collections.synchronizedList(new ArrayList<>());

    FakeRestService() throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", this::handle);
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
    }

    String url() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    String url(String path) {
        return url() + path;
    }

    FakeRestService respond(String rawPath, int status, String contentType, String body) {
        responses.put(rawPath, new Response(status, contentType, body));
        return this;
    }

    private void handle(HttpExchange exchange) {
        String rawPath = exchange.getRequestURI().getRawPath();
        String rawQuery = exchange.getRequestURI().getRawQuery();
        HttpHeaders headers = new HttpHeaders();
        exchange.getRequestHeaders().forEach((name, values) -> values.forEach(value -> headers.add(name, value)));
        Recorded recorded = new Recorded(exchange.getRequestMethod(), rawPath, rawQuery, headers, readBody(exchange));
        requests.add(recorded);
        Response response = responses.get(rawPath);
        try {
            if (response == null) {
                send(exchange, 404, "application/json", "");
            } else {
                send(exchange, response.status(), response.contentType(), response.body());
            }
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

    private static void send(HttpExchange exchange, int status, String contentType, String body) {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        try {
            if (contentType != null) {
                exchange.getResponseHeaders().set("Content-Type", contentType);
            }
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                try (OutputStream output = exchange.getResponseBody()) {
                    output.write(bytes);
                }
            }
        } catch (IOException ignored) {
            // the exchange is closed by the caller
        }
    }

    List<Recorded> requests() {
        return List.copyOf(requests);
    }

    List<Recorded> requests(String rawPath) {
        return requests.stream().filter(request -> request.rawPath().equals(rawPath)).toList();
    }

    @Override
    public void close() {
        server.stop(0);
    }

    /**
     * One request received by the fake.
     *
     * @param method   HTTP method
     * @param rawPath  raw (still percent-encoded) path of the request
     * @param rawQuery raw query string, {@code null} when the request has none
     * @param headers  headers of the request
     * @param body     body of the request decoded as UTF-8
     */
    record Recorded(String method, String rawPath, String rawQuery, HttpHeaders headers, String body) {

        String header(String name) {
            return headers.getFirst(name);
        }

    }

    private record Response(int status, String contentType, String body) {
    }

}
