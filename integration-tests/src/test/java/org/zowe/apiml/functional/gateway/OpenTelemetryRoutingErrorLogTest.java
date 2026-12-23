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
import io.restassured.RestAssured;
import io.restassured.config.RestAssuredConfig;
import lombok.extern.slf4j.Slf4j;
import org.apache.catalina.LifecycleException;
import org.apache.http.HttpResponse;
import org.apache.http.NameValuePair;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.message.BasicNameValuePair;
import org.apache.http.util.EntityUtils;
import org.json.JSONException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.startup.impl.ApiMediationLayerStartupChecker;
import org.zowe.apiml.util.categories.OpenTelemetryTest;
import org.zowe.apiml.util.categories.StartupCheck;
import org.zowe.apiml.util.config.RandomPorts;
import org.zowe.apiml.util.http.HttpClientUtils;
import org.zowe.apiml.util.http.HttpRequestUtils;
import org.zowe.apiml.util.service.VirtualService;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.zowe.apiml.util.SecurityUtils.getConfiguredSslConfig;

/**
 * Black-box verification of the OpenTelemetry log signal produced when the API Mediation Layer
 * cannot route a request - either the service ID is unknown or the service has no reachable
 * instance (issue #4705).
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
 *     <li>a request to an unknown service ID (404) yields a log signal with
 *     {@code http.response.status_code=404}, {@code error.type=Service not onboarded} and
 *     {@code error.message} naming the attempted service</li>
 *     <li>a request to a registered service whose instance cannot be reached (503) yields a log
 *     signal with {@code http.response.status_code=503},
 *     {@code error.type=Service instance not available} and the routing error message</li>
 *     <li>a negative control: a 404 answered by a reached downstream service is not a routing
 *     error and carries no {@code error.*} attributes</li>
 *     <li>a negative control: a successful routed request carries no {@code error.*} attributes</li>
 * </ul>
 */
@Slf4j
@StartupCheck
@OpenTelemetryTest
class OpenTelemetryRoutingErrorLogTest {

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

    private static final int TIMEOUT = 30;

    private static final String OTEL_SCOPE = "org.zowe.apiml.opentelemetry";

    private static final String UNKNOWN_SERVICE_ID = "nonexistentservice";
    private static final String UNKNOWN_SERVICE_PATH = "/" + UNKNOWN_SERVICE_ID + "/api/v1/greeting";

    private static final String UNAVAILABLE_SERVICE_ID = "otelunavailableservice";
    private static final String UNAVAILABLE_SERVICE_PATH = "/" + UNAVAILABLE_SERVICE_ID + "/api/v1/greeting";

    private static final String BYPASS_SERVICE_ID = "dcbypass";
    private static final String BYPASS_ROUTE = "/" + BYPASS_SERVICE_ID + "/api/v1";

    private static RestAssuredConfig originalRestAssuredConfig;

    private record LogSignal(String severityText, String scopeName, long timeUnixNano, Map<String, Object> attributes) {
    }

    @BeforeAll
    static void waitUntilReady() {
        new ApiMediationLayerStartupChecker().waitUntilReady();
        originalRestAssuredConfig = RestAssured.config;
        RestAssured.config = RestAssured.config().sslConfig(getConfiguredSslConfig());
    }

    @AfterAll
    static void restoreRestAssured() {
        RestAssured.config = originalRestAssuredConfig;
    }

    @Test
    void givenUnknownService_whenRequested_thenLogSignalWithErrorAttributes() throws IOException {
        String path = UNKNOWN_SERVICE_PATH;
        long existing = countLogSignals(path);
        long start = System.currentTimeMillis();

        get(gatewayUri(path), 404);

        LogSignal signal = awaitNewLogSignal(path, existing);
        assertEquals("INFO", signal.severityText());
        assertEquals(OTEL_SCOPE, signal.scopeName());
        assertTrue(signal.timeUnixNano() >= (start - 1000) * 1_000_000L,
            "The log record timestamp should be the time of the event: " + signal.timeUnixNano());
        @SuppressWarnings("null")
        Map<String, Object> attributes = signal.attributes();
        assertEquals("GET", attributes.get("http.request.method"));
        assertEquals("https", attributes.get("url.scheme"));
        assertEquals(path, attributes.get("url.path"));
        assertEquals(UNKNOWN_SERVICE_ID, attributes.get("service.id"));
        assertEquals("404", attributes.get("http.response.status_code"));
        assertEquals("Service not onboarded", attributes.get("error.type"));
        assertEquals("Service " + UNKNOWN_SERVICE_ID + " is not registered in the API ML", attributes.get("error.message"));
        // The pre-existing attribute stays populated on error records - the #4704 tests assert it for this path
        assertEquals("404", attributes.get("service.response_code"));
        // No route was matched, so nothing auth- or instance-related could be resolved
        assertFalse(attributes.containsKey("service.instance.id"));
        assertFalse(attributes.containsKey("user.id"));
        assertFalse(attributes.containsKey("auth.status"));
        assertFalse(attributes.containsKey("auth.service.auth.method"));
    }

    @Test
    void givenServiceInstanceNotAvailable_whenRequested_thenLogSignalWithErrorAttributes() throws IOException, LifecycleException, JSONException {
        String path = UNAVAILABLE_SERVICE_PATH;
        // Two ports are requested on purpose - the generator trips over a null port check when asked for one
        int port = RandomPorts.generateUniquePorts(2).get(0);
        var service = new VirtualService(UNAVAILABLE_SERVICE_ID, port);
        String hostname = System.getProperty("test.hostname");
        service.hostname(hostname != null ? hostname : "localhost");

        try {
            service.start().waitForGatewayRegistration(TIMEOUT);
            // The instance stays registered but nothing listens on its port (simulates a crashed service)
            service.zombie();

            long existing = countLogSignals(path);
            long start = System.currentTimeMillis();

            get(gatewayUri(path), 503);

            LogSignal signal = awaitNewLogSignal(path, existing);
            assertEquals("INFO", signal.severityText());
            assertEquals(OTEL_SCOPE, signal.scopeName());
            assertTrue(signal.timeUnixNano() >= (start - 1000) * 1_000_000L,
                "The log record timestamp should be the time of the event: " + signal.timeUnixNano());
            @SuppressWarnings("null")
            Map<String, Object> attributes = signal.attributes();
            assertEquals("GET", attributes.get("http.request.method"));
            assertEquals("https", attributes.get("url.scheme"));
            assertEquals(path, attributes.get("url.path"));
            assertEquals(UNAVAILABLE_SERVICE_ID, attributes.get("service.id"));
            assertEquals("localhost:" + UNAVAILABLE_SERVICE_ID + ":" + port, attributes.get("service.instance.id"));
            assertEquals("503", attributes.get("http.response.status_code"));
            assertEquals("Service instance not available", attributes.get("error.type"));
            Object errorMessage = attributes.get("error.message");
            assertNotNull(errorMessage);
            assertTrue(errorMessage.toString().startsWith("Service is not available at "),
                "Unexpected error.message: " + errorMessage);
            assertTrue(errorMessage.toString().contains(":" + port),
                "The error.message should name the unreachable instance: " + errorMessage);
            // The pre-existing attribute stays populated on error records
            assertEquals("503", attributes.get("service.response_code"));
            assertFalse(attributes.containsKey("user.id"));
            assertFalse(attributes.containsKey("auth.status"));
            assertFalse(attributes.containsKey("auth.error.type"));
            assertFalse(attributes.containsKey("auth.error.message"));
        } finally {
            try {
                service.close();
            } catch (Exception e) {
                log.debug("Cannot clean up the virtual service {}", UNAVAILABLE_SERVICE_ID, e);
            }
        }
    }

    @Test
    void givenDownstreamNotFoundOnRegisteredService_whenRequested_thenNoErrorAttributes() throws IOException {
        String path = BYPASS_ROUTE + "/status-code";
        long existing = countLogSignals(path);

        get(gatewayUri(path, new BasicNameValuePair("code", "404")), 404);

        LogSignal signal = awaitNewLogSignal(path, existing);
        @SuppressWarnings("null")
        Map<String, Object> attributes = signal.attributes();
        assertEquals("GET", attributes.get("http.request.method"));
        assertEquals(path, attributes.get("url.path"));
        assertEquals(BYPASS_SERVICE_ID, attributes.get("service.id"));
        assertEquals("404", attributes.get("service.response_code"));
        assertFalse(attributes.containsKey("http.response.status_code"));
        assertFalse(attributes.containsKey("error.type"));
        assertFalse(attributes.containsKey("error.message"));
    }

    @Test
    void givenRoutedRequest_whenSuccessful_thenNoErrorAttributes() throws IOException {
        String path = BYPASS_ROUTE + "/greeting";
        long existing = countLogSignals(path);

        get(gatewayUri(path), 200);

        LogSignal signal = awaitNewLogSignal(path, existing);
        @SuppressWarnings("null")
        Map<String, Object> attributes = signal.attributes();
        assertEquals("GET", attributes.get("http.request.method"));
        assertEquals(path, attributes.get("url.path"));
        assertEquals(BYPASS_SERVICE_ID, attributes.get("service.id"));
        assertEquals("200", attributes.get("service.response_code"));
        assertFalse(attributes.containsKey("http.response.status_code"));
        assertFalse(attributes.containsKey("error.type"));
        assertFalse(attributes.containsKey("error.message"));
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

    private LogSignal awaitNewLogSignal(String urlPath, long existing) {
        await("OpenTelemetry log record for " + urlPath + " in " + LOGS_FILE.toAbsolutePath())
            .atMost(EXPORT_TIMEOUT)
            .pollInterval(POLL_INTERVAL)
            .until(() -> findLogSignals(urlPath).size() > existing);

        List<LogSignal> signals = findLogSignals(urlPath);
        return signals.get(signals.size() - 1);
    }

    private long countLogSignals(String urlPath) {
        return findLogSignals(urlPath).size();
    }

    private List<LogSignal> findLogSignals(String urlPath) {
        List<LogSignal> signals = new ArrayList<>();
        if (!Files.isRegularFile(LOGS_FILE)) {
            log.debug("OpenTelemetry collector log file {} does not exist yet", LOGS_FILE.toAbsolutePath());
            return signals;
        }

        List<String> lines;
        try {
            lines = Files.readAllLines(LOGS_FILE);
        } catch (IOException e) {
            log.debug("Cannot read OpenTelemetry collector log file {}", LOGS_FILE.toAbsolutePath(), e);
            return signals;
        }

        for (String line : lines) {
            if (line.isBlank()) {
                continue;
            }
            try {
                collectLogSignals(MAPPER.readTree(line), urlPath, null, signals);
            } catch (IOException e) {
                log.debug("Cannot parse a line of {}: {}", LOGS_FILE.toAbsolutePath(), e.getMessage());
            }
        }
        return signals;
    }

    private void collectLogSignals(JsonNode node, String urlPath, String scopeName, List<LogSignal> signals) {
        if (node == null) {
            return;
        }

        if (node.isObject() && node.has("scope") && node.get("scope").has("name")) {
            scopeName = node.get("scope").get("name").asText();
        }

        if (node.isObject() && node.has("body") && node.get("body").has("stringValue")) {
            Map<String, Object> attributes = parseAttributes(node.get("body").get("stringValue").asText());
            if (urlPath.equals(attributes.get("url.path"))) {
                String severityText = node.has("severityText") ? node.get("severityText").asText() : null;
                long timeUnixNano = node.has("timeUnixNano") ? node.get("timeUnixNano").asLong() : 0L;
                signals.add(new LogSignal(severityText, scopeName, timeUnixNano, attributes));
            }
        }

        for (JsonNode child : node) {
            collectLogSignals(child, urlPath, scopeName, signals);
        }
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
