/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.acceptance;

import lombok.Getter;
import lombok.Setter;
import org.apache.commons.lang3.ArrayUtils;
import org.apache.commons.lang3.RandomUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.http.ssl.SSLContextBuilder;
import org.apache.http.ssl.TrustStrategy;
import org.java_websocket.client.WebSocketClient;
import org.java_websocket.enums.Opcode;
import org.java_websocket.framing.TextFrame;
import org.java_websocket.handshake.ServerHandshake;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.NestedTestConfiguration;
import org.springframework.test.context.NestedTestConfiguration.EnclosingConfiguration;
import org.springframework.util.ResourceUtils;
import org.zowe.apiml.gateway.MockService;
import org.zowe.apiml.gateway.MockService.Scope;

import javax.net.ssl.SSLContext;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * End-to-end WebSocket routing through the Gateway. The Gateway accepts the client's {@code wss} connection, opens
 * its own WebSocket session against the routed service and relays messages in both directions.
 * <p>
 * Modulith counterpart of {@code org.zowe.apiml.gateway.acceptance.WebSocketTest}, split into the two states of
 * {@code apiml.security.ssl.nonStrictVerifySslCertificatesOfServices}:
 * <ul>
 *     <li>{@link OnNonStrictHostname} - the service presents a certificate issued for another hostname and the
 *     Gateway connects anyway; a single text message is relayed.</li>
 *     <li>{@link OnStrictHostname} - the default; a certificate whose hostname does not match the service is
 *     rejected and the client sees the failed session. Plain text, fragmented text and a framed binary message over
 *     the Tyrus endpoint (which answers with 8 KB chunks) are relayed.</li>
 * </ul>
 * The {@code WebSocketTest} profile configuration class of the standalone Gateway test is not ported; the modulith
 * context is already separate per {@link TestPropertySource}.
 */
@NestedTestConfiguration(EnclosingConfiguration.OVERRIDE)
class WebSocketTest {

    private static final String MAX_FRAME_PAYLOAD_LENGTH =
        "spring.cloud.gateway.server.webflux.httpclient.websocket.max-frame-payload-length";

    abstract static class WebSocketAcceptanceTest extends AcceptanceTestWithMockServices {

        @Value("${server.ssl.keyStore}")
        private String keyStorePath;

        @Value("${server.ssl.keyStorePassword}")
        private char[] keyStorePassword;

        @Value("${server.ssl.keyPassword}")
        private char[] keyPassword;

        /**
         * Identity of the API ML server; also trusts any certificate, so the client does not care which certificate
         * the Gateway or the mock service present.
         */
        protected SSLContext apimlSSLContext;

        /**
         * A certificate issued for another hostname, used by the mock services to exercise the hostname check of
         * the Gateway's WebSocket client.
         */
        protected SSLContext apimlNonStrictSSLContext;

        @BeforeAll
        void initSslContexts() throws Exception {
            TrustStrategy trustStrategy = (X509Certificate[] chain, String authType) -> true;

            apimlSSLContext = SSLContextBuilder.create()
                .loadKeyMaterial(ResourceUtils.getFile(keyStorePath), keyStorePassword, keyPassword)
                .loadTrustMaterial(null, trustStrategy).build();

            apimlNonStrictSSLContext = SSLContextBuilder.create()
                .loadKeyMaterial(ResourceUtils.getFile("../keystore/negative/hostname-mismatch.keystore.p12"), keyStorePassword, keyPassword)
                .loadTrustMaterial(null, trustStrategy).build();
        }

    }

    @Nested
    @AcceptanceTest
    @TestPropertySource(properties = {
        MAX_FRAME_PAYLOAD_LENGTH + "=3145728", // bytes
        "apiml.security.ssl.nonStrictVerifySslCertificatesOfServices=true"
    })
    class OnNonStrictHostname extends WebSocketAcceptanceTest {

        private WebSocketTestClient webSocketClient;

        @BeforeAll
        void setUp() {
            mockServiceWs("websocketservice")
                .scope(Scope.CLASS)
                .sslContext(apimlNonStrictSSLContext)
                .assertion(WebSocketTest::assertNonEmptyMessage)
                .start();
        }

        @BeforeEach
        void before() throws URISyntaxException {
            webSocketClient = new WebSocketTestClient(new URI("wss://localhost:" + port + "/websocketservice/ws/v1"));
            webSocketClient.setSocketFactory(apimlSSLContext.getSocketFactory());
            webSocketClient.messages.clear();
        }

        @AfterEach
        void tearDown() throws InterruptedException {
            if (webSocketClient.isOpen() && !webSocketClient.isClosed() && !webSocketClient.isClosing()) {
                webSocketClient.closeBlocking();
            }
        }

        @Test
        void whenConnectingToWrongCert_thenSucceed() throws InterruptedException {
            var reasonOnClose = new AtomicReference<String>();
            webSocketClient.setOnClose((status, reason) -> reasonOnClose.set(reason));

            var connected = webSocketClient.connectBlocking();
            assertTrue(connected);

            var frame = new TextFrame();
            frame.setPayload(ByteBuffer.wrap("null".getBytes()));
            webSocketClient.sendFrame(frame);

            await()
                .atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> {
                    var messages = webSocketClient.getMessages();
                    assertEquals(1, messages.size());
                    assertEquals("ACK:null", messages.get(0));
                });

            // The Gateway's WebSocket client did not refuse the certificate whose hostname matches no name
            var reason = reasonOnClose.get();
            assertTrue(reason == null || !reason.contains("No name matching localhost found"), "reason was: " + reason);
        }

    }

    @Nested
    @AcceptanceTest
    @TestPropertySource(properties = {
        MAX_FRAME_PAYLOAD_LENGTH + "=3145728" // bytes
    })
    class OnStrictHostname extends WebSocketAcceptanceTest {

        private WebSocketTestClient webSocketClient;
        private WebSocketTestClient webSocketClientTyrus;
        private WebSocketTestClient webSocketClientStrict;

        private MockService serviceStrictness;

        @BeforeAll
        void setUp() {
            var service1 = mockServiceWs("websocketservice")
                .assertion(WebSocketTest::assertNonEmptyMessage)
                .scope(Scope.CLASS)
                .start();

            var service2 = mockServiceWsTyrus("tyrusws") // To test response with frames
                .scope(Scope.CLASS)
                .start();

            serviceStrictness = mockServiceWs("websocketservicessl")
                .sslContext(apimlNonStrictSSLContext) // To verify the non strict hostname restriction works
                .scope(Scope.CLASS)
                .assertion(WebSocketTest::assertNonEmptyMessage)
                .start();

            assertEquals(MockService.Status.STARTED, service1.getStatus());
            assertEquals(MockService.Status.STARTED, service2.getStatus());
            assertEquals(MockService.Status.STARTED, serviceStrictness.getStatus());
        }

        @BeforeEach
        void before() throws URISyntaxException {
            webSocketClient = new WebSocketTestClient(new URI("wss://localhost:" + port + "/websocketservice/ws/v1"));
            webSocketClient.setSocketFactory(apimlSSLContext.getSocketFactory());
            webSocketClient.messages.clear();

            webSocketClientTyrus = new WebSocketTestClient(new URI("wss://localhost:" + port + "/tyrusws/ws/v1/echo"));
            webSocketClientTyrus.setSocketFactory(apimlSSLContext.getSocketFactory());
            webSocketClientTyrus.messages.clear();

            webSocketClientStrict = new WebSocketTestClient(new URI("wss://localhost:" + port + "/websocketservicessl/ws/v1"));
            webSocketClientStrict.setSocketFactory(apimlSSLContext.getSocketFactory());
            webSocketClientStrict.messages.clear();
        }

        @AfterEach
        void tearDown() throws InterruptedException {
            closeQuietly(webSocketClient);
            closeQuietly(webSocketClientTyrus);
            closeQuietly(webSocketClientStrict);
        }

        private void closeQuietly(WebSocketTestClient client) throws InterruptedException {
            if (client.isOpen() && !client.isClosed() && !client.isClosing()) {
                client.closeBlocking();
            }
        }

        @Test
        void givenWsConnection_withSingleMessage_thenSuccess() throws InterruptedException {
            var connected = webSocketClient.connectBlocking();

            assertTrue(connected);

            var frame = new TextFrame();
            frame.setPayload(ByteBuffer.wrap("null".getBytes()));
            webSocketClient.sendFrame(frame);

            await()
                .atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> {
                    var messages = webSocketClient.getMessages();
                    assertEquals(1, messages.size());
                    assertEquals("ACK:null", messages.get(0));
                });
        }

        @Test
        void whenConnectToServerWithWrongCert_thenReject() throws InterruptedException {
            webSocketClientStrict.connectBlocking();
            var statusOnClose = new AtomicReference<Integer>();
            var reasonOnClose = new AtomicReference<String>();

            webSocketClientStrict.setOnClose((status, reason) -> {
                statusOnClose.set(status);
                reasonOnClose.set(reason);
            });

            await()
                .atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> {
                    assertEquals(1011, statusOnClose.get());
                    assertNotNull(reasonOnClose.get());
                    // The Gateway's WebSocket client refused the hostname mismatch and reports the target it tried
                    assertTrue(reasonOnClose.get().contains(
                        "HTTP request to initiate the WebSocket connection to [wss://localhost:" + serviceStrictness.getPort()
                            + "/websocketservicessl/ws] failed"), "reason was: " + reasonOnClose.get());
                });
        }

        @Test
        void givenWsConnection_withFramedMessage_thenSuccess() throws InterruptedException {
            var connected = webSocketClient.connectBlocking();

            assertTrue(connected);

            webSocketClient.sendFragmentedFrame(Opcode.TEXT, ByteBuffer.wrap("AB".getBytes()), false);
            webSocketClient.sendFragmentedFrame(Opcode.TEXT, ByteBuffer.wrap("CD".getBytes()), true);

            await()
                .atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> {
                    var messages = webSocketClient.getMessages();
                    assertEquals(1, messages.size());
                    assertEquals("ACK:ABCD", messages.get(0));
                });
        }

        @Test
        void whenTyrusBinaryFrameResponse_thenSucceed() throws InterruptedException {
            var connected = webSocketClientTyrus.connectBlocking();
            assertTrue(connected);

            var data = RandomUtils.insecure().randomBytes(21_504);
            var frame1 = ByteBuffer.wrap(ArrayUtils.subarray(data, 0, 8192));
            var frame2 = ByteBuffer.wrap(ArrayUtils.subarray(data, 8192, 16384));
            var frame3 = ByteBuffer.wrap(ArrayUtils.subarray(data, 16384, 21504));

            webSocketClientTyrus.sendFragmentedFrame(Opcode.BINARY, frame1, false);
            webSocketClientTyrus.sendFragmentedFrame(Opcode.BINARY, frame2, false);
            webSocketClientTyrus.sendFragmentedFrame(Opcode.BINARY, frame3, true);

            await()
                .atMost(Duration.ofSeconds(40))
                .untilAsserted(() -> {
                    var response = webSocketClientTyrus.getBuffer();
                    assertNotNull(response);
                    assertTrue(response.remaining() > 0);
                    assertTrue(response.capacity() == 21_504, "capacity was " + response.capacity());
                });
        }

    }

    private static void assertNonEmptyMessage(Object message) {
        if (message instanceof String s) {
            assertTrue(StringUtils.isNotBlank(s));
        } else if (message instanceof ByteBuffer b) {
            assertTrue(b.remaining() > 0);
        }
    }

    private static class WebSocketTestClient extends WebSocketClient {

        @Getter
        private List<String> messages = new ArrayList<>();

        @Getter
        private ByteBuffer buffer;

        @Setter
        private BiConsumer<Integer, String> onClose;

        @Getter
        private final AtomicReference<Exception> error = new AtomicReference<>();

        public WebSocketTestClient(URI serverUri) {
            super(serverUri);
        }

        @Override
        public void onOpen(ServerHandshake handshakedata) {
            messages.clear();
        }

        @Override
        public void onMessage(String message) {
            messages.add(message);
        }

        @Override
        public void onMessage(ByteBuffer bytes) {
            buffer = bytes;
        }

        @Override
        public void onClose(int code, String reason, boolean remote) {
            if (onClose != null) {
                onClose.accept(code, reason);
            }
        }

        /**
         * Must not throw: this runs on the client's read/write thread, and
         * {@link org.java_websocket.WebSocketImpl#closeConnection} only catches {@link RuntimeException}.
         * An {@link AssertionError} escaping from here kills that thread before it counts down the
         * connect/close latches, leaving the untimed connectBlocking()/closeBlocking() waiting forever.
         * Record the error instead and let the test assert on it.
         */
        @Override
        public void onError(Exception ex) {
            error.compareAndSet(null, ex);
        }

        /**
         * Reports an error captured by {@link #onError(Exception)} on the calling (test) thread, so tests do not
         * have to check for it explicitly. Note this only runs when the caller actually closes the client - a
         * client that never opened is skipped by the {@code isOpen()} guard in {@code tearDown()}.
         */
        @Override
        public void closeBlocking() throws InterruptedException {
            super.closeBlocking();
            var ex = error.get();
            if (ex != null) {
                fail("WebSocket client reported an error", ex);
            }
        }

    }

}
