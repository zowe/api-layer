/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.product.gateway;

import com.netflix.appinfo.InstanceInfo;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.cloud.netflix.eureka.EurekaServiceInstance;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.zowe.apiml.product.constants.CoreService;
import org.zowe.apiml.product.instance.ServiceAddress;
import org.zowe.apiml.product.instance.lookup.InstanceLookupExecutor;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static java.time.Duration.ofMillis;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.zowe.apiml.constants.EurekaMetadataDefinition.SERVICE_EXTERNAL_URL;

@ExtendWith(SpringExtension.class)
@SuppressWarnings("removal")
class GatewayInstanceInitializerTest {

    private static final String SERVICE_ID = CoreService.GATEWAY.getServiceId();

    @Autowired
    private GatewayClient gatewayClient;

    @Autowired
    private DiscoveryClient discoveryClient;

    @Autowired
    private GatewayInstanceInitializer gatewayInstanceInitializer;

    @Test
    void testInit() {
        assertTimeout(ofMillis(2000), () -> {
            when(discoveryClient.getServices()).thenReturn(List.of(SERVICE_ID));
            when(discoveryClient.getInstances(SERVICE_ID)).thenReturn(List.of(new EurekaServiceInstance(getStandardInstance(SERVICE_ID, "https://localhost:9090/"))));

            gatewayInstanceInitializer.init();

            while (!gatewayClient.isInitialized()) ;
        });

        ServiceAddress gatewayConfigProperties = gatewayClient.getGatewayConfigProperties();
        assertNotNull(gatewayConfigProperties);
        assertEquals("https", gatewayConfigProperties.getScheme());
        assertEquals("localhost:9090", gatewayConfigProperties.getHostname());
    }

    @Test
    void givenExternalUrlInMetadata_whenInit_thenGatewayClientHasExternalAndInternalAddress() {
        when(discoveryClient.getServices()).thenReturn(List.of(SERVICE_ID));
        when(discoveryClient.getInstances(SERVICE_ID)).thenReturn(List.of(new EurekaServiceInstance(
            getInstance("http://lpar1.example.com:7554/", Map.of(SERVICE_EXTERNAL_URL, "https://dvipa.example.com:443"))
        )));

        gatewayInstanceInitializer.init();

        ServiceAddress external = gatewayClient.getGatewayConfigProperties();
        assertEquals("http", external.getScheme());
        assertEquals("dvipa.example.com:443", external.getHostname());

        ServiceAddress internal = gatewayClient.getInternalGatewayConfigProperties();
        assertEquals("http", internal.getScheme());
        assertEquals("lpar1.example.com:7554", internal.getHostname());
    }

    @Nested
    class ProcessExternal {

        private static final String HOME_PAGE_URL = "https://lpar1.example.com:7554/";
        private static final String EXTERNAL_URL = "https://dvipa.example.com:443";

        private ServiceAddress processExternal(InstanceInfo instanceInfo) {
            return new GatewayInstanceInitializer(null, null, null).processExternal(instanceInfo);
        }

        @Test
        void givenExternalUrl_thenUseIt() {
            ServiceAddress address = processExternal(getInstance(HOME_PAGE_URL, Map.of(SERVICE_EXTERNAL_URL, EXTERNAL_URL)));

            assertEquals("https", address.getScheme());
            assertEquals("dvipa.example.com:443", address.getHostname());
        }

        @Test
        void givenAttlsClientOnGateway_thenUseSchemeOfHomePageUrl() {
            // with AT-TLS client enabled the Gateway registers http in homePageUrl
            ServiceAddress address = processExternal(getInstance("http://lpar1.example.com:7554/", Map.of(SERVICE_EXTERNAL_URL, EXTERNAL_URL)));

            assertEquals("http", address.getScheme());
            assertEquals("dvipa.example.com:443", address.getHostname());
        }

        @Test
        void givenNoExternalUrl_thenUseHomePageUrl() {
            ServiceAddress address = processExternal(getInstance(HOME_PAGE_URL, Collections.emptyMap()));

            assertEquals("https", address.getScheme());
            assertEquals("lpar1.example.com:7554", address.getHostname());
        }

        @Test
        void givenBlankExternalUrl_thenUseHomePageUrl() {
            ServiceAddress address = processExternal(getInstance(HOME_PAGE_URL, Map.of(SERVICE_EXTERNAL_URL, " ")));

            assertEquals("lpar1.example.com:7554", address.getHostname());
        }

        @Test
        void givenMalformedExternalUrl_thenUseHomePageUrl() {
            ServiceAddress address = processExternal(getInstance(HOME_PAGE_URL, Map.of(SERVICE_EXTERNAL_URL, "https://bad host:443")));

            assertEquals("https", address.getScheme());
            assertEquals("lpar1.example.com:7554", address.getHostname());
        }

        @Test
        void givenExternalUrlWithoutHost_thenUseHomePageUrl() {
            ServiceAddress address = processExternal(getInstance(HOME_PAGE_URL, Map.of(SERVICE_EXTERNAL_URL, "invalidUrl")));

            assertEquals("lpar1.example.com:7554", address.getHostname());
        }

    }

    @Nested
    class ProcessInternal {

        private ServiceAddress processInternal(InstanceInfo instanceInfo) {
            return new GatewayInstanceInitializer(null, null, null).processInternal(instanceInfo);
        }

        @Test
        void givenExternalUrl_thenIgnoreItAndUseHomePageUrl() {
            ServiceAddress address = processInternal(getInstance("https://lpar1.example.com:7554/", Map.of(SERVICE_EXTERNAL_URL, "https://dvipa.example.com:7554")));

            assertEquals("https", address.getScheme());
            assertEquals("lpar1.example.com:7554", address.getHostname());
        }

        @Test
        void givenAttlsClientOnGateway_thenUseHttpOfHomePageUrl() {
            ServiceAddress address = processInternal(getInstance("http://lpar1.example.com:7554/", Map.of(SERVICE_EXTERNAL_URL, "https://dvipa.example.com:7554")));

            assertEquals("http", address.getScheme());
            assertEquals("lpar1.example.com:7554", address.getHostname());
        }

    }

    @TestConfiguration
    static class TestConfig {

        @Bean
        DiscoveryClient discoveryClient() {
            return mock(DiscoveryClient.class);
        }

        @Bean
        GatewayClient gatewayClient() {
            return new GatewayClient(null);
        }

        @Bean
        InstanceLookupExecutor instanceLookupExecutor(DiscoveryClient discoveryClient) {
            return new InstanceLookupExecutor(
                discoveryClient
            );
        }

        @Bean
        GatewayInstanceInitializer gatewayInstanceInitializer(ApplicationEventPublisher applicationEventPublisher, DiscoveryClient discoveryClient) {
            return new GatewayInstanceInitializer(
                instanceLookupExecutor(discoveryClient),
                applicationEventPublisher,
                gatewayClient()
            );
        }

    }

    private InstanceInfo getStandardInstance(String serviceId, String homePageUrl) {
        return InstanceInfo.Builder.newBuilder()
            .setAppName(serviceId)
            .setHostName("localhost")
            .setHomePageUrl(homePageUrl, homePageUrl)
            .build();
    }

    private InstanceInfo getInstance(String homePageUrl, Map<String, String> metadata) {
        return InstanceInfo.Builder.newBuilder()
            .setAppName(SERVICE_ID)
            .setHostName("lpar1.example.com")
            .setHomePageUrl(homePageUrl, homePageUrl)
            .setMetadata(metadata)
            .build();
    }

}
