/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.swagger;

import org.apache.commons.lang3.tuple.Pair;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.zowe.apiml.registry.model.DiscoveryMetadata;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.zowe.apiml.apicatalog.model.APIContainer;
import org.zowe.apiml.apicatalog.model.APIService;
import org.zowe.apiml.apicatalog.model.CustomStyleConfig;
import org.zowe.apiml.apicatalog.util.ServicesBuilder;
import org.zowe.apiml.product.constants.CoreService;
import org.zowe.apiml.product.gateway.GatewayClient;
import org.zowe.apiml.product.instance.ServiceAddress;
import org.zowe.apiml.product.routing.transform.TransformService;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zowe.apiml.constants.EurekaMetadataDefinition.*;

@ExtendWith(MockitoExtension.class)
class ContainerServiceTest {

    @Nested
    class WhenCalculatingContainerTotals {

        private static final String SERVICE_ID = "service_test_id";

        private DiscoveryClient discoveryClient = mock(DiscoveryClient.class);
        private TransformService transformService = new TransformService(new GatewayClient(ServiceAddress.builder().scheme("https").hostname("localhost").build()));
        private CustomStyleConfig customStyleConfig = new CustomStyleConfig();

        private ServiceInstance serviceInstance1;
        private ServiceInstance serviceInstance2;
        private ContainerService containerService;

        @BeforeEach
        void prepareApplications() {
            serviceInstance1 = ServicesBuilder.createInstance("service1", "demoapp");
            serviceInstance2 = ServicesBuilder.createInstance("service2", "demoapp");

            when(discoveryClient.getInstances("service1")).thenReturn(Collections.singletonList(serviceInstance1));
            when(discoveryClient.getInstances("service2")).thenReturn(Collections.singletonList(serviceInstance2));
            when(discoveryClient.getServices()).thenReturn(Arrays.asList("service1", "service2"));
            containerService = new ContainerService(
                discoveryClient,
                transformService,
                customStyleConfig
            );
        }

        @Nested
        class AndStatusIsInvolved {

            void assertThatContainerHasValidState(APIContainer container, String state, int activeServices) {
                assertNotNull(container);

                assertEquals(state, container.getStatus());
                assertEquals(2, container.getTotalServices().intValue());
                assertEquals(activeServices, container.getActiveServices().intValue());
            }

            @Test
            void givenNoServiceId_getGetContainerById_thenReturnNull() {
                assertNull(containerService.getContainerById(null));
            }

            @Nested
            class GivenAllServicesAreUp {

                @Test
                void containerStatusIsUp() {
                    APIContainer container = containerService.getContainerById("demoapp");
                    assertNotNull(container);

                    assertThatContainerHasValidState(container, "UP", 2);
                }

            }

            @Nested
            class GivenAllServicesAreDown {

                @Test
                void containerStatusIsDown() {
                    serviceInstance1.getMetadata().put(DiscoveryMetadata.INSTANCE_STATUS, InstanceStatus.DOWN.name());
                    serviceInstance2.getMetadata().put(DiscoveryMetadata.INSTANCE_STATUS, InstanceStatus.DOWN.name());

                    APIContainer container = containerService.getContainerById("demoapp");
                    assertNotNull(container);

                    assertThatContainerHasValidState(container, "DOWN", 0);
                }

            }

            @Nested
            class GivenSomeServicesAreDown {
                @Test
                void containerStatusIsWarning() {
                    serviceInstance2.getMetadata().put(DiscoveryMetadata.INSTANCE_STATUS, InstanceStatus.DOWN.name());

                    APIContainer container = containerService.getContainerById("demoapp");
                    assertNotNull(container);

                    assertThatContainerHasValidState(container, "WARNING", 1);
                }
            }

        }

        @Nested
        class GivenMultipleApiIds {

            @Test
            void groupThem() {
                var serviceInstance = ServicesBuilder.createInstance(SERVICE_ID, SERVICE_ID,
                        Pair.of("apiml.apiInfo.api-v1.apiId", "api1"),
                        Pair.of("apiml.apiInfo.api-v1.version", "1.0.0"),
                        Pair.of("apiml.apiInfo.api-v2.apiId", "api2"),
                        Pair.of("apiml.apiInfo.api-v2.version", "2"),
                        Pair.of("apiml.apiInfo.api-v3.apiId", "api3"));
                doReturn(Collections.singletonList(serviceInstance)).when(discoveryClient).getInstances(SERVICE_ID);
                doReturn(Collections.singletonList(SERVICE_ID)).when(discoveryClient).getServices();
                APIContainer apiContainer = containerService.getContainerById(SERVICE_ID);

                APIService apiService = apiContainer.getServices().iterator().next();
                assertNotNull(apiService.getApis());
                assertEquals(3, apiService.getApis().size());
                assertNotNull(apiService.getApis().get("api1 v1.0.0"));
                assertNotNull(apiService.getApis().get("api2 v2"));
                assertNotNull(apiService.getApis().get("default"));
            }

        }

        @Nested
        class AndSsoInvolved {

            @Nested
            class GivenSsoAndNonSsoInstances {

                @Test
                void returnNonSso() {
                    doReturn(Arrays.asList(
                        ServicesBuilder.createInstance(SERVICE_ID, SERVICE_ID, Pair.of(AUTHENTICATION_SCHEME, "bypass")),
                        ServicesBuilder.createInstance(SERVICE_ID, SERVICE_ID, Pair.of(AUTHENTICATION_SCHEME, "zoweJwt"))
                    )).when(discoveryClient).getInstances(SERVICE_ID);
                    doReturn(Collections.singletonList(SERVICE_ID)).when(discoveryClient).getServices();

                    APIContainer apiContainer = containerService.getContainerById(SERVICE_ID);

                    assertFalse(apiContainer.isSso());
                    for (APIService apiService : apiContainer.getServices()) {
                        assertFalse(apiService.isSsoAllInstances());
                    }
                }

            }

            @Nested
            class GivenAllInstancesAreSso {

                @Test
                void returnSso() {
                    ServiceInstance serviceInstance = ServicesBuilder.createInstance(SERVICE_ID, SERVICE_ID, Pair.of(AUTHENTICATION_SCHEME, "zoweJwt"));
                    doReturn(Collections.singletonList(serviceInstance)).when(discoveryClient).getInstances(SERVICE_ID);
                    doReturn(Collections.singletonList(SERVICE_ID)).when(discoveryClient).getServices();
                    APIContainer apiContainer = containerService.getContainerById(SERVICE_ID);

                    assertTrue(apiContainer.isSso());
                    for (APIService apiService : apiContainer.getServices()) {
                        assertTrue(apiService.isSso());
                        assertTrue(apiService.isSsoAllInstances());
                    }
                }

                @Test
                void whenGetService_thenUpdateIt() {
                    containerService = spy(containerService);
                    ServiceInstance serviceInstance = ServicesBuilder.createInstance(SERVICE_ID, SERVICE_ID, Pair.of(AUTHENTICATION_SCHEME, "zoweJwt"));
                    doReturn(Collections.singletonList(serviceInstance)).when(discoveryClient).getInstances(SERVICE_ID);
                    var apiService = containerService.getService(SERVICE_ID);
                    assertNotNull(apiService);
                    assertTrue(apiService.isSso());
                    verify(containerService, times(1)).update(apiService);
                }

            }

        }

        @Nested
        class GivenHideServiceInfo {

            @Test
            void thenSetToApiService() {
                ServiceInstance serviceInstance = ServicesBuilder.createInstance(SERVICE_ID, SERVICE_ID, Pair.of(AUTHENTICATION_SCHEME, "zoweJwt"));
                doReturn(Collections.singletonList(SERVICE_ID)).when(discoveryClient).getServices();
                doReturn(Collections.singletonList(serviceInstance)).when(discoveryClient).getInstances(SERVICE_ID);
                ReflectionTestUtils.setField(containerService, "hideServiceInfo", true);
                APIContainer apiContainer = containerService.getContainerById(SERVICE_ID);
                assertTrue(apiContainer.isHideServiceInfo());
            }

        }

    }

    @Nested
    class MultiTenancy {

        private ContainerService containerService;

        @BeforeEach
        void init() {
            containerService = new ContainerService(
                mock(DiscoveryClient.class),
                new TransformService(new GatewayClient(ServiceAddress.builder().scheme("https").hostname("localhost").build())),
                new CustomStyleConfig()
            );
        }

        private APIService createDto(RegistrationType registrationType) {
            Map<String, String> metadata = new HashMap<>();
            metadata.put(APIML_ID, "apimlId");
            metadata.put(SERVICE_TITLE, "title");
            metadata.put(REGISTRATION_TYPE, registrationType.getValue());
            var service = new DefaultServiceInstance(
                CoreService.GATEWAY.getServiceId() + ":localhost:10010",
                CoreService.GATEWAY.getServiceId(), "localhost", 10010, true, metadata);
            return containerService.createAPIServiceFromInstance(service);
        }

        @Test
        void givenPrimaryInstance_whenCreateDto_thenDoNotUpdateTitle() {
            var dto = createDto(RegistrationType.ADDITIONAL);
            assertEquals("title (apimlId)", dto.getTitle());
            assertEquals("apimlid", dto.getServiceId());
            assertEquals("/apimlid", dto.getBasePath());
        }

        @Test
        void givenPrimaryInstance_whenCreateDto_thenAddApimlIdIntoTitle() {
            var dto = createDto(RegistrationType.PRIMARY);
            assertEquals("title", dto.getTitle());
            assertEquals("gateway", dto.getServiceId());
            assertEquals("/", dto.getBasePath());
        }

    }

    /**
     * An additional gateway registration is registered under the discovery service id {@code gateway} with an
     * {@code apimlId} in its metadata; the catalog rewrites the service id to that apimlId, but the discovery
     * client still only knows the instance under {@code gateway}.
     */
    @Nested
    class GivenAnAdditionalGatewayRegistration {

        private static final String GATEWAY_SERVICE_ID = CoreService.GATEWAY.getServiceId();
        private static final String APIML_ID_VALUE = "apiml2";
        private static final String CATALOG_ID_VALUE = "apiml";
        private static final String ADDITIONAL_INSTANCE_ID = GATEWAY_SERVICE_ID + ":localhost:20010";

        private DiscoveryClient discoveryClient;
        private ContainerService containerService;
        private ServiceInstance primaryGateway;
        private ServiceInstance additionalGateway;

        @BeforeEach
        void setUp() {
            discoveryClient = mock(DiscoveryClient.class);
            containerService = new ContainerService(
                discoveryClient,
                new TransformService(new GatewayClient(ServiceAddress.builder().scheme("https").hostname("localhost").build())),
                new CustomStyleConfig()
            );
            primaryGateway = gatewayInstance(RegistrationType.PRIMARY, "apiml", "gateway:localhost:10010", 10010);
            additionalGateway = gatewayInstance(RegistrationType.ADDITIONAL, APIML_ID_VALUE, ADDITIONAL_INSTANCE_ID, 20010);
            when(discoveryClient.getInstances(GATEWAY_SERVICE_ID))
                .thenReturn(Arrays.asList(primaryGateway, additionalGateway));
            // Discovery only knows the additional registration under the gateway service id.
            lenient().when(discoveryClient.getInstances(APIML_ID_VALUE)).thenReturn(Collections.emptyList());
        }

        private ServiceInstance gatewayInstance(RegistrationType registrationType, String apimlId,
                                                String instanceId, int port) {
            Map<String, String> metadata = new HashMap<>();
            metadata.put(CATALOG_ID, CATALOG_ID_VALUE);
            metadata.put(CATALOG_TITLE, "API Mediation Layer");
            metadata.put(CATALOG_DESCRIPTION, "API Mediation Layer");
            metadata.put(CATALOG_VERSION, "1.0.0");
            metadata.put(SERVICE_TITLE, "API Gateway");
            metadata.put(SERVICE_DESCRIPTION, "API Gateway service");
            metadata.put(REGISTRATION_TYPE, registrationType.getValue());
            metadata.put(APIML_ID, apimlId);
            metadata.put(DiscoveryMetadata.HOME_PAGE_URL, "https://gateway-service:" + port + "/");
            metadata.put(DiscoveryMetadata.INSTANCE_STATUS, InstanceStatus.UP.name());
            return new DefaultServiceInstance(instanceId, GATEWAY_SERVICE_ID, "localhost", port, true, metadata);
        }

        @Nested
        class WhenGettingTheServiceDetails {

            @Test
            void thenTheAdditionalGatewayIsReportedUp() {
                APIService apiService = containerService.getService(APIML_ID_VALUE);

                assertNotNull(apiService);
                assertEquals(APIML_ID_VALUE, apiService.getServiceId());
                assertEquals("/" + APIML_ID_VALUE, apiService.getBasePath());
                assertEquals("UP", apiService.getStatus());
            }

            @Test
            void thenThePrimaryGatewayStaysUp() {
                APIService apiService = containerService.getService(GATEWAY_SERVICE_ID);

                assertNotNull(apiService);
                assertEquals(GATEWAY_SERVICE_ID, apiService.getServiceId());
                assertEquals("UP", apiService.getStatus());
            }

            @Test
            void givenTheAdditionalGatewayIsDown_thenItIsReportedDown() {
                additionalGateway.getMetadata().put(DiscoveryMetadata.INSTANCE_STATUS, InstanceStatus.DOWN.name());

                APIService apiService = containerService.getService(APIML_ID_VALUE);

                assertNotNull(apiService);
                assertEquals(APIML_ID_VALUE, apiService.getServiceId());
                assertEquals("DOWN", apiService.getStatus());
            }

        }

        @Nested
        class WhenListingTheContainer {

            @Test
            void thenTheAdditionalGatewayIsCountedAsActive() {
                when(discoveryClient.getServices()).thenReturn(Collections.singletonList(GATEWAY_SERVICE_ID));

                APIContainer container = containerService.getContainerById(CATALOG_ID_VALUE);

                assertNotNull(container);
                assertEquals(2, container.getTotalServices().intValue());
                assertEquals(2, container.getActiveServices().intValue());
                assertEquals("UP", container.getStatus());
                APIService apiml2 = container.getServices().stream()
                    .filter(service -> APIML_ID_VALUE.equals(service.getServiceId()))
                    .findFirst()
                    .orElse(null);
                assertNotNull(apiml2);
                assertEquals("UP", apiml2.getStatus());
            }

            @Test
            void givenTheAdditionalGatewayIsDown_thenTheContainerIsWarning() {
                additionalGateway.getMetadata().put(DiscoveryMetadata.INSTANCE_STATUS, InstanceStatus.DOWN.name());
                when(discoveryClient.getServices()).thenReturn(Collections.singletonList(GATEWAY_SERVICE_ID));

                APIContainer container = containerService.getContainerById(CATALOG_ID_VALUE);

                assertNotNull(container);
                assertEquals(2, container.getTotalServices().intValue());
                assertEquals(1, container.getActiveServices().intValue());
                assertEquals("WARNING", container.getStatus());
                APIService apiml2 = container.getServices().stream()
                    .filter(service -> APIML_ID_VALUE.equals(service.getServiceId()))
                    .findFirst()
                    .orElse(null);
                assertNotNull(apiml2);
                assertEquals("DOWN", apiml2.getStatus());
            }

        }

    }

}
