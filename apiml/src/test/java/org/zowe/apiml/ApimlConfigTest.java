/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.cloud.client.discovery.ReactiveDiscoveryClient;
import org.springframework.cloud.commons.util.InetUtils;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import org.zowe.apiml.apicatalog.ApiCatalogServiceAvailableEvent;
import org.zowe.apiml.auth.Authentication;
import org.zowe.apiml.auth.AuthenticationScheme;
import org.zowe.apiml.eurekaservice.client.util.EurekaMetadataParser;
import org.zowe.apiml.registry.client.spring.RegistryFetchProperties;
import org.zowe.apiml.registry.replication.PeerReplicator;
import org.zowe.apiml.registry.ServiceRegistry;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.ServiceInstance;
import org.zowe.apiml.services.ServiceInfo;
import org.zowe.apiml.zaas.security.login.Providers;
import org.zowe.apiml.zaas.security.service.JwtSecurity;
import reactor.test.StepVerifier;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Timer;
import java.util.TimerTask;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ApimlConfigTest {

    private static final String CLIENT_SERVICE_ID = "discoverableclient";

    @Test
    void givenServiceExistInDiscoveryClient_thenReturnServiceInfo() {

        var registry = mock(ServiceRegistry.class);

        when(registry.serviceIds()).thenReturn(List.of(CLIENT_SERVICE_ID));
        var serviceInstance = ServiceInstance.builder()
            .instanceId("hostname:" + CLIENT_SERVICE_ID + ":9090")
            .appName(CLIENT_SERVICE_ID)
            .hostName("hostname")
            .ipAddr("192.168.0.1")
            .port(9090, true)
            .status(InstanceStatus.UP)
            .build();
        when(registry.instances(CLIENT_SERVICE_ID)).thenReturn(List.of(serviceInstance));
        ApimlConfig mc = new ApimlConfig(null, null, null, null, null, null, null);
        var eurekaParser = mock(EurekaMetadataParser.class);
        when(eurekaParser.parseAuthentication(any())).thenReturn(new Authentication(AuthenticationScheme.ZOWE_JWT, "appl"));
        var basicInfoService = mc.basicInfoService(registry, eurekaParser);
        List<ServiceInfo> servicesInfo = basicInfoService.getServicesInfo();


        assertEquals(1, servicesInfo.size());
        assertThat(servicesInfo, contains(
            hasProperty("serviceId", is(CLIENT_SERVICE_ID))
        ));
    }

    @Test
    void givenNoServiceFoundInDiscoveryClient_thenReturnEmptyList() {

        var registry = mock(ServiceRegistry.class);

        when(registry.serviceIds()).thenReturn(Collections.emptyList());

        ApimlConfig mc = new ApimlConfig(null, null, null, null, null, null, null);
        var eurekaParser = mock(EurekaMetadataParser.class);
        var basicInfoService = mc.basicInfoService(registry, eurekaParser);
        List<ServiceInfo> servicesInfo = basicInfoService.getServicesInfo();
        assertThat(servicesInfo, emptyIterable());
    }

    @Test
    void givenIpAddressUnset_whenValidateIpAddress_thenResolveItFromInetUtils() throws Exception {
        var resolvedIp = "1.2.3.4";
        var inetAddressMock = mock(InetAddress.class);
        var inetUtilsMock = mock(InetUtils.class);

        when(inetAddressMock.getHostAddress()).thenReturn(resolvedIp);
        when(inetUtilsMock.findFirstNonLoopbackAddress()).thenReturn(inetAddressMock);

        var mc = new ApimlConfig(null, null, null, null, null, null, inetUtilsMock);
        mc.validateIpAddress();

        assertEquals(resolvedIp, getIpAddress(mc));
    }

    @Test
    void givenIpAddressAlreadySet_whenValidateIpAddress_thenKeepIt() throws Exception {
        var presetIp = "5.6.7.8";
        var inetUtilsMock = mock(InetUtils.class);

        var mc = new ApimlConfig(null, null, null, null, null, null, inetUtilsMock);
        setIpAddress(mc, presetIp);
        mc.validateIpAddress();

        assertEquals(presetIp, getIpAddress(mc));
        verifyNoInteractions(inetUtilsMock);
    }

    private static String getIpAddress(ApimlConfig mc) throws Exception {
        var field = ApimlConfig.class.getDeclaredField("ipAddress");
        field.setAccessible(true);
        return (String) field.get(mc);
    }

    private static void setIpAddress(ApimlConfig mc, String value) throws Exception {
        var field = ApimlConfig.class.getDeclaredField("ipAddress");
        field.setAccessible(true);
        field.set(mc, value);
    }

    // ---------------------------------------------------------------------------------------------------------
    // Modulith self-registration of the core services
    // ---------------------------------------------------------------------------------------------------------

    private static ApimlConfig modulith(ApplicationContext context, ServiceRegistry registry,
                                        ApplicationEventPublisher publisher, RegistryFetchProperties fetchProperties) {
        GatewayEurekaInstanceConfigBean gateway = new GatewayEurekaInstanceConfigBean();
        gateway.setMetadataMap(new java.util.HashMap<>(Map.of(
            "apiml.homePagePath", "/gateway/",
            "apiml.service.title", "API Gateway")));
        CatalogEurekaInstanceConfigBean catalog = new CatalogEurekaInstanceConfigBean();
        catalog.setMetadataMap(new java.util.HashMap<>(Map.of("apiml.service.title", "API Catalog")));
        CachingServiceEurekaInstanceConfigBean caching = new CachingServiceEurekaInstanceConfigBean();
        caching.setMetadataMap(new java.util.HashMap<>());

        ApimlConfig config = new ApimlConfig(context, gateway, catalog, fetchProperties, caching, publisher, null);
        ReflectionTestUtils.setField(config, "https", true);
        ReflectionTestUtils.setField(config, "hostname", "apiml-host");
        ReflectionTestUtils.setField(config, "ipAddress", "10.0.0.7");
        ReflectionTestUtils.setField(config, "gatewayPort", 10010);
        ReflectionTestUtils.setField(config, "discoveryPort", 10011);
        ReflectionTestUtils.setField(config, "isServerAttlsEnabled", false);
        ReflectionTestUtils.setField(config, "externalUrl", "https://gateway.example.com:10010");
        return config;
    }

    @Test
    @DisplayName("on startup all four core services are registered as static, with the discovery service on its own port")
    void createLocalInstancesRegistersAllCoreServices() {
        ApplicationContext context = mock(ApplicationContext.class);
        ServiceRegistry registry = mock(ServiceRegistry.class);
        when(context.getBean(ServiceRegistry.class)).thenReturn(registry);
        Timer timer = mock(Timer.class);
        RegistryFetchProperties fetchProperties = mock(RegistryFetchProperties.class);
        when(fetchProperties.getInstanceInfoReplicationIntervalSeconds()).thenReturn(5);
        ApimlConfig config = modulith(context, registry, mock(ApplicationEventPublisher.class), fetchProperties);
        ReflectionTestUtils.setField(config, "timer", timer);

        config.createLocalInstances();

        org.mockito.ArgumentCaptor<ServiceInstance> captor = org.mockito.ArgumentCaptor.forClass(ServiceInstance.class);
        verify(registry, times(4)).register(captor.capture(),
            eq(org.zowe.apiml.registry.RegistrationKind.STATIC));
        Map<String, ServiceInstance> byApp = new java.util.HashMap<>();
        for (ServiceInstance instance : captor.getAllValues()) {
            byApp.put(instance.appName(), instance);
        }
        assertEquals(4, byApp.size());
        assertEquals(10011, byApp.get("DISCOVERY").port().port(), "the discovery service listens on its own port");
        assertEquals(10010, byApp.get("GATEWAY").port().port());
        assertEquals(10010, byApp.get("APICATALOG").port().port());
        assertEquals(10010, byApp.get("CACHINGSERVICE").port().port());
        assertEquals("https://apiml-host:10011/", byApp.get("DISCOVERY").homePageUrl());
        assertEquals("https://apiml-host:10010/gateway/", byApp.get("GATEWAY").homePageUrl());
        assertFalse(byApp.get("GATEWAY").port().enabled());
        assertTrue(byApp.get("GATEWAY").securePort().enabled());
        assertEquals("10.0.0.7", byApp.get("GATEWAY").ipAddr());
        assertEquals(InstanceStatus.UP, byApp.get("GATEWAY").status());
    }

    @Test
    @DisplayName("over plain HTTP the registered home page URLs use the http scheme and the plain port is enabled")
    void plainHttpRegistrationsUseTheHttpScheme() {
        ApplicationContext context = mock(ApplicationContext.class);
        ServiceRegistry registry = mock(ServiceRegistry.class);
        when(context.getBean(ServiceRegistry.class)).thenReturn(registry);
        ApimlConfig config = modulith(context, registry, mock(ApplicationEventPublisher.class), null);
        ReflectionTestUtils.setField(config, "https", false);

        config.createLocalInstances();

        org.mockito.ArgumentCaptor<ServiceInstance> captor = org.mockito.ArgumentCaptor.forClass(ServiceInstance.class);
        verify(registry, times(4)).register(captor.capture(), any());
        ServiceInstance gateway = captor.getAllValues().stream()
            .filter(instance -> "GATEWAY".equals(instance.appName())).findFirst().orElseThrow();
        assertEquals("http://apiml-host:10010/gateway/", gateway.homePageUrl());
        assertTrue(gateway.port().enabled());
        assertFalse(gateway.securePort().enabled());
    }

    @Test
    @DisplayName("with server AT-TLS enabled the catalog registration advertises CORS for the local and external origin")
    void catalogRegistrationAdvertisesCorsWhenAttlsServerIsEnabled() {
        ApplicationContext context = mock(ApplicationContext.class);
        ServiceRegistry registry = mock(ServiceRegistry.class);
        when(context.getBean(ServiceRegistry.class)).thenReturn(registry);
        ApimlConfig config = modulith(context, registry, mock(ApplicationEventPublisher.class), null);
        ReflectionTestUtils.setField(config, "isServerAttlsEnabled", true);

        config.createLocalInstances();

        org.mockito.ArgumentCaptor<ServiceInstance> captor = org.mockito.ArgumentCaptor.forClass(ServiceInstance.class);
        verify(registry, times(4)).register(captor.capture(), any());
        ServiceInstance catalog = captor.getAllValues().stream()
            .filter(instance -> "APICATALOG".equals(instance.appName())).findFirst().orElseThrow();
        assertEquals("true", catalog.metadata().get("apiml.corsEnabled"));
        assertEquals("https://apiml-host:10010,https://gateway.example.com:10010",
            catalog.metadata().get("apiml.corsAllowedOrigins"));
        assertEquals("https://apiml-host:10010/", catalog.homePageUrl());
    }

    @Test
    @DisplayName("the startup event registers the services and schedules replicated heartbeats for all of them")
    void onApplicationStartSchedulesPeerReplicatedHeartbeats() {
        ApplicationContext context = mock(ApplicationContext.class);
        ServiceRegistry registry = mock(ServiceRegistry.class);
        when(context.getBean(ServiceRegistry.class)).thenReturn(registry);
        PeerReplicator replicator = mock(PeerReplicator.class);
        when(context.getBean(PeerReplicator.class)).thenReturn(replicator);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        RegistryFetchProperties fetchProperties = mock(RegistryFetchProperties.class);
        when(fetchProperties.getInstanceInfoReplicationIntervalSeconds()).thenReturn(5);
        Timer timer = mock(Timer.class);
        ApimlConfig config = modulith(context, registry, publisher, fetchProperties);
        ReflectionTestUtils.setField(config, "timer", timer);

        config.onApplicationStart();

        verify(registry, times(4)).register(any(), any());
        verify(publisher).publishEvent(any(ApiCatalogServiceAvailableEvent.class));
        org.mockito.ArgumentCaptor<TimerTask> task = org.mockito.ArgumentCaptor.forClass(TimerTask.class);
        verify(timer).scheduleAtFixedRate(task.capture(), eq(5000L), eq(5000L));

        task.getValue().run();
        verify(replicator, times(4)).replicateHeartbeat(any(ServiceInstance.class));

        // A registry without a peer replicator yet must not kill the timer.
        when(context.getBean(PeerReplicator.class)).thenThrow(new RuntimeException("not available yet"));
        assertDoesNotThrow(() -> task.getValue().run());
    }

    @Test
    @DisplayName("the periodic JWT init asks z/OSMF to refresh once while it is used and not yet ready")
    void periodicJwtInitDrivesTheZosmfListener() {
        ApplicationContext context = mock(ApplicationContext.class);
        JwtSecurity jwtSecurity = mock(JwtSecurity.class);
        JwtSecurity.ZosmfListener listener = mock(JwtSecurity.ZosmfListener.class);
        Providers providers = mock(Providers.class);
        when(context.getBean(JwtSecurity.class)).thenReturn(jwtSecurity);
        when(context.getBean(Providers.class)).thenReturn(providers);
        when(jwtSecurity.getZosmfListener()).thenReturn(listener);
        when(providers.isZosfmUsed()).thenReturn(true);
        when(listener.isZosmfReady()).thenReturn(false);
        ApimlConfig config = new ApimlConfig(context, null, null, null, null, null, null);

        config.periodicJwtInit();

        verify(listener).onRegistryRefreshed();
    }

    @Test
    @DisplayName("the periodic JWT init does nothing when z/OSMF is already ready or not in use")
    void periodicJwtInitSkipsWhenNotNeeded() {
        ApplicationContext context = mock(ApplicationContext.class);
        JwtSecurity jwtSecurity = mock(JwtSecurity.class);
        JwtSecurity.ZosmfListener listener = mock(JwtSecurity.ZosmfListener.class);
        Providers providers = mock(Providers.class);
        when(context.getBean(JwtSecurity.class)).thenReturn(jwtSecurity);
        when(context.getBean(Providers.class)).thenReturn(providers);
        when(jwtSecurity.getZosmfListener()).thenReturn(listener);

        when(providers.isZosfmUsed()).thenReturn(false);
        new ApimlConfig(context, null, null, null, null, null, null).periodicJwtInit();
        verify(listener, never()).onRegistryRefreshed();

        when(providers.isZosfmUsed()).thenReturn(true);
        when(listener.isZosmfReady()).thenReturn(true);
        new ApimlConfig(context, null, null, null, null, null, null).periodicJwtInit();
        verify(listener, never()).onRegistryRefreshed();
    }

    @Test
    @DisplayName("the reactive discovery client delegates to the local registry discovery client")
    void reactiveDiscoveryClientDelegates() {
        DiscoveryClient delegate = mock(DiscoveryClient.class);
        org.springframework.cloud.client.ServiceInstance springInstance = new org.springframework.cloud.client.DefaultServiceInstance(
            "gateway:1", "gateway", "localhost", 10010, true);
        when(delegate.getInstances("gateway")).thenReturn(List.of(springInstance));
        when(delegate.getServices()).thenReturn(List.of("gateway"));
        when(delegate.description()).thenReturn("local");
        ApimlConfig config = new ApimlConfig(null, null, null, null, null, null, null);

        ReactiveDiscoveryClient reactive = config.registryReactiveDiscoveryClient(delegate);

        assertEquals("Reactive discovery client of local instances", reactive.description());
        StepVerifier.create(reactive.getInstances("gateway"))
            .assertNext(instance -> assertEquals(10010, instance.getPort()))
            .verifyComplete();
        StepVerifier.create(reactive.getServices())
            .expectNext("gateway")
            .verifyComplete();
    }

    @Test
    @DisplayName("the self registration names the gateway instance computed from the configuration")
    void selfRegistrationExposesTheGatewayIdentity() {
        ApplicationContext context = mock(ApplicationContext.class);
        ServiceRegistry registry = mock(ServiceRegistry.class);
        ApimlConfig config = modulith(context, registry, mock(ApplicationEventPublisher.class), null);

        org.zowe.apiml.registry.SelfRegistration self = config.selfRegistration();

        assertEquals("apiml-host:gateway:10010", self.instanceId());
        assertEquals("gateway", self.serviceId());
    }

    // ---------------------------------------------------------------------------------------------------------
    // Tomcat customisations and the filter chain wrapper
    // ---------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("the tomcat factory publishes the servlet context to ServletContextAware listeners")
    @SuppressWarnings("unchecked")
    void tomcatFactoryConfiguresTheServletContext() {
        ApimlConfig config = new ApimlConfig(null, null, null, null, null, null, null);
        org.springframework.web.context.ServletContextAware listener = mock(org.springframework.web.context.ServletContextAware.class);
        org.springframework.boot.tomcat.reactive.TomcatReactiveWebServerFactory factory =
            config.tomcatReactiveWebServerWithFiltersFactory(
                mock(org.springframework.http.server.reactive.HttpHandler.class),
                List.of(),
                mock(ObjectProvider.class), mock(ObjectProvider.class), mock(ObjectProvider.class),
                List.of(listener));

        org.apache.catalina.Context context = mock(org.apache.catalina.Context.class);
        jakarta.servlet.ServletContext servletContext = mock(jakarta.servlet.ServletContext.class);
        when(context.getServletContext()).thenReturn(servletContext);
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(factory, "configureContext", context);

        verify(listener).setServletContext(servletContext);
    }

    @Test
    @DisplayName("ServletWithFilters runs the filters around the adapted servlet and delegates its Servlet API")
    void servletWithFiltersDelegatesToTheAdaptedServlet() throws Exception {
        org.springframework.http.server.reactive.HttpHandler httpHandler =
            mock(org.springframework.http.server.reactive.HttpHandler.class);
        org.springframework.http.server.reactive.TomcatHttpHandlerAdapter servlet =
            mock(org.springframework.http.server.reactive.TomcatHttpHandlerAdapter.class);
        List<String> calls = new ArrayList<>();
        jakarta.servlet.Filter filter = (request, response, chain) -> {
            calls.add("before");
            chain.doFilter(request, response);
            calls.add("after");
        };
        var wrapper = new ApimlConfig.ServletWithFilters(httpHandler, servlet, List.of(filter));

        jakarta.servlet.ServletConfig servletConfig = mock(jakarta.servlet.ServletConfig.class);
        when(servlet.getServletConfig()).thenReturn(servletConfig);
        when(servlet.getServletInfo()).thenReturn("adapted servlet");

        wrapper.init(servletConfig);
        assertEquals(servletConfig, wrapper.getServletConfig());
        assertEquals("adapted servlet", wrapper.getServletInfo());

        jakarta.servlet.ServletRequest request = mock(jakarta.servlet.ServletRequest.class);
        jakarta.servlet.ServletResponse response = mock(jakarta.servlet.ServletResponse.class);
        wrapper.service(request, response);
        verify(servlet).service(request, response);
        assertEquals(List.of("before", "after"), calls);

        wrapper.destroy();
        verify(servlet).destroy();
    }

    @Test
    @DisplayName("a servlet init failure surfaces as an unchecked exception")
    void servletWithFiltersWrapsInitFailures() throws Exception {
        org.springframework.http.server.reactive.TomcatHttpHandlerAdapter servlet =
            mock(org.springframework.http.server.reactive.TomcatHttpHandlerAdapter.class);
        jakarta.servlet.ServletConfig servletConfig = mock(jakarta.servlet.ServletConfig.class);
        org.mockito.Mockito.doThrow(new jakarta.servlet.ServletException("init failed"))
            .when(servlet).init(servletConfig);
        var wrapper = new ApimlConfig.ServletWithFilters(
            mock(org.springframework.http.server.reactive.HttpHandler.class), servlet, List.of());

        RuntimeException thrown = org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class,
            () -> wrapper.init(servletConfig));
        assertNotNull(thrown.getCause());
        assertTrue(thrown.getCause() instanceof jakarta.servlet.ServletException);
    }

}
