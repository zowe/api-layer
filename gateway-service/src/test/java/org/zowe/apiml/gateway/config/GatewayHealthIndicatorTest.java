/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.test.util.ReflectionTestUtils;
import org.zowe.apiml.message.log.ApimlLogger;
import org.zowe.apiml.product.constants.CoreService;

import java.util.Collections;
import java.util.List;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GatewayHealthIndicatorTest {

    @Mock
    private DiscoveryClient discoveryClient;

    private GatewayHealthIndicator healthIndicator;

    @BeforeEach
    void setUp() {
        this.healthIndicator = new GatewayHealthIndicator(discoveryClient, CoreService.API_CATALOG.getServiceId());
    }

    private DefaultServiceInstance getDefaultServiceInstance(String serviceId, String hostname, int port) {
        return new DefaultServiceInstance(
            hostname + ":" + serviceId + ":" + port,
            serviceId, hostname, port, true
        );
    }

    @Nested
    class WhenCatalogAndDiscoveryAreAvailable {

        @Test
        void testStatusIsUp() {
            when(discoveryClient.getInstances(CoreService.API_CATALOG.getServiceId())).thenReturn(
                Collections.singletonList(getDefaultServiceInstance(CoreService.API_CATALOG.getServiceId(), "host", 10014)));
            when(discoveryClient.getInstances(CoreService.DISCOVERY.getServiceId())).thenReturn(
                Collections.singletonList(getDefaultServiceInstance(CoreService.DISCOVERY.getServiceId(), "host", 10011)));
            when(discoveryClient.getInstances(CoreService.ZAAS.getServiceId())).thenReturn(
                Collections.singletonList(getDefaultServiceInstance(CoreService.ZAAS.getServiceId(), "host", 10011)));

            Health.Builder builder = new Health.Builder();
            healthIndicator.doHealthCheck(builder);
            assertEquals(Status.UP, builder.build().getStatus());
        }

    }

    @Nested
    class WhenDiscoveryIsNotAreAvailable {

        @Test
        void testStatusIsDown() {
            when(discoveryClient.getInstances(CoreService.API_CATALOG.getServiceId())).thenReturn(
                Collections.singletonList(getDefaultServiceInstance(CoreService.API_CATALOG.getServiceId(), "host", 10014)));
            when(discoveryClient.getInstances(CoreService.DISCOVERY.getServiceId())).thenReturn(Collections.emptyList());

            Health.Builder builder = new Health.Builder();
            healthIndicator.doHealthCheck(builder);
            assertEquals(Status.DOWN, builder.build().getStatus());
        }

    }

    @Nested
    class GivenCustomCatalogProvider {

        @Test
        void whenHealthIsRequested_thenStatusIsUp() {
            String customCatalogServiceId = "customCatalog";

            when(discoveryClient.getInstances(customCatalogServiceId)).thenReturn(
                Collections.singletonList(getDefaultServiceInstance(customCatalogServiceId, "host", 10014)));
            when(discoveryClient.getInstances(CoreService.DISCOVERY.getServiceId())).thenReturn(
                Collections.singletonList(getDefaultServiceInstance(CoreService.DISCOVERY.getServiceId(), "host", 10011)));

            var health = new GatewayHealthIndicator(discoveryClient, customCatalogServiceId);

            Health.Builder builder = new Health.Builder();
            health.doHealthCheck(builder);

            String code = (String) builder.build().getDetails().get(CoreService.API_CATALOG.getServiceId());
            assertThat(code, is("UP"));
        }

    }

    @Nested
    class GivenEverythingIsHealthy {

        @Test
        void whenHealthRequested_onceLogMessageAboutStartup() {
            when(discoveryClient.getInstances(CoreService.API_CATALOG.getServiceId())).thenReturn(
                Collections.singletonList(getDefaultServiceInstance(CoreService.API_CATALOG.getServiceId(), "host", 10014)));
            when(discoveryClient.getInstances(CoreService.DISCOVERY.getServiceId())).thenReturn(
                Collections.singletonList(getDefaultServiceInstance(CoreService.DISCOVERY.getServiceId(), "host", 10011)));
            when(discoveryClient.getInstances(CoreService.ZAAS.getServiceId())).thenReturn(
                Collections.singletonList(getDefaultServiceInstance(CoreService.ZAAS.getServiceId(), "host", 10023)));

            Health.Builder builder = new Health.Builder();
            healthIndicator.onApplicationEvent(mock(ApplicationReadyEvent.class));

            healthIndicator.doHealthCheck(builder);

            assertThat(healthIndicator.isStartedInformationPublished(), is(true));
        }

    }

    @Nested
    class WhenHAIsNotComplete {

        @Mock
        private ApimlLogger apimlLogger;

        @BeforeEach
        void setUp() {
            ReflectionTestUtils.setField(healthIndicator, "apimlLog", apimlLogger);
            ReflectionTestUtils.setField(healthIndicator, "expectedInstanceCount", 2);
        }

        @Test
        void whenOnlyGatewayReachesExpectedCount_thenHaLogIsNotPublished() {
            when(discoveryClient.getInstances(CoreService.GATEWAY.getServiceId())).thenReturn(List.of(mock(ServiceInstance.class), mock(ServiceInstance.class)));
            when(discoveryClient.getInstances(CoreService.DISCOVERY.getServiceId())).thenReturn(List.of(mock(ServiceInstance.class)));
            when(discoveryClient.getInstances(CoreService.ZAAS.getServiceId())).thenReturn(List.of(mock(ServiceInstance.class)));
            when(discoveryClient.getInstances(CoreService.API_CATALOG.getServiceId())).thenReturn(List.of(mock(ServiceInstance.class)));
            healthIndicator.onApplicationEvent(mock(ApplicationReadyEvent.class));

            var builder = new Health.Builder();
            healthIndicator.doHealthCheck(builder);

            verify(apimlLogger, never()).log("org.zowe.apiml.common.mediationLayerStartedHA");
        }

        @Test
        void whenNoInstancesAreRegisteredYet_thenHaLogIsNotPublished() {
            when(discoveryClient.getInstances(CoreService.GATEWAY.getServiceId())).thenReturn(Collections.emptyList());
            when(discoveryClient.getInstances(CoreService.DISCOVERY.getServiceId())).thenReturn(Collections.emptyList());
            when(discoveryClient.getInstances(CoreService.ZAAS.getServiceId())).thenReturn(Collections.emptyList());
            when(discoveryClient.getInstances(CoreService.API_CATALOG.getServiceId())).thenReturn(Collections.emptyList());
            healthIndicator.onApplicationEvent(mock(ApplicationReadyEvent.class));

            var builder = new Health.Builder();
            healthIndicator.doHealthCheck(builder);

            verify(apimlLogger, never()).log("org.zowe.apiml.common.mediationLayerStartedHA");
        }

    }

    @Nested
    class WhenHAIsComplete {

        @Mock
        private ApimlLogger apimlLogger;

        @BeforeEach
        void setUp() {
            ReflectionTestUtils.setField(healthIndicator, "apimlLog", apimlLogger);
            ReflectionTestUtils.setField(healthIndicator, "expectedInstanceCount", 2);

            when(discoveryClient.getInstances(CoreService.GATEWAY.getServiceId())).thenReturn(
                List.of(mock(ServiceInstance.class), mock(ServiceInstance.class)));
            when(discoveryClient.getInstances(CoreService.DISCOVERY.getServiceId())).thenReturn(
                List.of(mock(ServiceInstance.class), mock(ServiceInstance.class)));
            when(discoveryClient.getInstances(CoreService.ZAAS.getServiceId())).thenReturn(
                List.of(mock(ServiceInstance.class), mock(ServiceInstance.class)));
            when(discoveryClient.getInstances(CoreService.API_CATALOG.getServiceId())).thenReturn(
                List.of(mock(ServiceInstance.class)));
        }

        @Test
        void whenEveryServiceReachesExpectedInstanceCount_thenHaLogIsPublishedOnce() {
            healthIndicator.onApplicationEvent(mock(ApplicationReadyEvent.class));

            var builder = new Health.Builder();
            healthIndicator.doHealthCheck(builder);

            verify(apimlLogger, times(1)).log("org.zowe.apiml.common.mediationLayerStartedHA");
        }

        @Test
        void whenHealthCheckedRepeatedly_thenHaLogIsPublishedOnlyOnce() {
            healthIndicator.onApplicationEvent(mock(ApplicationReadyEvent.class));

            healthIndicator.doHealthCheck(new Health.Builder());
            healthIndicator.doHealthCheck(new Health.Builder());
            healthIndicator.doHealthCheck(new Health.Builder());

            verify(apimlLogger, times(1)).log("org.zowe.apiml.common.mediationLayerStartedHA");
        }

        @Test
        void whenApplicationIsNotReady_thenHaLogIsNotPublished() {
            healthIndicator.doHealthCheck(new Health.Builder());

            verify(apimlLogger, never()).log("org.zowe.apiml.common.mediationLayerStartedHA");
        }

        @Test
        void whenCatalogIsNotAvailable_thenHaLogIsNotPublished() {
            when(discoveryClient.getInstances(CoreService.API_CATALOG.getServiceId())).thenReturn(Collections.emptyList());
            healthIndicator.onApplicationEvent(mock(ApplicationReadyEvent.class));

            healthIndicator.doHealthCheck(new Health.Builder());

            verify(apimlLogger, never()).log("org.zowe.apiml.common.mediationLayerStartedHA");
        }

    }

    @Nested
    class GivenDiscoveryServiceUrls {

        private int getExpectedInstanceCount(String discoveryServiceUrls) throws Exception {
            ReflectionTestUtils.setField(healthIndicator, "discoveryServiceUrls", discoveryServiceUrls);
            healthIndicator.afterPropertiesSet();
            return (int) ReflectionTestUtils.getField(healthIndicator, "expectedInstanceCount");
        }

        @Test
        void whenMultipleDiscoveryServicesAreConfigured_thenExpectTheSameCountOfInstances() throws Exception {
            assertEquals(2, getExpectedInstanceCount("https://host1:10011/eureka/,https://host2:10011/eureka/"));
        }

        @Test
        void whenOneDiscoveryServiceIsConfigured_thenExpectOneInstance() throws Exception {
            assertEquals(1, getExpectedInstanceCount("https://host1:10011/eureka/"));
        }

        @Test
        void whenNoDiscoveryServiceIsConfigured_thenExpectOneInstance() throws Exception {
            assertEquals(1, getExpectedInstanceCount(null));
        }

    }

}
