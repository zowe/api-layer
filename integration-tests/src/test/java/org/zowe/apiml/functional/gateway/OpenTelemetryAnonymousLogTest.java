/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.functional.gateway;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.apache.http.HttpResponse;
import org.apache.http.NameValuePair;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.message.BasicNameValuePair;
import org.apache.http.util.EntityUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.startup.impl.ApiMediationLayerStartupChecker;
import org.zowe.apiml.util.categories.OpenTelemetryTest;
import org.zowe.apiml.util.categories.StartupCheck;
import org.zowe.apiml.util.http.HttpClientUtils;
import org.zowe.apiml.util.http.HttpRequestUtils;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Black-box verification of the OpenTelemetry log signal produced when the API Mediation Layer
 * routes a request to a service onboarded with the BYPASS authentication scheme (issue #4704).
 * <p>
 * The test runs in the environment that exports the API ML telemetry to the OpenTelemetry
 * Collector started by {@code otel/sh/start_containers.sh}. The collector writes the received
 * OTLP log records into {@code otel/otel-collector/logs.json}, which this test reads and parses.
 * The file location can be overridden with the {@code otel.collector.logs} system property.
 * <p>
 * The {@code @StartupCheck} and {@code @OpenTelemetryTest} tags make the class part of the
 * {@code runStartUpCheckWithOpenTelemetry} task only - regular integration test suites run against
 * environments where the telemetry export is disabled and exclude it.
 * <p>
 * Covered scenarios:
 * <ul>
 *     <li>an anonymous request routed to a BYPASS service yields a log signal with all attributes
 *     and {@code user.id=anonymous}, {@code auth.status=OK}</li>
 *     <li>a downstream error on a BYPASS service still yields {@code user.id=anonymous}</li>
 *     <li>an unauthenticated request to a service with a non-BYPASS scheme is rejected and does
 *     not carry {@code user.id=anonymous}</li>
 *     <li>a request to an unknown service does not carry {@code user.id=anonymous}</li>
 * </ul>
 */
@Slf4j
@StartupCheck
@OpenTelemetryTest
class OpenTelemetryAnonymousLogTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * The OpenTelemetry collector writes the received OTLP log records into this file. The test
     * tasks run with the repository root as the working directory, so the path is relative to it.
     * Override it with the {@code otel.collector.logs} system property when running elsewhere.
     */
    private static final Path LOGS_FILE = Paths.get(
        System.getProperty("otel.collector.logs", "otel/otel-collector/logs.json")
    );

    private static final Duration EXPORT_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration POLL_INTERVAL = Duration.ofMillis(100);

    private static final String BYPASS_SERVICE_ID = "dcbypass";
    private static final String BYPASS_SERVICE_INSTANCE_ID = "static-localhost:dcbypass:10012";
    private static final String BYPASS_ROUTE = "/" + BYPASS_SERVICE_ID + "/api/v1";
    private static final String ZOWE_JWT_ROUTE = "/zowejwt/api/v1";

    private record LogSignal(String severityText, Map<String, Object> attributes) {
    }

    @BeforeAll
    static void waitUntilReady() {
        new ApiMediationLayerStartupChecker().waitUntilReady();
    }

    @Test
    void givenAnonymousRequestToBypassRoute_whenRouted_thenLogSignalWithAnonymousUserId() throws IOException {
        String path = BYPASS_ROUTE + "/greeting";

        get(gatewayUri(path), 200);

        LogSignal signal = awaitLogSignal(path);
        assertEquals("INFO", signal.severityText());
        @SuppressWarnings("null")
        Map<String, Object> attributes = signal.attributes();
        assertEquals("GET", attributes.get("http.request.method"));
        assertEquals("https", attributes.get("url.scheme"));
        assertEquals(path, attributes.get("url.path"));
        assertEquals(BYPASS_SERVICE_ID, attributes.get("service.id"));
        assertEquals(BYPASS_SERVICE_INSTANCE_ID, attributes.get("service.instance.id"));
        assertEquals("bypass", attributes.get("auth.service.auth.method"));
        assertEquals("200", attributes.get("service.response_code"));
        assertEquals("anonymous", attributes.get("user.id"));
        assertEquals("OK", attributes.get("auth.status"));
        assertFalse(attributes.containsKey("auth.error.type"));
        assertFalse(attributes.containsKey("auth.error.message"));
    }

    @Test
    void givenAnonymousRequestToBypassRoute_whenDownstreamFails_thenLogSignalWithAnonymousUserId() throws IOException {
        String path = BYPASS_ROUTE + "/status-code";

        get(gatewayUri(path, new BasicNameValuePair("code", "500")), 500);

        LogSignal signal = awaitLogSignal(path);
        assertEquals("INFO", signal.severityText());
        @SuppressWarnings("null")
        Map<String, Object> attributes = signal.attributes();
        assertEquals("GET", attributes.get("http.request.method"));
        assertEquals("https", attributes.get("url.scheme"));
        assertEquals(path, attributes.get("url.path"));
        assertEquals(BYPASS_SERVICE_ID, attributes.get("service.id"));
        assertEquals(BYPASS_SERVICE_INSTANCE_ID, attributes.get("service.instance.id"));
        assertEquals("bypass", attributes.get("auth.service.auth.method"));
        assertEquals("500", attributes.get("service.response_code"));
        assertEquals("anonymous", attributes.get("user.id"));
        assertEquals("OK", attributes.get("auth.status"));
        assertFalse(attributes.containsKey("auth.error.type"));
        assertFalse(attributes.containsKey("auth.error.message"));
    }

    @Test
    void givenUnauthenticatedRequestToZoweJwtRoute_thenNoAnonymousUserId() throws IOException {
        String path = ZOWE_JWT_ROUTE + "/greeting";

        get(gatewayUri(path), 200);

        LogSignal signal = awaitLogSignal(path);
        @SuppressWarnings("null")
        Map<String, Object> attributes = signal.attributes();
        assertEquals("GET", attributes.get("http.request.method"));
        assertEquals("https", attributes.get("url.scheme"));
        assertEquals(path, attributes.get("url.path"));
        assertEquals("zowejwt", attributes.get("service.id"));
        assertEquals("static-localhost:zowejwt:10012", attributes.get("service.instance.id"));
        assertEquals("zoweJwt", attributes.get("auth.service.auth.method"));
        assertEquals("200", attributes.get("service.response_code"));
        assertEquals("ERROR", attributes.get("auth.status"));
        assertTrue(attributes.containsKey("auth.error.type"));
        assertTrue(attributes.containsKey("auth.error.message"));
        assertFalse(attributes.containsKey("user.id"));
    }

    @Test
    void givenRequestToUnknownService_whenRejected_thenNoAnonymousUserId() throws IOException {
        String path = "/nonexistentservice/api/v1/greeting";

        get(gatewayUri(path), 404);

        LogSignal signal = awaitLogSignal(path);
        @SuppressWarnings("null")
        Map<String, Object> attributes = signal.attributes();
        assertEquals("GET", attributes.get("http.request.method"));
        assertEquals("https", attributes.get("url.scheme"));
        assertEquals(path, attributes.get("url.path"));
        assertEquals("nonexistentservice", attributes.get("service.id"));
        assertEquals("404", attributes.get("service.response_code"));
        assertFalse(attributes.containsKey("user.id"));
        assertFalse(attributes.containsKey("auth.status"));
    }

    private URI gatewayUri(String path, NameValuePair... queryParameters) {
        return HttpRequestUtils.getUriFromGateway(path, queryParameters);
    }

    private void get(URI uri, int expectedStatusCode) throws IOException {
        HttpResponse response = HttpClientUtils.client().execute(new HttpGet(uri));
        try {
            assertEquals(expectedStatusCode, response.getStatusLine().getStatusCode(),
                "Unexpected response status for GET " + uri);
        } finally {
            EntityUtils.consumeQuietly(response.getEntity());
        }
    }

    private LogSignal awaitLogSignal(String urlPath) {
        await("OpenTelemetry log record for " + urlPath + " in " + LOGS_FILE.toAbsolutePath())
            .atMost(EXPORT_TIMEOUT)
            .pollInterval(POLL_INTERVAL)
            .until(() -> findLogSignal(urlPath) != null);

        LogSignal signal = findLogSignal(urlPath);
        Objects.requireNonNull(signal, "Log record for " + urlPath + " disappeared");
        return signal;
    }

    private LogSignal findLogSignal(String urlPath) {
        if (!Files.isRegularFile(LOGS_FILE)) {
            log.debug("OpenTelemetry collector log file {} does not exist yet", LOGS_FILE.toAbsolutePath());
            return null;
        }

        List<String> lines;
        try {
            lines = Files.readAllLines(LOGS_FILE);
        } catch (IOException e) {
            log.debug("Cannot read OpenTelemetry collector log file {}", LOGS_FILE.toAbsolutePath(), e);
            return null;
        }

        for (String line : lines) {
            if (line.isBlank()) {
                continue;
            }
            try {
                LogSignal signal = findLogSignal(MAPPER.readTree(line), urlPath);
                if (signal != null) {
                    return signal;
                }
            } catch (IOException e) {
                log.debug("Cannot parse a line of {}: {}", LOGS_FILE.toAbsolutePath(), e.getMessage());
            }
        }
        return null;
    }

    private LogSignal findLogSignal(JsonNode node, String urlPath) {
        if (node == null) {
            return null;
        }

        if (node.isObject() && node.has("body") && node.get("body").has("stringValue")) {
            Map<String, Object> attributes = parseAttributes(node.get("body").get("stringValue").asText());
            if (urlPath.equals(attributes.get("url.path"))) {
                String severityText = node.has("severityText") ? node.get("severityText").asText() : null;
                return new LogSignal(severityText, attributes);
            }
        }

        for (JsonNode child : node) {
            LogSignal signal = findLogSignal(child, urlPath);
            if (signal != null) {
                return signal;
            }
        }
        return null;
    }

    private Map<String, Object> parseAttributes(String body) {
        try {
            return MAPPER.readValue(body, new TypeReference<>() {
            });
        } catch (IOException e) {
            log.debug("The log record body is not a JSON object: {}", e.getMessage());
            return Map.of();
        }
    }

}
