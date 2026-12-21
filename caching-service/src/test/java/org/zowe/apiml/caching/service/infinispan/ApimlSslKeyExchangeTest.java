/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.caching.service.infinispan;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.core.Appender;
import com.sun.net.httpserver.HttpServer;
import org.jgroups.Event;
import org.jgroups.stack.IpAddress;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;

import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import java.net.BindException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class ApimlSslKeyExchangeTest {

    private static final String[] acceptedInvalidAddressMessages = {
        /* Windows */"Cannot assign requested address: connect",
        /* Linux (Github Actions */ "Connection refused",
        /* MacOS */ "Can't assign requested address"
    };

    private static final IpAddress INVALID_ADDRESS = new IpAddress();

    private static final String KEYSTORE_FILE = "../keystore/service/service.keystore.p12";
    private static final String TRUSTSTORE_FILE = "../keystore/service/service.truststore.p12";
    private static final String KEYRING = TestKeyringUrlStreamHandlerProvider.PROTOCOL + "://ZWESVUSR/";

    @Mock
    private Appender<ILoggingEvent> mockedAppender;

    @Captor
    private ArgumentCaptor<LoggingEvent> loggingEventCaptor;

    private ApimlSslKeyExchange apimlSslKeyExchange;

    private Logger logger;

    @BeforeEach
    void setUp() throws Exception {
        logger = (Logger) LoggerFactory.getLogger(ApimlSslKeyExchange.class);
        logger.getLoggerContext().resetTurboFilterList(); // Turbo filters remove duplicities
        logger.addAppender(mockedAppender);
        logger.setLevel(Level.ERROR);

        apimlSslKeyExchange = createApimlSslKeyExchange();
    }

    private ApimlSslKeyExchange createApimlSslKeyExchange() throws Exception {
        return createApimlSslKeyExchange(KEYSTORE_FILE, TRUSTSTORE_FILE);
    }

    /**
     * Creates a key exchange with the stores configured but not initialized (nothing loaded yet).
     */
    private static ApimlSslKeyExchange newKeyExchange(String keystore, String truststore) {
        var instance = new ApimlSslKeyExchange();
        instance.setKeystoreName(keystore);
        instance.setKeystorePassword("password");
        instance.setKeystoreType("PKCS12");
        instance.setTruststoreName(truststore);
        instance.setTruststorePassword("password");
        instance.setTruststoreType("PKCS12");
        return instance;
    }

    private ApimlSslKeyExchange createApimlSslKeyExchange(String keystore, String truststore) throws Exception {
        var instance = new ApimlSslKeyExchange() {
            @Override
            public Object down(Event evt) {
                return evt.getArg();
            }
        };

        instance.setPortRange(0);
        instance.setKeystoreName(keystore);
        instance.setKeystorePassword("password");
        instance.setKeystoreType("PKCS12");
        instance.setTruststoreName(truststore);
        instance.setTruststorePassword("password");
        instance.setTruststoreType("PKCS12");

        instance.setDownProtocol(instance);

        instance.init();

        return instance;
    }

    private String getLogMessage() {
        verify(mockedAppender, atLeast(1)).doAppend(loggingEventCaptor.capture());
        var logMessages = loggingEventCaptor.getAllValues();
        assertEquals(1, logMessages.size());
        return logMessages.get(0).getFormattedMessage();
    }


    @Test
    void givenOccupiedPort_whenBecomeKeyserver_thenLogTheError() throws Exception {
        HttpServer occupiedPort = HttpServer.create(new InetSocketAddress(apimlSslKeyExchange.getPort()), 0);
        try {
            occupiedPort.start();

            var e = assertThrows(IllegalStateException.class, apimlSslKeyExchange::createServerSocket);
            assertNotNull(e.getCause());
            assertTrue(e.getCause().getMessage().contains("Address already in use"), "Unexpected cause message: " + e.getCause().getMessage());

            String logMessage = getLogMessage();
            assertTrue(logMessage.contains("Cannot create server socket: "), "Unexpected message: " + logMessage);
            assertTrue(logMessage.contains("Address already in use"), "Unexpected message: " + logMessage);
            assertTrue(logMessage.contains("BindException"), "Unexpected message: " + logMessage);
        } finally {
            occupiedPort.stop(0);
        }
    }

    private boolean containsAny(String message, String...expected) {
        for (String s : expected) {
            if (message.contains(s)) {
                return true;
            }
        }
        return false;
    }

    @Test
    void givenInvalidTarget_whenCreateSocketTo_thenLogTheError() {
        var e = assertThrows(IllegalStateException.class, () -> apimlSslKeyExchange.createSocketTo(INVALID_ADDRESS));

        assertNotNull(e.getCause());
        assertTrue(e.getCause() instanceof ConnectException || e.getCause() instanceof BindException, "Unexpected exception: " + e.getCause().getClass());
        assertTrue(containsAny(e.getCause().getMessage(), acceptedInvalidAddressMessages), "Unexpected cause message: " + e.getCause().getMessage());

        String logMessage = getLogMessage();
        assertTrue(logMessage.contains("Cannot create socket to remote address"), "Unexpected message: " + logMessage);
        assertTrue(containsAny(logMessage, acceptedInvalidAddressMessages), "Unexpected message: " + logMessage);
        assertTrue(containsAny(logMessage, "BindException:","ConnectException:", "java.net.NoRouteToHostException"), "Unexpected message: " + logMessage);
    }

    @Test
    void givenInvalidTargetWithSslFactory_whenCreateSocketTo_thenLogTheError() {
        var sslSocketFactory = apimlSslKeyExchange.getClientSSLContext().getSocketFactory();
        var e = assertThrows(IllegalStateException.class, () -> apimlSslKeyExchange.createSocketTo(INVALID_ADDRESS, sslSocketFactory));

        assertNotNull(e.getCause());
        assertTrue(e.getCause() instanceof ConnectException || e.getCause() instanceof BindException, "Unexpected exception: " + e.getCause().getClass());
        assertTrue(containsAny(e.getCause().getMessage(), acceptedInvalidAddressMessages), "Unexpected message: " + e.getCause().getMessage());

        String logMessage = getLogMessage();
        assertTrue(logMessage.contains("Cannot create socket to remote address"), "Unexpected message: " + logMessage);
        assertTrue(containsAny(logMessage, acceptedInvalidAddressMessages), "Unexpected message: " + logMessage);
        assertTrue(containsAny(logMessage, "BindException:", "ConnectException:", "java.net.NoRouteToHostException"), "Unexpected message: " + logMessage);
    }

    @Test
    void givenFileAndNoTruststore_whenLoadKeyrings_thenLeaveLoadingToJGroups() throws Exception {
        var keyExchange = newKeyExchange(KEYSTORE_FILE, null);

        keyExchange.loadKeyrings();

        assertNull(keyExchange.getKeystore());
        assertNull(keyExchange.getTruststore());
    }

    @Nested
    class GivenKeyring {

        @Test
        void whenHandshake_thenUseCertificatesFromKeyring() throws Exception {
            var keyExchange = createApimlSslKeyExchange(KEYRING + "service.keystore", KEYRING + "service.truststore");

            try (var serverSocket = (SSLServerSocket) keyExchange.getServerSSLContext().getServerSocketFactory()
                .createServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
                var accepted = CompletableFuture.runAsync(() -> {
                    try (var socket = (SSLSocket) serverSocket.accept()) {
                        socket.startHandshake();
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                });
                try (var client = (SSLSocket) keyExchange.getClientSSLContext().getSocketFactory()
                    .createSocket(InetAddress.getLoopbackAddress(), serverSocket.getLocalPort())) {
                    client.startHandshake();
                    var presented = (X509Certificate) client.getSession().getPeerCertificates()[0];
                    assertTrue(presented.getSubjectX500Principal().getName().contains("CN=Zowe Service"),
                        "Unexpected certificate: " + presented.getSubjectX500Principal());
                }
                accepted.get(10, TimeUnit.SECONDS);
            }
        }

        @Test
        void whenKeyStoresAlreadySet_thenKeepThem() throws Exception {
            var keyExchange = newKeyExchange(KEYRING + "service.keystore", KEYRING + "service.truststore");
            var keyStore = KeyStore.getInstance("PKCS12");
            var trustStore = KeyStore.getInstance("PKCS12");
            keyExchange.setKeystore(keyStore);
            keyExchange.setTruststore(trustStore);

            keyExchange.loadKeyrings();

            assertSame(keyStore, keyExchange.getKeystore());
            assertSame(trustStore, keyExchange.getTruststore());
        }

        @Test
        void whenNoTruststore_thenUseKeyringAsTrustStore() throws Exception {
            var keyExchange = newKeyExchange(KEYRING + "service.keystore", null);

            keyExchange.loadKeyrings();

            assertTrue(keyExchange.getKeystore().isKeyEntry("localhost"));
            assertSame(keyExchange.getKeystore(), keyExchange.getTruststore());
        }

        @Test
        void whenOnlyTruststoreIsKeyring_thenLoadOnlyTrustStore() throws Exception {
            var keyExchange = newKeyExchange(KEYSTORE_FILE, KEYRING + "service.truststore");

            keyExchange.loadKeyrings();

            assertNull(keyExchange.getKeystore());
            assertTrue(keyExchange.getTruststore().size() > 0);
        }

        @Test
        void whenNoPassword_thenLoadKeyring() throws Exception {
            var keyExchange = newKeyExchange(KEYSTORE_FILE, KEYRING + "service.truststore");
            keyExchange.setTruststorePassword(null);

            keyExchange.loadKeyrings();

            assertNotNull(keyExchange.getTruststore());
        }

    }

}
