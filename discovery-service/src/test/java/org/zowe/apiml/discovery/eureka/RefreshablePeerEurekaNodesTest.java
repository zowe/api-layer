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

import com.netflix.appinfo.ApplicationInfoManager;
import com.netflix.discovery.EurekaClientConfig;
import com.netflix.eureka.EurekaServerConfig;
import com.netflix.eureka.cluster.PeerEurekaNode;
import com.netflix.eureka.registry.PeerAwareInstanceRegistry;
import com.netflix.eureka.resources.ServerCodecs;
import com.netflix.servo.monitor.StatsMonitor;
import com.netflix.discovery.provider.DiscoveryJerseyProvider;
import jakarta.ws.rs.client.ClientRequestContext;
import jakarta.ws.rs.client.ClientRequestFilter;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MultivaluedHashMap;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.glassfish.jersey.apache5.connector.Apache5ClientProperties;
import org.glassfish.jersey.apache5.connector.Apache5HttpClientBuilderConfigurator;
import org.glassfish.jersey.client.ClientProperties;
import org.apache.hc.client5.http.ssl.DefaultHostnameVerifier;
import org.apache.hc.client5.http.ssl.NoopHostnameVerifier;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.TestInstance.Lifecycle;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.MockedConstruction;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.zowe.apiml.product.eureka.client.ApimlPeerEurekaNode;

import javax.net.ssl.SSLContext;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.when;

@TestInstance(Lifecycle.PER_CLASS)
@ExtendWith(MockitoExtension.class)
class RefreshablePeerEurekaNodesTest {

    private static final int DEFAULT_MAX_RETRIES = 10;

    PeerAwareInstanceRegistry registry;
    @Mock
    EurekaServerConfig serverConfig;
    @Mock
    EurekaClientConfig clientConfig;
    @Mock
    ServerCodecs serverCodecs;
    SSLContext secureSslContextWithoutKeystore;

    List<ClientRequestFilter> replicationClientAdditionalFilters = new ArrayList<>();

    ApplicationInfoManager applicationInfoManager;

    RefreshablePeerEurekaNodes eurekaNodes;

    @BeforeAll
    @SuppressWarnings("unused")
    void init() throws NoSuchAlgorithmException {
        Class<?> monitor = StatsMonitor.class;
        secureSslContextWithoutKeystore = SSLContext.getDefault();
    }

    @BeforeEach
    void setUp() {
        eurekaNodes = new RefreshablePeerEurekaNodes(registry, serverConfig, clientConfig, serverCodecs, applicationInfoManager, replicationClientAdditionalFilters, secureSslContextWithoutKeystore, DEFAULT_MAX_RETRIES, false);
    }

    @Test
    void givenEurekaNodeUrl_thenCreateNode() {
        when(serverConfig.getPeerNodeTotalConnections()).thenReturn(100);
        when(serverConfig.getPeerNodeTotalConnectionsPerHost()).thenReturn(10);

        // Mock the construction of StatsMonitor instead of forcing its static final DEFAULT_EXECUTOR
        // field, which requires Unsafe or VarHandle tricks that recent JDKs restrict.
        try (MockedConstruction<StatsMonitor> mocked = mockConstruction(StatsMonitor.class)) {
            PeerEurekaNode node = eurekaNodes.createPeerEurekaNode("https://localhost:10013/");
            assertInstanceOf(ApimlPeerEurekaNode.class, node);
        }
    }

    @Nested
    class PortAndEvents {

        private RefreshablePeerEurekaNodes nodesWithProperties(java.util.Map<String, String> properties) {
            var bean = mock(org.springframework.cloud.netflix.eureka.server.EurekaServerConfigBean.class);
            var resolver = mock(org.springframework.core.env.PropertyResolver.class);
            properties.forEach((k, v) -> org.mockito.Mockito.lenient().doReturn(v).when(resolver).getProperty(k));
            doReturn(resolver).when(bean).getPropertyResolver();
            return new RefreshablePeerEurekaNodes(registry, bean, clientConfig, serverCodecs, applicationInfoManager, replicationClientAdditionalFilters, secureSslContextWithoutKeystore, DEFAULT_MAX_RETRIES, false);
        }

        @Test
        void givenInternalDiscoveryPortDifferentFromUrl_whenIsThisMyUrl_thenFalse() {
            var nodes = nodesWithProperties(java.util.Map.of("apiml.internal-discovery.port", "9999"));
            assertFalse(nodes.isThisMyUrl("https://localhost:10013/eureka/"));
        }

        @Test
        void givenServicePortDifferentFromUrl_whenIsThisMyUrl_thenFalse() {
            var nodes = nodesWithProperties(java.util.Map.of("apiml.service.port", "9998"));
            assertFalse(nodes.isThisMyUrl("https://localhost:10013/eureka/"));
        }

        @Test
        void givenDnsUsed_whenEnvironmentChanges_thenDoNotUpdatePeers() {
            when(clientConfig.shouldUseDnsForFetchingServiceUrls()).thenReturn(true);

            assertDoesNotThrow(() -> eurekaNodes.onApplicationEvent(
                new org.springframework.cloud.context.environment.EnvironmentChangeEvent(Set.of("eureka.client.region"))));
        }

    }

    @Test
    void givenMalformedUrl_thenCreateNodeWithDefaultHost() {
        when(serverConfig.getPeerNodeTotalConnections()).thenReturn(100);
        when(serverConfig.getPeerNodeTotalConnectionsPerHost()).thenReturn(10);

        try (MockedConstruction<StatsMonitor> mocked = mockConstruction(StatsMonitor.class)) {
            PeerEurekaNode node = eurekaNodes.createPeerEurekaNode("not-a-url/");
            assertInstanceOf(ApimlPeerEurekaNode.class, node);
        }
    }

    @Test
    void givenSystemSocketFactoryProperty_thenCreateNode() {
        when(serverConfig.getPeerNodeTotalConnections()).thenReturn(100);
        when(serverConfig.getPeerNodeTotalConnectionsPerHost()).thenReturn(10);

        String property = "com.netflix.eureka.shouldSSLConnectionsUseSystemSocketFactory";
        System.setProperty(property, "true");
        try (MockedConstruction<StatsMonitor> mocked = mockConstruction(StatsMonitor.class)) {
            PeerEurekaNode node = eurekaNodes.createPeerEurekaNode("https://localhost:10013/");
            assertInstanceOf(ApimlPeerEurekaNode.class, node);
        } finally {
            System.clearProperty(property);
        }
    }

    @Test
    void givenHttpUrlAndAttls_thenCreateNode() {
        when(serverConfig.getPeerNodeTotalConnections()).thenReturn(100);
        when(serverConfig.getPeerNodeTotalConnectionsPerHost()).thenReturn(10);
        var attlsNodes = new RefreshablePeerEurekaNodes(registry, serverConfig, clientConfig, serverCodecs, applicationInfoManager, replicationClientAdditionalFilters, secureSslContextWithoutKeystore, DEFAULT_MAX_RETRIES, true);

        try (MockedConstruction<StatsMonitor> mocked = mockConstruction(StatsMonitor.class)) {
            PeerEurekaNode node = attlsNodes.createPeerEurekaNode("http://localhost:10013/");
            assertInstanceOf(ApimlPeerEurekaNode.class, node);
        }
    }

    @Test
    void givenRoute_whenPlanWithLocalAddressPlanner_thenRouteIsBoundToLocalAddress() throws Exception {
        var localAddress = java.net.InetAddress.getLoopbackAddress();
        var planner = new RefreshablePeerEurekaNodes.LocalAddressRoutePlanner(localAddress);

        var route = planner.determineRoute(new org.apache.hc.core5.http.HttpHost("https", "localhost", 443), org.apache.hc.client5.http.protocol.HttpClientContext.create());

        assertEquals(localAddress, route.getLocalAddress());
        assertTrue(route.isSecure());
        assertEquals(localAddress, planner.determineLocalAddress(null, null));
    }

    static Stream<Set<String>> values() {
        Set<String> clientRegion = new HashSet<>();
        clientRegion.add("eureka.client.region");
        Set<String> zones = new HashSet<>();
        zones.add("eureka.client.availability-zones.");
        zones.add("eureka.client.service-url.");
        return Stream.of(clientRegion, zones);
    }

    @ParameterizedTest
    @MethodSource("values")
    void givenClientEvent_thenUpdate(Set<String> changedKeys) {
        when(clientConfig.shouldUseDnsForFetchingServiceUrls()).thenReturn(false);

        assertTrue(eurekaNodes.shouldUpdate(changedKeys));
    }

    @Test
    void givenDNSShoudBeUsed_thenDoNotUpdate() {
        when(clientConfig.shouldUseDnsForFetchingServiceUrls()).thenReturn(true);
        assertFalse(eurekaNodes.shouldUpdate(new HashSet<>()));
    }

    @Test
    void givenNoEvents_thenDoNotUpdate() {
        when(clientConfig.shouldUseDnsForFetchingServiceUrls()).thenReturn(false);
        assertFalse(eurekaNodes.shouldUpdate(new HashSet<>()));
    }

    @Nested
    class HostVerifier {

        @BeforeEach
        void setUp() {
            doReturn(100).when(serverConfig).getPeerNodeTotalConnections();
            doReturn(10).when(serverConfig).getPeerNodeTotalConnectionsPerHost();
        }

        private RefreshablePeerEurekaNodes.CustomEurekaJersey3ClientBuilder.CustomClientConfig createConfig() {
            var builder = eurekaNodes.new CustomEurekaJersey3ClientBuilder(null, serverConfig);
            return builder.new CustomClientConfig(null, serverConfig);
        }

        @Test
        void whenConstructClient_thenUseApache5Properties() {
            var config = createConfig();

            var cm = config.getProperty(Apache5ClientProperties.CONNECTION_MANAGER);
            assertInstanceOf(PoolingHttpClientConnectionManager.class, cm);
            var poolingCm = (PoolingHttpClientConnectionManager) cm;
            assertEquals(10, poolingCm.getDefaultMaxPerRoute());
            assertEquals(100, poolingCm.getMaxTotal());

            var requestConfig = (RequestConfig) config.getProperty(Apache5ClientProperties.REQUEST_CONFIG);
            assertFalse(requestConfig.isRedirectsEnabled());
            assertEquals(Boolean.FALSE, config.getProperty(ClientProperties.FOLLOW_REDIRECTS));
        }

        @Test
        void whenConstructClient_thenRegisterLocalAddressConfiguratorAndUserAgentFilter() {
            var config = createConfig();

            assertTrue(config.getInstances().stream().anyMatch(Apache5HttpClientBuilderConfigurator.class::isInstance));
            assertTrue(config.getInstances().stream().anyMatch(ClientRequestFilter.class::isInstance));
            assertTrue(config.getInstances().stream().anyMatch(DiscoveryJerseyProvider.class::isInstance));
        }

        @Test
        void givenUnresolvableAddress_whenConstructClient_thenSkipLocalAddressConfigurator() {
            ReflectionTestUtils.setField(eurekaNodes, "address", "unknown host name.invalid");

            var config = createConfig();

            assertTrue(config.getInstances().stream().noneMatch(Apache5HttpClientBuilderConfigurator.class::isInstance));
        }

        @Test
        void givenUserAgentFilter_whenFilter_thenSetUserAgentHeader() throws Exception {
            var config = createConfig();
            var filter = config.getInstances().stream()
                .filter(ClientRequestFilter.class::isInstance)
                .map(ClientRequestFilter.class::cast)
                .findFirst().orElseThrow();
            var context = mock(ClientRequestContext.class);
            var headers = new MultivaluedHashMap<String, Object>();
            doReturn(headers).when(context).getHeaders();

            filter.filter(context);

            assertTrue(headers.getFirst(HttpHeaders.USER_AGENT).toString().startsWith("Java-EurekaClient-Replication/v"));
        }

        @Test
        void givenNonStrictValidation_whenConstructClient_thenUseNoopHostVerifier() {
            var config = createConfig();
            ReflectionTestUtils.setField(eurekaNodes, "nonStrictVerifySslCertificatesOfServices", true);

            assertSame(NoopHostnameVerifier.INSTANCE, config.getHostnameVerifier());
        }

        @Test
        void givenStrictValidation_whenConstructClient_thenUseDefaultHostnameVerifier() {
            var config = createConfig();
            ReflectionTestUtils.setField(eurekaNodes, "nonStrictVerifySslCertificatesOfServices", false);

            assertTrue(config.getHostnameVerifier() instanceof DefaultHostnameVerifier);
        }

    }

    @Nested
    class Credentials {

        RefreshablePeerEurekaNodes getPeerEurekaNode(String userId, String password) {
            ReflectionTestUtils.setField(eurekaNodes, "eurekaUserId", userId);
            ReflectionTestUtils.setField(eurekaNodes, "eurekaPassword", password);
            return eurekaNodes;
        }

        @ParameterizedTest
        @CsvSource({
            ",password",
            "userId,",
            ",",
        })
        void givenEmptyCredentials_whenSetCredentials_thenDoNotUpdate(String userId, String password) {
            String url = "someUrl";
            assertSame(url,
                getPeerEurekaNode(userId, password).setCredentials(url)
            );
        }

        @Test
        void givenInvalidUrl_whenSetCredentials_thenDoNotUpdate() {
            String url = "http:////\\\\invalid$url:port/path";
            assertSame(url,
                getPeerEurekaNode("userId", "password").setCredentials(url)
            );
        }

        @ParameterizedTest
        @CsvSource({
            "userId,password,https://userId:password@localhost",
            "us:rId,passw:rd,https://us%3ArId:passw%3Ard@localhost"
        })
        void givenCredentials_whenSetCredentials_thenSetCredentials(String userId, String password, String url) {
            assertEquals(url, getPeerEurekaNode(userId, password).setCredentials(url));
        }

    }

}
