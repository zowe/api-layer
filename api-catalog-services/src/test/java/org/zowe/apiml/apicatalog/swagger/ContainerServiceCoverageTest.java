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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.test.util.ReflectionTestUtils;
import org.zowe.apiml.apicatalog.model.APIContainer;
import org.zowe.apiml.apicatalog.model.APIService;
import org.zowe.apiml.apicatalog.model.CustomStyleConfig;
import org.zowe.apiml.product.routing.ServiceType;
import org.zowe.apiml.product.routing.transform.TransformService;
import org.zowe.apiml.product.routing.transform.URLTransformationException;
import org.zowe.apiml.registry.model.DiscoveryMetadata;

import java.net.URI;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.zowe.apiml.constants.EurekaMetadataDefinition.CATALOG_ID;
import static org.zowe.apiml.constants.EurekaMetadataDefinition.ROUTES;
import static org.zowe.apiml.constants.EurekaMetadataDefinition.SERVICE_TITLE;

/**
 * The remaining paths of the catalog's container builder: listing products, the home page / API base path
 * fallbacks when URL transformation fails, and containers with no services or no custom style.
 */
class ContainerServiceCoverageTest {

    private DiscoveryClient discoveryClient;
    private TransformService transformService;
    private ContainerService containerService;

    @BeforeEach
    void setUp() {
        discoveryClient = mock(DiscoveryClient.class);
        transformService = mock(TransformService.class);
        containerService = new ContainerService(discoveryClient, transformService, new CustomStyleConfig());
    }

    private static ServiceInstance instance(String serviceId, Map<String, String> metadata) {
        return new DefaultServiceInstance(serviceId + ":1", serviceId, "localhost", 8080, true, metadata);
    }

    private static Map<String, String> metadata() {
        Map<String, String> metadata = new HashMap<>();
        metadata.put(CATALOG_ID, "product");
        metadata.put(SERVICE_TITLE, "Title");
        metadata.put(DiscoveryMetadata.HOME_PAGE_URL, "https://localhost:8080/service/");
        metadata.put(ROUTES + ".0.gatewayUrl", "/service");
        metadata.put(ROUTES + ".0.serviceUrl", "/service");
        metadata.put(DiscoveryMetadata.INSTANCE_STATUS, "UP");
        return metadata;
    }

    @Test
    @DisplayName("all containers lists one per distinct product family and skips instances without one")
    void getAllContainersGroupsByProductFamily() throws Exception {
        ServiceInstance withProduct = instance("service", metadata());
        Map<String, String> noProduct = metadata();
        noProduct.remove(CATALOG_ID);
        when(discoveryClient.getServices()).thenReturn(List.of("service", "other"));
        when(discoveryClient.getInstances("service")).thenReturn(List.of(withProduct));
        when(discoveryClient.getInstances("other")).thenReturn(List.of(instance("other", noProduct)));
        when(transformService.transformURL(eq(ServiceType.UI), anyString(), anyString(), any(), anyBoolean()))
            .thenAnswer(invocation -> invocation.getArgument(2));
        when(transformService.retrieveApiBasePath(anyString(), anyString(), any()))
            .thenReturn("/service/api");

        var containers = containerService.getAllContainers();

        assertEquals(1, containers.size());
        assertEquals("product", containers.iterator().next().getId());
    }

    @Test
    @DisplayName("a failing URL transformation keeps the advertised home page and still builds the service")
    void failingHomePageTransformationFallsBackToTheAdvertisedUrl() throws Exception {
        when(transformService.transformURL(eq(ServiceType.UI), anyString(), anyString(), any(), anyBoolean()))
            .thenThrow(new URLTransformationException("not routable"));
        when(transformService.retrieveApiBasePath(anyString(), anyString(), any()))
            .thenThrow(new URLTransformationException("no base path"));

        APIService service = containerService.createAPIServiceFromInstance(instance("service", metadata()));

        assertEquals("https://localhost:8080/service/", service.getHomePageUrl());
        assertEquals("", service.getBasePath());
        assertEquals("service", service.getServiceId());
        assertEquals("Title", service.getTitle());
    }

    @Test
    @DisplayName("for a core API ML service a failing homepage transformation is not logged as a user error")
    void transformationFailureOfACoreServiceIsSilent() throws Exception {
        when(transformService.transformURL(eq(ServiceType.UI), eq("gateway"), anyString(), any(), anyBoolean()))
            .thenThrow(new URLTransformationException("no gateway client yet"));
        when(transformService.retrieveApiBasePath(eq("gateway"), anyString(), any()))
            .thenReturn("/gateway");

        APIService service = containerService.createAPIServiceFromInstance(instance("gateway", metadata()));

        assertEquals("/", service.getBasePath());
        assertEquals("https://localhost:8080/service/", service.getHomePageUrl());
    }

    @Test
    @DisplayName("a successful URL transformation is used for the home page")
    void successfulTransformationIsAdvertised() throws Exception {
        when(transformService.transformURL(eq(ServiceType.UI), eq("service"), anyString(), any(), anyBoolean()))
            .thenReturn("https://gateway.example.com/service/");
        when(transformService.retrieveApiBasePath(eq("service"), anyString(), any()))
            .thenReturn("/service/api");

        APIService service = containerService.createAPIServiceFromInstance(instance("service", metadata()));

        assertEquals("https://gateway.example.com/service/", service.getHomePageUrl());
        assertEquals("/service/api", service.getBasePath());
    }

    @Test
    @DisplayName("an explicit apiml.apiBasePath metadata entry wins over the computed base path")
    void explicitApiBasePathWins() throws Exception {
        Map<String, String> metadata = metadata();
        metadata.put("apiml.apiBasePath", "/custom/base");
        when(transformService.transformURL(eq(ServiceType.UI), anyString(), anyString(), any(), anyBoolean()))
            .thenAnswer(invocation -> invocation.getArgument(2));

        APIService service = containerService.createAPIServiceFromInstance(instance("service", metadata));

        assertEquals("/custom/base", service.getBasePath());
        verify(transformService, never()).retrieveApiBasePath(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("an instance without metadata is assumed up and falls back to its URI as home page")
    void instanceWithoutMetadataFallsBackToItsUri() {
        ServiceInstance bare = mock(ServiceInstance.class);
        when(bare.getMetadata()).thenReturn(null);
        when(bare.getUri()).thenReturn(URI.create("https://localhost:8080/bare"));

        assertEquals(true, ReflectionTestUtils.invokeMethod(containerService, "isUp", bare));
        assertEquals("https://localhost:8080/bare",
            ReflectionTestUtils.invokeMethod(containerService, "getHomePageUrl", bare));
    }

    @Test
    @DisplayName("an instance with a blank advertised home page falls back to its URI")
    void blankHomePageFallsBackToTheUri() {
        Map<String, String> metadata = new HashMap<>();
        metadata.put(DiscoveryMetadata.HOME_PAGE_URL, "   ");
        ServiceInstance blank = mock(ServiceInstance.class);
        when(blank.getMetadata()).thenReturn(metadata);
        when(blank.getUri()).thenReturn(URI.create("https://localhost:8080/blank"));

        assertEquals("https://localhost:8080/blank",
            ReflectionTestUtils.invokeMethod(containerService, "getHomePageUrl", blank));
    }

    @Test
    @DisplayName("a container without services is reported DOWN with zero totals and no SSO")
    void containerWithoutServicesIsDown() {
        APIContainer container = new APIContainer();

        containerService.calculateContainerServiceValues(container);

        assertNotNull(container.getServices());
        assertTrue(container.getServices().isEmpty());
        assertEquals("DOWN", container.getStatus());
        assertEquals(0, container.getTotalServices());
        assertEquals(0, container.getActiveServices());
        assertFalse(container.isSso());
    }

    @Test
    @DisplayName("without custom style configuration the container keeps no style config")
    void containerWithoutCustomStyleKeepsNone() throws Exception {
        when(transformService.transformURL(eq(ServiceType.UI), anyString(), anyString(), any(), anyBoolean()))
            .thenAnswer(invocation -> invocation.getArgument(2));
        when(transformService.retrieveApiBasePath(anyString(), anyString(), any())).thenReturn("/service");
        ServiceInstance instance = instance("service", metadata());
        when(discoveryClient.getServices()).thenReturn(Collections.singletonList("service"));
        when(discoveryClient.getInstances("service")).thenReturn(Collections.singletonList(instance));
        ContainerService plain = new ContainerService(discoveryClient, transformService, null);

        APIContainer container = plain.getContainerById("product");

        assertNotNull(container);
        assertNull(container.getCustomStyleConfig());
    }

    @Test
    @DisplayName("a container with no matching instances is unknown")
    void unknownProductFamilyIsNull() {
        when(discoveryClient.getServices()).thenReturn(Collections.singletonList("service"));
        when(discoveryClient.getInstances("service")).thenReturn(Collections.emptyList());

        assertNull(containerService.getContainerById("nosuchfamily"));
    }

    @Test
    @DisplayName("building a container from no instances yields null")
    void createNewContainerFromNoInstancesIsNull() {
        assertNull(ReflectionTestUtils.invokeMethod(containerService, "createNewContainerFromService",
            "family", new ServiceInstance[0]));
    }

    @Test
    @DisplayName("an instance whose API info cannot be parsed still yields a service")
    void unparseableApiInfoIsIgnored() throws Exception {
        Map<String, String> metadata = metadata();
        metadata.put("apiml.apiInfo.v1.version", "not-a-semver");
        metadata.put("apiml.apiInfo.v1.apiId", "bad");
        when(transformService.transformURL(eq(ServiceType.UI), anyString(), anyString(), any(), anyBoolean()))
            .thenAnswer(invocation -> invocation.getArgument(2));
        when(transformService.retrieveApiBasePath(anyString(), anyString(), any())).thenReturn("/service");

        APIService service = containerService.createAPIServiceFromInstance(instance("service", metadata));

        assertNotNull(service);
    }

    @Test
    @DisplayName("a service whose instances are all gone is updated to DOWN")
    void updateWithNoInstancesMarksTheServiceDown() {
        APIService service = rawService("gone");
        when(discoveryClient.getInstances("gone")).thenReturn(List.of());

        assertFalse(containerService.update(service));
        assertEquals("DOWN", service.getStatus());
    }

    private static APIService rawService(String serviceId) {
        return new APIService.Builder(serviceId).title("Gone").build();
    }

    @Test
    @DisplayName("a service is up when at least one instance is up, and SSO only when all are")
    void updateEvaluatesStatusAndSsoAcrossInstances() throws Exception {
        APIService service = rawService("mixed");
        Map<String, String> down = metadata();
        down.put(DiscoveryMetadata.INSTANCE_STATUS, "DOWN");
        Map<String, String> up = metadata();
        when(discoveryClient.getInstances("mixed")).thenReturn(List.of(
            instance("mixed", down), instance("mixed", up)));
        when(transformService.transformURL(eq(ServiceType.UI), anyString(), anyString(), any(), anyBoolean()))
            .thenAnswer(invocation -> invocation.getArgument(2));

        assertTrue(containerService.update(service));
        assertEquals("UP", service.getStatus());
        assertFalse(service.isSsoAllInstances());
    }

    @Test
    @DisplayName("getService returns null when no instance advertises the service")
    void getServiceOfUnknownInstanceIsNull() {
        when(discoveryClient.getServices()).thenReturn(List.of());
        when(discoveryClient.getInstances("unknown")).thenReturn(List.of());

        assertNull(containerService.getService("unknown"));
    }

}
