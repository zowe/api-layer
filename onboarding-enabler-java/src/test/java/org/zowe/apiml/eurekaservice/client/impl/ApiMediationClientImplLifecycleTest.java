/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.eurekaservice.client.impl;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.zowe.apiml.config.ApiInfo;
import org.zowe.apiml.eurekaservice.client.EurekaClientConfigProvider;
import org.zowe.apiml.eurekaservice.client.EurekaClientProvider;
import org.zowe.apiml.eurekaservice.client.config.ApiMediationServiceConfig;
import org.zowe.apiml.eurekaservice.client.config.EurekaClientConfiguration;
import org.zowe.apiml.eurekaservice.client.config.Route;
import org.zowe.apiml.eurekaservice.client.config.Ssl;
import org.zowe.apiml.eurekaservice.client.util.EurekaInstanceConfigCreator;
import org.zowe.apiml.exception.ServiceDefinitionException;
import org.zowe.apiml.registry.client.HttpRegistryTransport;
import org.zowe.apiml.registry.client.RegistryClient;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The enabler's client lifecycle around the registry client: shutting down before starting, closing the transport
 * even when closing fails, the heartbeat and refresh failures a scheduled task must survive, keyring path
 * rewriting, and registration without SSL configuration or a Discovery Service password.
 */
class ApiMediationClientImplLifecycleTest {

    private static final char[] PASSWORD = "password".toCharArray();

    private static ApiMediationServiceConfig config(Ssl ssl) {
        return ApiMediationServiceConfig.builder()
            .serviceId("lifecycle")
            .baseUrl("https://localhost:1/lifecycle")
            .healthCheckRelativeUrl("")
            .homePageRelativeUrl("")
            .statusPageRelativeUrl("")
            .discoveryServiceUrls(java.util.Collections.singletonList("https://localhost:10011/eureka"))
            .ssl(ssl)
            .apiInfo(List.of(new ApiInfo("org.zowe.enabler.java", "api/v1", "1.0.0",
                "https://localhost:1/api-doc", null, null)))
            .routes(List.of(new Route("api/v1", "/api/v1")))
            .serviceIpAddress("127.0.0.1")
            .build();
    }

    @Test
    @DisplayName("unregistering a client that was never registered is a no-op")
    void unregisterBeforeRegisterDoesNothing() {
        ApiMediationClientImpl client = new ApiMediationClientImpl();

        assertDoesNotThrow(client::unregister);
        assertDoesNotThrow(client::unregister);
        assertNull(client.getRegistryClient());
    }

    @Test
    @DisplayName("a transport that fails to close does not prevent the registration from being cancelled and cleared")
    void transportCloseFailureIsSwallowed() throws Exception {
        ApiMediationClientImplTest.RecordingTransport recording = new ApiMediationClientImplTest.RecordingTransport();
        ServiceInstance self = ServiceInstance.builder()
            .instanceId("localhost:lifecycle:1000")
            .appName("LIFECYCLE")
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(1000, true)
            .status(InstanceStatus.UP)
            .lease(Lease.renewable(30, 90, System.currentTimeMillis()))
            .build();
        RegistryClient registryClient = new RegistryClient(recording, self);
        HttpRegistryTransport transport = mock(HttpRegistryTransport.class);
        doThrow(new IOException("close failed")).when(transport).close();

        ApiMediationClientImpl client = new ApiMediationClientImpl();
        ReflectionTestUtils.setField(client, "registryClient", registryClient);
        ReflectionTestUtils.setField(client, "transport", transport);

        assertDoesNotThrow(client::unregister);

        assertEquals(List.of("LIFECYCLE/localhost:lifecycle:1000"), recording.cancelled,
            "the lease must still be cancelled even though closing the transport fails");
        assertNull(client.getRegistryClient());
        assertNull(ReflectionTestUtils.getField(client, "transport"));
        verify(transport).close();
    }

    @Test
    @DisplayName("a heartbeat that throws a RuntimeException is swallowed so the scheduled task runs again")
    void heartbeatFailureIsSwallowed() {
        RegistryClient registryClient = mock(RegistryClient.class);
        when(registryClient.heartbeat()).thenThrow(new RuntimeException("registry unreachable"));
        ApiMediationClientImpl client = new ApiMediationClientImpl();
        ReflectionTestUtils.setField(client, "registryClient", registryClient);

        assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(client, "heartbeat"));
        assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(client, "heartbeat"));

        verify(registryClient, times(2)).heartbeat();
    }

    @Test
    @DisplayName("a refresh that throws a RuntimeException is swallowed so the scheduled task runs again")
    void refreshFailureIsSwallowed() {
        RegistryClient registryClient = mock(RegistryClient.class);
        when(registryClient.refresh()).thenThrow(new RuntimeException("registry returned garbage"));
        ApiMediationClientImpl client = new ApiMediationClientImpl();
        ReflectionTestUtils.setField(client, "registryClient", registryClient);

        assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(client, "refresh"));
        assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(client, "refresh"));

        verify(registryClient, times(2)).refresh();
    }

    @Test
    @DisplayName("scheduled heartbeats and refreshes keep running after a failure, and register fetches synchronously")
    void scheduledTasksSurviveRuntimeExceptions() throws Exception {
        RegistryClient registryClient = mock(RegistryClient.class);
        when(registryClient.register()).thenReturn(false);
        when(registryClient.heartbeat()).thenThrow(new RuntimeException("heartbeat failed"));
        java.util.concurrent.atomic.AtomicInteger refreshes = new java.util.concurrent.atomic.AtomicInteger();
        when(registryClient.refresh()).thenAnswer(invocation -> {
            if (refreshes.getAndIncrement() == 0) {
                return true;
            }
            throw new RuntimeException("refresh failed");
        });

        EurekaClientConfiguration clientConfiguration = mock(EurekaClientConfiguration.class);
        when(clientConfiguration.getLeaseRenewalIntervalInSeconds()).thenReturn(1);
        when(clientConfiguration.getRegistryFetchIntervalSeconds()).thenReturn(1);
        when(clientConfiguration.getEurekaServerServiceUrls())
            .thenReturn(List.of("https://localhost:10011/eureka"));
        when(clientConfiguration.getEurekaServerConnectTimeoutSeconds()).thenReturn(1);
        when(clientConfiguration.getEurekaServerReadTimeoutSeconds()).thenReturn(1);
        EurekaClientConfigProvider configProvider = mock(EurekaClientConfigProvider.class);
        when(configProvider.config(any())).thenReturn(clientConfiguration);

        EurekaClientProvider clientProvider = mock(EurekaClientProvider.class);
        when(clientProvider.client(any(), any())).thenReturn(registryClient);

        ApiMediationClientImpl client = new ApiMediationClientImpl(
            clientProvider, configProvider, new EurekaInstanceConfigCreator());

        Ssl ssl = new Ssl(false, false, false, "TLSv1.2", "localhost", PASSWORD,
            "../keystore/service/service.keystore.p12", PASSWORD, "PKCS12",
            "../keystore/service/service.truststore.p12", PASSWORD, "PKCS12");
        try {
            client.register(config(ssl));

            verify(registryClient).register();
            // The refresh on start is synchronous: the cached view exists right after register returns.
            verify(registryClient, times(1)).refresh();

            long deadline = System.currentTimeMillis() + 8_000;
            while (System.currentTimeMillis() < deadline
                && (mockCount(registryClient, "heartbeat") < 2 || mockCount(registryClient, "refresh") < 3)) {
                Thread.sleep(50);
            }

            verify(registryClient, atLeast(2)).heartbeat();
            verify(registryClient, atLeast(3)).refresh();
        } finally {
            client.unregister();
        }
    }

    private static int mockCount(RegistryClient client, String method) {
        try {
            return org.mockito.Mockito.mockingDetails(client).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals(method))
                .toList().size();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    @Test
    @DisplayName("registration without SSL configuration and without a Discovery Service password still registers")
    void registerWithoutSslConfigAndPassword() throws ServiceDefinitionException {
        RegistryClient registryClient = mock(RegistryClient.class);
        when(registryClient.register()).thenReturn(true);
        EurekaClientProvider clientProvider = mock(EurekaClientProvider.class);
        when(clientProvider.client(any(), any())).thenReturn(registryClient);

        EurekaInstanceConfigCreator creator = mock(EurekaInstanceConfigCreator.class);
        when(creator.createServiceInstance(any())).thenReturn(ServiceInstance.builder()
            .instanceId("localhost:lifecycle:1000")
            .appName("LIFECYCLE")
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(1000, true)
            .status(InstanceStatus.UP)
            .lease(Lease.renewable(30, 90, System.currentTimeMillis()))
            .build());
        ApiMediationClientImpl client = new ApiMediationClientImpl(clientProvider, new ApiMlEurekaClientConfigProvider(), creator);
        ApiMediationServiceConfig configuration = config(null);

        assertDoesNotThrow(() -> client.register(configuration));
        verify(clientProvider).client(any(HttpRegistryTransport.class), any(ServiceInstance.class));
        assertEquals(registryClient, client.getRegistryClient());
        client.unregister();
    }

    @Test
    @DisplayName("keyring key and trust store paths are rewritten and get the default keyring password")
    void keyringStorePathsAreRewritten() {
        Ssl ssl = new Ssl(false, false, false, "TLSv1.2", "localhost", null,
            "safkeyring://ring/keystore", null, "PKCS12",
            "safkeyring://ring/truststore", null, "PKCS12");
        ApiMediationClientImpl client = new ApiMediationClientImpl();

        client.updateStorePaths(ssl);

        assertEquals("safkeyring://ring/keystore", ssl.getKeyStore());
        assertEquals("password", new String(ssl.getKeyStorePassword()));
        assertEquals("safkeyring://ring/truststore", ssl.getTrustStore());
        assertEquals("password", new String(ssl.getTrustStorePassword()));
    }

    @Test
    @DisplayName("plain file store paths are left untouched and an existing password is kept")
    void nonKeyringStorePathsAreKept() {
        char[] explicitKey = "secret".toCharArray();
        char[] explicitTrust = "trustsecret".toCharArray();
        Ssl ssl = new Ssl(false, false, false, "TLSv1.2", "localhost", PASSWORD,
            "/etc/keystore.p12", explicitKey, "PKCS12",
            "/etc/truststore.p12", explicitTrust, "PKCS12");
        ApiMediationClientImpl client = new ApiMediationClientImpl();

        client.updateStorePaths(ssl);

        assertEquals("/etc/keystore.p12", ssl.getKeyStore());
        assertEquals(explicitKey, ssl.getKeyStorePassword());
        assertEquals("/etc/truststore.p12", ssl.getTrustStore());
        assertEquals(explicitTrust, ssl.getTrustStorePassword());
    }

    @Test
    @DisplayName("keyring paths keep a password that was configured explicitly")
    void keyringPathsKeepAnExplicitPassword() {
        char[] explicit = "secret".toCharArray();
        Ssl ssl = new Ssl(false, false, false, "TLSv1.2", "localhost", PASSWORD,
            "safkeyring://ring/keystore", explicit, "PKCS12",
            "safkeyring://ring/truststore", explicit, "PKCS12");
        ApiMediationClientImpl client = new ApiMediationClientImpl();

        client.updateStorePaths(ssl);

        assertEquals("safkeyring://ring/keystore", ssl.getKeyStore());
        assertEquals(explicit, ssl.getKeyStorePassword());
        assertEquals("safkeyring://ring/truststore", ssl.getTrustStore());
        assertEquals(explicit, ssl.getTrustStorePassword());
    }

}
