/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.discovery.eureka;

import jakarta.ws.rs.client.Client;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.apache.hc.core5.util.TimeValue;
import org.glassfish.jersey.apache5.connector.Apache5ClientProperties;
import org.glassfish.jersey.apache5.connector.Apache5ConnectorProvider;
import org.glassfish.jersey.client.ClientConfig;
import org.glassfish.jersey.client.ClientProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class Apache5EurekaJersey3ClientTest {

    private Apache5EurekaJersey3Client client;

    @AfterEach
    void tearDown() {
        if (client != null) {
            ScheduledExecutorService cleaner = (ScheduledExecutorService) ReflectionTestUtils.getField(client, "connectionCleaner");
            if (!cleaner.isShutdown()) {
                client.destroyResources();
            }
        }
    }

    private ClientConfig configWith(PoolingHttpClientConnectionManager cm) {
        ClientConfig config = new ClientConfig();
        if (cm != null) {
            config.property(Apache5ClientProperties.CONNECTION_MANAGER, cm);
        }
        return config;
    }

    @Nested
    class Construction {

        @Test
        void givenConfig_whenCreate_thenClientIsConfiguredWithApache5Connector() {
            client = new Apache5EurekaJersey3Client(1000, 2000, 30, configWith(null));

            Client jerseyClient = client.getClient();
            assertNotNull(jerseyClient);
            var configuration = jerseyClient.getConfiguration();
            assertEquals(1000, configuration.getProperty(ClientProperties.CONNECT_TIMEOUT));
            assertEquals(2000, configuration.getProperty(ClientProperties.READ_TIMEOUT));
            assertEquals(Boolean.TRUE, configuration.getProperty(ClientProperties.JSON_PROCESSING_FEATURE_DISABLE));
            assertEquals(Boolean.TRUE, configuration.getProperty(ClientProperties.MOXY_JSON_FEATURE_DISABLE));
            assertInstanceOf(Apache5ConnectorProvider.class, ((ClientConfig) configuration).getConnectorProvider());
        }

        @Test
        void givenInvalidConfig_whenCreate_thenThrowRuntimeException() {
            var e = assertThrows(RuntimeException.class, () -> new Apache5EurekaJersey3Client(1000, 2000, 30, null));
            assertEquals("Cannot create Jersey3 client", e.getMessage());
        }

        @Test
        void givenConfig_whenCreate_thenCleanerThreadIsDaemon() throws Exception {
            client = new Apache5EurekaJersey3Client(1000, 2000, 30, configWith(null));
            ScheduledExecutorService cleaner = (ScheduledExecutorService) ReflectionTestUtils.getField(client, "connectionCleaner");

            boolean[] daemon = new boolean[1];
            String[] name = new String[1];
            cleaner.submit(() -> {
                daemon[0] = Thread.currentThread().isDaemon();
                name[0] = Thread.currentThread().getName();
            }).get(5, TimeUnit.SECONDS);

            assertTrue(daemon[0]);
            assertEquals("Apiml-Eureka-Replication-Connection-Cleaner", name[0]);
        }

    }

    @Nested
    class ConnectionCleaning {

        @Test
        void givenConnectionManager_whenCleanIdleConnections_thenCloseIdleOnes() {
            var cm = mock(PoolingHttpClientConnectionManager.class);
            client = new Apache5EurekaJersey3Client(1000, 2000, 30, configWith(cm));

            ReflectionTestUtils.invokeMethod(client, "closeIdleConnections", 15);

            verify(cm).closeIdle(TimeValue.of(15, TimeUnit.SECONDS));
        }

        @Test
        void givenNoConnectionManager_whenCleanIdleConnections_thenDoNotFail() {
            client = new Apache5EurekaJersey3Client(1000, 2000, 30, configWith(null));

            assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(client, "closeIdleConnections", 15));
        }

        @Test
        void givenConnectionManagerFailing_whenCleanIdleConnections_thenDoNotFail() {
            var cm = mock(PoolingHttpClientConnectionManager.class);
            doThrow(new IllegalStateException("failure")).when(cm).closeIdle(any());
            client = new Apache5EurekaJersey3Client(1000, 2000, 30, configWith(cm));

            assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(client, "closeIdleConnections", 15));
            verify(cm).closeIdle(any());
        }

    }

    @Nested
    class Destroy {

        @Test
        void givenClient_whenDestroy_thenCleanOneLastTimeAndShutdown() throws Exception {
            var cm = mock(PoolingHttpClientConnectionManager.class);
            client = new Apache5EurekaJersey3Client(1000, 2000, 30, configWith(cm));
            ScheduledExecutorService cleaner = (ScheduledExecutorService) ReflectionTestUtils.getField(client, "connectionCleaner");

            client.destroyResources();

            assertTrue(cleaner.isShutdown());
            assertTrue(cleaner.awaitTermination(5, TimeUnit.SECONDS));
            verify(cm).closeIdle(TimeValue.of(30, TimeUnit.SECONDS));
        }

    }

}
