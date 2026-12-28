/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.discovery.registry;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.registry.codec.RegistryCodec;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.ServiceInstance;
import org.zowe.apiml.registry.replication.ReplicationBatch;
import org.zowe.apiml.registry.replication.ReplicationItem;
import org.zowe.apiml.registry.replication.ReplicationResponse;
import org.zowe.apiml.registry.replication.ReplicationTransport.ReplicationTransportException;

import javax.net.ssl.SSLContext;

import java.io.IOException;
import java.io.UncheckedIOException;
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
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Drives {@link HttpReplicationTransport} against a real HTTP peer so the test sees what the peer sees: the path,
 * the replication marker header, the credentials, and how an empty, malformed or failing answer is turned into a
 * verdict per batch item.
 */
class HttpReplicationTransportTest {

    private static final int TIMEOUT_MS = 2_000;
    private static final long NOW = 1_700_000_000_000L;

    private final List<AutoCloseable> resources = new ArrayList<>();

    @AfterEach
    void tearDown() throws Exception {
        for (AutoCloseable resource : resources) {
            resource.close();
        }
    }

    @Test
    void givenPlainHttpAllowed_whenSending_thenTheBatchIsPostedWithReplicationAndAuthHeaders() throws Exception {
        var codec = new RegistryCodec();
        var peer = peer().respond(200,
            codec.encode(new ReplicationResponse(List.of(new ReplicationResponse.Item(200, null)))));
        var transport = transport(codec, true, true, "eureka", "password");
        var batch = new ReplicationBatch(List.of(ReplicationItem.register(instance("GATEWAY", "gateway-1"))));

        var response = transport.send(peer.url(), batch);

        assertEquals(1, response.items().size());
        assertEquals(200, response.items().get(0).statusCode());
        var request = peer.only();
        assertEquals("POST", request.method());
        assertEquals("/eureka/peerreplication/batch/", request.path());
        assertEquals("true", request.headers().getFirst("x-netflix-discovery-replication"));
        assertEquals("Basic " + base64("eureka:password"), request.headers().getFirst("Authorization"));
        assertTrue(request.headers().getFirst("Content-Type").startsWith("application/json"));
        var decoded = codec.decodeReplicationBatch(request.body());
        assertEquals(1, decoded.size());
        assertEquals("GATEWAY", decoded.items().get(0).appName());
    }

    @Test
    void givenATrailingSlashOnThePeerUrl_whenSending_thenThePathIsNotDoubled() throws Exception {
        var peer = peer().respond(200);
        var transport = transport(new RegistryCodec(), true, true, "eureka", "password");
        var batch = new ReplicationBatch(List.of(ReplicationItem.heartbeat(instance("GATEWAY", "gateway-1"))));

        transport.send(peer.url() + "/", batch);

        assertEquals("/eureka/peerreplication/batch/", peer.only().path());
    }

    @Test
    void givenNoConfiguredUserid_whenSending_thenNoAuthorizationHeaderIsSent() throws Exception {
        var peer = peer().respond(200);
        var transport = transport(new RegistryCodec(), true, true, null, null);
        var batch = new ReplicationBatch(List.of(ReplicationItem.heartbeat(instance("GATEWAY", "gateway-1"))));

        transport.send(peer.url(), batch);

        assertNull(peer.only().headers().getFirst("Authorization"));
    }

    @Test
    void givenAUseridWithoutAPassword_whenTheAuthorizationIsComputed_thenThePasswordIsEmpty() {
        assertEquals("Basic " + base64("eureka:"), HttpReplicationTransport.basicAuthorization("eureka", null));
    }

    @Test
    void givenAnEmptyResponseBody_whenThePeerAnswers200_thenEveryItemIsAccepted() throws Exception {
        var peer = peer().respond(200);
        var transport = transport(new RegistryCodec(), true, true, "eureka", "password");
        var batch = new ReplicationBatch(List.of(
            ReplicationItem.register(instance("GATEWAY", "gateway-1")),
            ReplicationItem.heartbeat(instance("APICATALOG", "catalog-1"))));

        var response = transport.send(peer.url(), batch);

        assertEquals(2, response.items().size());
        for (ReplicationResponse.Item item : response.items()) {
            assertEquals(200, item.statusCode());
            assertNull(item.responseEntity());
            assertTrue(item.success());
        }
    }

    @Test
    void givenABlankResponseBody_whenThePeerAnswers200_thenEveryItemIsAccepted() throws Exception {
        var peer = peer().respond(200, " \n");
        var transport = transport(new RegistryCodec(), true, true, "eureka", "password");
        var batch = new ReplicationBatch(List.of(ReplicationItem.heartbeat(instance("GATEWAY", "gateway-1"))));

        var response = transport.send(peer.url(), batch);

        assertEquals(1, response.items().size());
        assertEquals(200, response.items().get(0).statusCode());
        assertTrue(response.items().get(0).success());
    }

    @Test
    void givenANon2xxFromThePeer_whenSending_thenTheFailureNamesTheStatusAndTheUrl() throws Exception {
        var peer = peer().respond(503, "unavailable");
        var transport = transport(new RegistryCodec(), true, true, "eureka", "password");
        var batch = new ReplicationBatch(List.of(ReplicationItem.heartbeat(instance("GATEWAY", "gateway-1"))));

        var failure = assertThrows(ReplicationTransportException.class, () -> transport.send(peer.url(), batch));

        assertEquals("Replication to " + peer.url() + " failed", failure.getMessage());
        assertThat(failure.getCause()).isInstanceOf(IOException.class);
        assertTrue(failure.getCause().getMessage().contains(peer.url()), failure.getCause().getMessage());
        assertTrue(failure.getCause().getMessage().contains("answered 503"), failure.getCause().getMessage());
    }

    @Test
    void givenAMalformedResponseBody_whenThePeerAnswers200_thenTheCodecFailurePropagates() throws Exception {
        var peer = peer().respond(200, "{not json");
        var transport = transport(new RegistryCodec(), true, true, "eureka", "password");
        var batch = new ReplicationBatch(List.of(ReplicationItem.heartbeat(instance("GATEWAY", "gateway-1"))));

        String url = peer.url();
        var failure = assertThrows(UncheckedIOException.class, () -> transport.send(url, batch));

        assertEquals("Malformed registry payload", failure.getMessage());
        assertThat(failure.getCause()).isInstanceOf(IOException.class);
    }

    @Test
    void givenThePeerIsNotListening_whenSending_thenTheIoExceptionIsCarried() throws Exception {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            closedPort = socket.getLocalPort();
        }
        String url = "http://127.0.0.1:" + closedPort + "/eureka";
        var transport = transport(new RegistryCodec(), true, true, null, null);
        var batch = new ReplicationBatch(List.of(ReplicationItem.heartbeat(instance("GATEWAY", "gateway-1"))));

        var failure = assertThrows(ReplicationTransportException.class, () -> transport.send(url, batch));

        assertEquals("Replication to " + url + " failed", failure.getMessage());
        assertThat(failure.getCause()).isInstanceOf(IOException.class);
    }

    @Test
    void givenAnHttpsPeerUrlAndNoAttls_whenSending_thenTheRequestIsAttemptedRatherThanRefused() throws Exception {
        var peer = peer();
        String url = "https://127.0.0.1:" + peer.port() + "/eureka";
        var transport = transport(new RegistryCodec(), true, false, "eureka", "password");
        var batch = new ReplicationBatch(List.of(ReplicationItem.heartbeat(instance("GATEWAY", "gateway-1"))));

        var failure = assertThrows(ReplicationTransportException.class, () -> transport.send(url, batch));

        assertFalse(failure.getMessage().contains("plain HTTP"));
        assertTrue(failure.getMessage().startsWith("Replication to " + url + " failed"), failure.getMessage());
        assertThat(failure.getCause()).isInstanceOf(IOException.class);
    }

    @Test
    void givenNonStrictHostnameVerification_whenSending_thenThePeerIsStillReached() throws Exception {
        var peer = peer().respond(200);
        var transport = transport(new RegistryCodec(), false, true, "eureka", "password");
        var batch = new ReplicationBatch(List.of(ReplicationItem.heartbeat(instance("GATEWAY", "gateway-1"))));

        var response = transport.send(peer.url(), batch);

        assertEquals(1, response.items().size());
        assertTrue(response.items().get(0).success());
    }

    // ---------------------------------------------------------------------------------------------------------
    // Harness
    // ---------------------------------------------------------------------------------------------------------

    private record RecordedRequest(String method, String path, Headers headers, String body) {
    }

    private static final class StubPeer implements AutoCloseable {

        private final HttpServer server;
        private final List<RecordedRequest> requests = new CopyOnWriteArrayList<>();
        private volatile int status = 200;
        private volatile String body;

        StubPeer() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                String received = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                requests.add(new RecordedRequest(exchange.getRequestMethod(),
                    exchange.getRequestURI().getRawPath(), exchange.getRequestHeaders(), received));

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

        StubPeer respond(int newStatus, String newBody) {
            this.status = newStatus;
            this.body = newBody;
            return this;
        }

        StubPeer respond(int newStatus) {
            this.status = newStatus;
            this.body = null;
            return this;
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort() + "/eureka";
        }

        int port() {
            return server.getAddress().getPort();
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

    private StubPeer peer() throws IOException {
        return track(new StubPeer());
    }

    private HttpReplicationTransport transport(RegistryCodec codec, boolean strictHostnameVerification,
        boolean allowPlainHttp, String userid, String password) throws NoSuchAlgorithmException {
        return track(new HttpReplicationTransport(SSLContext.getDefault(), codec, strictHostnameVerification,
            allowPlainHttp, new HttpReplicationTransport.ConnectionSettings(TIMEOUT_MS, TIMEOUT_MS, 2),
            userid, password));
    }

    private <T extends AutoCloseable> T track(T resource) {
        resources.add(resource);
        return resource;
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
