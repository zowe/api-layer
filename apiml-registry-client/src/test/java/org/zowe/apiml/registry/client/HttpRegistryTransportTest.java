/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.registry.client;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.zowe.apiml.registry.client.RegistryTransport.RegistryTransportException;
import org.zowe.apiml.registry.codec.RegistryCodec;
import org.zowe.apiml.registry.codec.WireFormat;
import org.zowe.apiml.registry.model.Application;
import org.zowe.apiml.registry.model.Applications;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.ServiceInstance;

import javax.net.ssl.SSLContext;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Drives {@link HttpRegistryTransport} against a real HTTP server rather than a mocked HttpClient: the transport
 * builds its own client, so only the bytes on the wire show what it actually sends - the method, the path, the
 * {@code Accept} and {@code Authorization} headers, and the failover order across configured URLs.
 */
class HttpRegistryTransportTest {

    private static final long NOW = 1_700_000_000_000L;
    private static final int TIMEOUT_MS = 2_000;

    private final List<AutoCloseable> resources = new ArrayList<>();

    @AfterEach
    void tearDown() throws Exception {
        for (AutoCloseable resource : resources) {
            resource.close();
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Construction and credentials
    // ---------------------------------------------------------------------------------------------------------

    @Test
    void givenNoServiceUrls_whenBuilt_thenItIsRejected() {
        var sslContext = sslContext();
        var codec = new RegistryCodec();

        var nullList = assertThrows(IllegalArgumentException.class,
            () -> new HttpRegistryTransport(null, sslContext, codec, true, TIMEOUT_MS, TIMEOUT_MS, null));
        assertEquals("At least one Discovery Service URL is required", nullList.getMessage());

        var emptyList = assertThrows(IllegalArgumentException.class,
            () -> new HttpRegistryTransport(List.of(), sslContext, codec, true, TIMEOUT_MS, TIMEOUT_MS, null));
        assertEquals("At least one Discovery Service URL is required", emptyList.getMessage());
    }

    @Test
    void givenPlainHttpUrl_whenBuilt_thenTheWarningIsLoggedAndHttpsIsSilent() {
        Logger logger = (Logger) LoggerFactory.getLogger(HttpRegistryTransport.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            String plain = "http://discovery-service:10011/eureka";
            transport(plain, new RegistryCodec(), null, true);

            assertThat(appender.list).hasSize(1);
            ILoggingEvent warning = appender.list.get(0);
            assertEquals(Level.WARN, warning.getLevel());
            assertTrue(warning.getFormattedMessage().contains(plain));
            assertTrue(warning.getFormattedMessage().contains("plain HTTP"));

            appender.list.clear();
            transport("https://discovery-service:10011/eureka", new RegistryCodec(), null, true);
            assertTrue(appender.list.isEmpty(), "an https:// URL must not produce a plain HTTP warning");
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void givenConfiguredCredentials_whenACallIsMade_thenTheAuthorizationHeaderIsSent() throws Exception {
        var server = server().respond(200);
        var transport = track(new HttpRegistryTransport(List.of(server.url()), sslContext(), new RegistryCodec(),
            true, TIMEOUT_MS, TIMEOUT_MS, new HttpRegistryTransport.Credentials("eureka", "password")));

        assertTrue(transport.renew("GATEWAY", "gateway-1"));

        var request = server.only();
        assertEquals("PUT", request.method());
        assertEquals("/eureka/apps/GATEWAY/gateway-1", request.path());
        assertEquals("application/json", request.headers().getFirst("Accept"));
        assertEquals("Basic " + base64("eureka:password"), request.headers().getFirst("Authorization"));
    }

    @Test
    void givenNoCredentials_whenACallIsMade_thenNoAuthorizationHeaderIsSent() throws Exception {
        var server = server().respond(200);
        var transport = transport(server.url(), new RegistryCodec(), null, true);

        assertTrue(transport.renew("GATEWAY", "gateway-1"));

        assertNull(server.only().headers().getFirst("Authorization"));
    }

    @Test
    void givenBlankUserid_whenBuilt_thenNoAuthorizationHeaderIsSent() throws Exception {
        var server = server().respond(200);
        var transport = track(new HttpRegistryTransport(List.of(server.url()), sslContext(), new RegistryCodec(),
            true, TIMEOUT_MS, TIMEOUT_MS, new HttpRegistryTransport.Credentials("", "password")));

        assertTrue(transport.renew("GATEWAY", "gateway-1"));

        assertNull(server.only().headers().getFirst("Authorization"));
    }

    @Test
    void givenUseridWithoutPassword_whenBuilt_thenTheHeaderEncodesAnEmptyPassword() throws Exception {
        var server = server().respond(200);
        var transport = track(new HttpRegistryTransport(List.of(server.url()), sslContext(), new RegistryCodec(),
            true, TIMEOUT_MS, TIMEOUT_MS, new HttpRegistryTransport.Credentials("eureka", null)));

        assertTrue(transport.renew("GATEWAY", "gateway-1"));

        assertEquals("Basic " + base64("eureka:"), server.only().headers().getFirst("Authorization"));
    }

    @Test
    void givenCredentialsInAnUrl_whenTheCallFailsOver_thenTheOtherRegistryReceivesNoCredentials() throws Exception {
        var failing = server().respond(500, "boom");
        var healthy = server().respond(200);
        String embedded = failing.url().replace("http://", "http://eureka:password@");
        var transport = track(new HttpRegistryTransport(List.of(embedded, healthy.url()), sslContext(),
            new RegistryCodec(), true, TIMEOUT_MS, TIMEOUT_MS, HttpRegistryTransport.Credentials.NONE));

        assertTrue(transport.renew("GATEWAY", "gateway-1"));

        assertEquals("Basic " + base64("eureka:password"),
            failing.only().headers().getFirst("Authorization"));
        assertNull(healthy.only().headers().getFirst("Authorization"),
            "credentials embedded in one configured URL must not be sent to another registry");
    }

    @Test
    void givenCredentials_whenPrinted_thenThePasswordIsMasked() {
        String rendered = new HttpRegistryTransport.Credentials("eureka", "s3cr3t").toString();

        assertFalse(rendered.contains("s3cr3t"));
        assertEquals("Credentials[userid=eureka, password=****]", rendered);
    }

    @Test
    void givenNonStrictHostnameVerification_whenCalling_thenTheRegistryIsStillReached() throws Exception {
        var server = server().respond(200);
        var transport = transport(server.url(), new RegistryCodec(), null, false);

        assertTrue(transport.renew("GATEWAY", "gateway-1"));

        assertEquals(1, server.requests().size());
    }

    // ---------------------------------------------------------------------------------------------------------
    // Writes
    // ---------------------------------------------------------------------------------------------------------

    @Test
    void givenAnInstance_whenRegistered_thenTheFullJsonIsPostedToItsApplicationPath() throws Exception {
        var server = server().respond(204);
        var codec = new RegistryCodec();
        var transport = transport(server.url(), codec, null, true);

        transport.register(instance("GATEWAY", "gateway-1"));

        var request = server.only();
        assertEquals("POST", request.method());
        assertEquals("/eureka/apps/GATEWAY", request.path());
        assertTrue(request.headers().getFirst("Content-Type").startsWith("application/json"));
        assertEquals("application/json", request.headers().getFirst("Accept"));

        var decoded = codec.decodeInstance(request.body());
        assertEquals("gateway-1", decoded.instanceId());
        assertEquals("GATEWAY", decoded.appName());
        assertEquals(10010, decoded.securePort().port());
    }

    @Test
    void givenTheRegistryRejectsARegistration_whenRegistered_thenTheFailureNamesUrlStatusAndPath() throws Exception {
        var server = server().respond(500, "{\"error\":\"boom\"}");
        var transport = transport(server.url(), new RegistryCodec(), null, true);

        var failure = assertThrows(RegistryTransportException.class,
            () -> transport.register(instance("GATEWAY", "gateway-1")));

        assertTrue(failure.getMessage().contains(server.url()), failure.getMessage());
        assertTrue(failure.getMessage().contains("500"), failure.getMessage());
        assertTrue(failure.getMessage().contains("apps/GATEWAY"), failure.getMessage());
        assertNull(failure.getCause());
    }

    @Test
    void givenTheRegistryDoesNotKnowTheInstance_whenRenewed_thenItReportsFalse() throws Exception {
        var server = server().respond(404);
        var transport = transport(server.url(), new RegistryCodec(), null, true);

        assertFalse(transport.renew("GATEWAY", "gateway-1"));

        assertEquals("PUT", server.only().method());
        assertEquals("/eureka/apps/GATEWAY/gateway-1", server.only().path());
    }

    @Test
    void givenTheInstanceIsRegistered_whenCancelled_thenBoth204And404AreAccepted() throws Exception {
        var server = server().respond(204);
        var transport = transport(server.url(), new RegistryCodec(), null, true);

        transport.cancel("GATEWAY", "gateway-1");

        assertEquals("DELETE", server.only().method());
        assertEquals("/eureka/apps/GATEWAY/gateway-1", server.only().path());

        server.respond(404);
        assertDoesNotThrow(() -> transport.cancel("GATEWAY", "gateway-1"));
        assertEquals(2, server.requests().size());
    }

    // ---------------------------------------------------------------------------------------------------------
    // Reads
    // ---------------------------------------------------------------------------------------------------------

    @Test
    void givenApplicationsInTheRegistry_whenFetched_thenTheJsonIsDecoded() throws Exception {
        var codec = new RegistryCodec();
        var apps = new Applications(List.of(new Application("GATEWAY", List.of(instance("GATEWAY", "gateway-1")))),
            7L, "hash");
        var server = server().respond(200, codec.encode(apps, WireFormat.JSON_FULL));
        var transport = transport(server.url(), codec, null, true);

        var fetched = transport.fetchApplications();

        assertEquals(1, fetched.applications().size());
        assertEquals("gateway-1", fetched.applications().get(0).instances().get(0).instanceId());
        var request = server.only();
        assertEquals("GET", request.method());
        assertEquals("/eureka/apps", request.path());
        assertEquals("application/json", request.headers().getFirst("Accept"));
    }

    @Test
    void givenAChangedRegistry_whenTheDeltaIsFetched_thenAppsDeltaIsRequested() throws Exception {
        var codec = new RegistryCodec();
        var apps = new Applications(List.of(new Application("APICATALOG", List.of(instance("APICATALOG", "catalog-1")))),
            8L, "hash");
        var server = server().respond(200, codec.encode(apps, WireFormat.JSON_FULL));
        var transport = transport(server.url(), codec, null, true);

        var delta = transport.fetchDelta();

        assertEquals("catalog-1", delta.applications().get(0).instances().get(0).instanceId());
        assertEquals("/eureka/apps/delta", server.only().path());
        assertEquals("application/json", server.only().headers().getFirst("Accept"));
    }

    @Test
    void givenTheUrlEndsWithASlash_whenFetching_thenThePathIsNotDoubled() throws Exception {
        var codec = new RegistryCodec();
        var server = server().respond(200, codec.encode(new Applications(List.of(), 1L, ""), WireFormat.JSON_FULL));
        var transport = transport(server.url() + "/", codec, null, true);

        transport.fetchApplications();

        assertEquals("/eureka/apps", server.only().path());
    }

    @Test
    void givenAResponseWithoutABody_whenFetching_thenAnEmptyRegistryIsReturnedWithoutNpe() throws Exception {
        var server = server().respond(200);
        var transport = transport(server.url(), new RegistryCodec(), null, true);

        var fetched = transport.fetchApplications();

        assertTrue(fetched.applications().isEmpty());
    }

    // ---------------------------------------------------------------------------------------------------------
    // Failover
    // ---------------------------------------------------------------------------------------------------------

    @Test
    void givenTheFirstUrlFails_whenTheSecondSucceeds_thenTheNextCallStartsAtTheSecond() throws Exception {
        var codec = new RegistryCodec();
        var apps = new Applications(List.of(new Application("GATEWAY", List.of(instance("GATEWAY", "gateway-1")))),
            1L, "hash");
        // 500 rather than 503: the client's own retry strategy retries an idempotent GET on 503 once, which
        // would make the request count on the failing URL depend on the retry policy rather than the failover.
        var failing = server().respond(500, "boom");
        var healthy = server().respond(200, codec.encode(apps, WireFormat.JSON_FULL));
        var transport = track(new HttpRegistryTransport(List.of(failing.url(), healthy.url()), sslContext(), codec,
            true, TIMEOUT_MS, TIMEOUT_MS, null));

        assertEquals(1, transport.fetchApplications().applications().size());
        assertEquals(1, failing.requests().size());
        assertEquals(1, healthy.requests().size());

        assertEquals(1, transport.fetchApplications().applications().size());
        assertEquals(1, failing.requests().size(), "the next call must start at the URL that answered");
        assertEquals(2, healthy.requests().size());
    }

    @Test
    void givenEveryUrlFails_whenFetching_thenTheLastFailureNamesTheUrlTheStatusAndThePath() throws Exception {
        var first = server().respond(503);
        var second = server().respond(500, "boom");
        var transport = track(new HttpRegistryTransport(List.of(first.url(), second.url()), sslContext(),
            new RegistryCodec(), true, TIMEOUT_MS, TIMEOUT_MS, null));

        var failure = assertThrows(RegistryTransportException.class, transport::fetchApplications);

        assertEquals("Discovery Service at " + second.url() + " answered 500 for apps", failure.getMessage());
        assertNull(failure.getCause());
    }

    @Test
    void givenTheServiceIsNotListening_whenFetching_thenTheIoExceptionIsCarriedAsTheCause() throws Exception {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            closedPort = socket.getLocalPort();
        }
        String base = "http://127.0.0.1:" + closedPort + "/eureka";
        var transport = track(new HttpRegistryTransport(List.of(base), sslContext(), new RegistryCodec(),
            true, TIMEOUT_MS, TIMEOUT_MS, null));

        var failure = assertThrows(RegistryTransportException.class, transport::fetchApplications);

        assertTrue(failure.getMessage().startsWith("Discovery Service at " + base + " is unreachable: "),
            failure.getMessage());
        assertThat(failure.getCause()).isInstanceOf(IOException.class);
    }

    @Test
    void givenAnUnusableUrl_whenFetching_thenTheFailureIsReportedAsUnreachable() {
        var transport = track(new HttpRegistryTransport(List.of("::not-a-url"), sslContext(), new RegistryCodec(),
            true, TIMEOUT_MS, TIMEOUT_MS, null));

        var failure = assertThrows(RegistryTransportException.class, transport::fetchApplications);

        assertTrue(failure.getMessage().startsWith("Discovery Service at ::not-a-url is unreachable: "),
            failure.getMessage());
        assertThat(failure.getCause()).isInstanceOf(IllegalArgumentException.class);
    }

    // ---------------------------------------------------------------------------------------------------------
    // Harness
    // ---------------------------------------------------------------------------------------------------------

    private record RecordedRequest(String method, String path, String query, Headers headers, String body) {
    }

    private static final class StubServer implements AutoCloseable {

        private final HttpServer server;
        private final List<RecordedRequest> requests = new CopyOnWriteArrayList<>();
        private volatile int status = 204;
        private volatile String body;

        StubServer() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                String received = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                requests.add(new RecordedRequest(exchange.getRequestMethod(),
                    exchange.getRequestURI().getRawPath(), exchange.getRequestURI().getRawQuery(),
                    exchange.getRequestHeaders(), received));

                byte[] response = body == null ? null : body.getBytes(StandardCharsets.UTF_8);
                if (response == null) {
                    exchange.sendResponseHeaders(status, -1);
                } else {
                    exchange.sendResponseHeaders(status, response.length);
                    exchange.getResponseBody().write(response);
                }
                exchange.close();
            });
            server.start();
        }

        StubServer respond(int newStatus, String newBody) {
            this.status = newStatus;
            this.body = newBody;
            return this;
        }

        StubServer respond(int newStatus) {
            this.status = newStatus;
            this.body = null;
            return this;
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort() + "/eureka";
        }

        List<RecordedRequest> requests() {
            return requests;
        }

        RecordedRequest only() {
            assertEquals(1, requests.size(), "expected exactly one request, saw " + requests.size());
            return requests.get(0);
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }

    private StubServer server() throws IOException {
        return track(new StubServer());
    }

    private HttpRegistryTransport transport(String url, RegistryCodec codec,
        HttpRegistryTransport.Credentials credentials, boolean strictHostnameVerification) {
        return track(new HttpRegistryTransport(List.of(url), sslContext(), codec, strictHostnameVerification,
            TIMEOUT_MS, TIMEOUT_MS, credentials));
    }

    private <T extends AutoCloseable> T track(T resource) {
        resources.add(resource);
        return resource;
    }

    private static SSLContext sslContext() {
        try {
            return SSLContext.getDefault();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String base64(String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static ServiceInstance instance(String appName, String instanceId) {
        return ServiceInstance.builder()
            .instanceId(instanceId)
            .appName(appName)
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .securePort(10010, true)
            .vipAddress(appName)
            .status(InstanceStatus.UP)
            .lease(Lease.renewable(30, 90, NOW))
            .build();
    }

}
