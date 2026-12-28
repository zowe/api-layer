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

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.cloud.commons.util.InetUtils;
import org.springframework.core.env.Environment;
import org.zowe.apiml.config.AdditionalRegistration;
import org.zowe.apiml.gateway.filters.proxyheaders.AdditionalRegistrationGatewayRegistry;
import org.zowe.apiml.registry.client.RegistryClient;
import org.zowe.apiml.registry.client.spring.HealthStatusSource;
import org.zowe.apiml.registry.client.spring.RegistryFetchProperties;
import org.zowe.apiml.registry.client.spring.RegistryInstanceProperties;
import org.zowe.apiml.registry.model.ServiceInstance;

import javax.net.ssl.SSLContext;
import java.util.List;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The Gateway's own registrations. The primary one advertises {@code apiml.service.externalUrl} instead of the
 * bound address; every additional one gets its own client, its own transport and its own lifecycle, and is
 * skipped - with a warning - when it has no discovery service URLs to talk to.
 */
class GatewayRegistrationConfigTest {

    private static ObjectProvider<InetUtils> inetUtilsProvider(InetUtils inetUtils) {
        @SuppressWarnings("unchecked")
        ObjectProvider<InetUtils> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable(any())).thenReturn(inetUtils);
        return provider;
    }

    private static InetUtils inetUtils(String hostname, String ip) {
        InetUtils inetUtils = mock(InetUtils.class);
        InetUtils.HostInfo hostInfo = mock(InetUtils.HostInfo.class);
        when(hostInfo.getHostname()).thenReturn(hostname);
        when(hostInfo.getIpAddress()).thenReturn(ip);
        when(inetUtils.findFirstNonLoopbackHostInfo()).thenReturn(hostInfo);
        return inetUtils;
    }

    private static Environment environment() {
        Environment environment = mock(Environment.class);
        when(environment.getProperty("spring.application.name")).thenReturn("gateway");
        return environment;
    }

    @Test
    @DisplayName("the primary registration advertises the external URL as host and port")
    void selfServiceInstanceUsesTheExternalUrl() {
        RegistryInstanceProperties config = new RegistryInstanceProperties();
        config.setHealthCheckUrlPath("/gateway/health");
        config.setNonSecurePort(443);
        config.setSecurePort(443);
        config.setSecurePortEnabled(true);

        ServiceInstance instance = new GatewayRegistrationConfig().selfServiceInstance(
            config, environment(), inetUtilsProvider(inetUtils("localhost", "127.0.0.1")),
            "https://apiml.example.com:443");

        assertEquals("apiml.example.com", instance.hostName());
        assertEquals("GATEWAY", instance.appName());
        assertEquals(443, instance.port().port());
        assertEquals("https://apiml.example.com:443/", instance.homePageUrl());
        assertEquals("http://apiml.example.com:443/gateway/health", instance.healthCheckUrl());
        assertEquals("apiml.example.com:gateway:443", instance.instanceId());
    }

    @Test
    @DisplayName("without an external URL the registration uses the address resolved by the configured InetUtils")
    void selfServiceInstanceUsesTheResolvedAddressWithoutExternalUrl() {
        RegistryInstanceProperties config = new RegistryInstanceProperties();
        config.setNonSecurePort(10010);

        ServiceInstance instance = new GatewayRegistrationConfig().selfServiceInstance(
            config, environment(), inetUtilsProvider(inetUtils("gateway-host", "10.0.0.5")), null);

        assertEquals("gateway-host", instance.hostName());
        assertEquals("10.0.0.5", instance.ipAddr());
        assertEquals("GATEWAY", instance.appName());
        assertEquals(10010, instance.port().port());
        assertEquals("gateway-host:gateway:10010", instance.instanceId());
    }

    @Test
    @DisplayName("with no InetUtils bean in the context a default one is constructed and still resolves a host")
    void selfServiceInstanceFallsBackToADefaultInetUtils() {
        RegistryInstanceProperties config = new RegistryInstanceProperties();
        ObjectProvider<InetUtils> empty = new DefaultListableBeanFactory().getBeanProvider(InetUtils.class);

        ServiceInstance instance = new GatewayRegistrationConfig().selfServiceInstance(
            config, environment(), empty, null);

        assertNotNull(instance.hostName());
        assertEquals("GATEWAY", instance.appName());
        assertNotNull(instance.ipAddr());
    }

    // ---------------------------------------------------------------------------------------------------------
    // Additional registrations
    // ---------------------------------------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private static ObjectProvider<ServiceInstance> emptyOverrideProvider() {
        ObjectProvider<ServiceInstance> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable(any())).thenAnswer(invocation -> {
            Supplier<ServiceInstance> supplier = invocation.getArgument(0);
            return supplier.get();
        });
        return provider;
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<HealthStatusSource> emptyHealthProvider() {
        ObjectProvider<HealthStatusSource> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        return provider;
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<SSLContext> sslContextProvider() throws Exception {
        ObjectProvider<SSLContext> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(SSLContext.getDefault());
        return provider;
    }

    private static GatewayRegistrationConfig.AdditionalRegistrations additionalRegistrations(
        List<AdditionalRegistration> registrations,
        ServiceInstance selfServiceInstance,
        AdditionalRegistrationGatewayRegistry gatewayRegistry,
        boolean verifyCertificates,
        boolean nonStrictVerify
    ) throws Exception {
        RegistryFetchProperties primaryConfig = new RegistryFetchProperties();
        RegistryInstanceProperties instanceConfig = new RegistryInstanceProperties();
        instanceConfig.setLeaseRenewalIntervalInSeconds(3600);

        return new GatewayRegistrationConfig().additionalRegistrations(
            registrations,
            selfServiceInstance,
            emptyOverrideProvider(),
            primaryConfig,
            instanceConfig,
            gatewayRegistry,
            event -> { },
            emptyHealthProvider(),
            sslContextProvider(),
            verifyCertificates,
            nonStrictVerify,
            "eureka",
            "password");
    }

    private static ServiceInstance gatewayInstance() {
        return ServiceInstance.builder()
            .instanceId("localhost:gateway:10010")
            .appName("gateway")
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(10010, true)
            .status(org.zowe.apiml.registry.model.InstanceStatus.STARTING)
            .build();
    }

    @Test
    @DisplayName("a registration with discovery URLs gets a lifecycle that watches the registry, and an empty list gets none")
    void additionalRegistrationsSkipEntriesWithoutUrls() throws Exception {
        AdditionalRegistration configured = AdditionalRegistration.builder()
            .discoveryServiceUrls("https://another-apiml-1:10011/eureka")
            .build();
        AdditionalRegistration withoutUrls = AdditionalRegistration.builder().discoveryServiceUrls("   ").build();
        AdditionalRegistrationGatewayRegistry gatewayRegistry = mock(AdditionalRegistrationGatewayRegistry.class);

        var holder = additionalRegistrations(
            List.of(configured, withoutUrls), gatewayInstance(), gatewayRegistry, true, false);

        assertEquals(1, holder.count(), "the entry without URLs must be skipped, not registered nowhere");
        verify(gatewayRegistry, times(1)).watch(any(RegistryClient.class));
    }

    @Test
    @DisplayName("an additional registration is skipped entirely when none of its entries carries a URL")
    void additionalRegistrationsWithNoUrlsWatchNothing() throws Exception {
        AdditionalRegistrationGatewayRegistry gatewayRegistry = mock(AdditionalRegistrationGatewayRegistry.class);

        var holder = additionalRegistrations(
            List.of(AdditionalRegistration.builder().build()), gatewayInstance(), gatewayRegistry, true, false);

        assertEquals(0, holder.count());
        verify(gatewayRegistry, never()).watch(any());
    }

    @Test
    @DisplayName("with TLS verification off the registration still gets its own client with credentials embedded")
    void additionalRegistrationWithEmbeddedCredentials() throws Exception {
        AdditionalRegistration configured = AdditionalRegistration.builder()
            .discoveryServiceUrls("https://another-apiml-1:10011/eureka, https://another-apiml-2:10011/eureka")
            .build();
        AdditionalRegistrationGatewayRegistry gatewayRegistry = mock(AdditionalRegistrationGatewayRegistry.class);

        var holder = additionalRegistrations(
            List.of(configured), gatewayInstance(), gatewayRegistry, false, false);

        assertEquals(1, holder.count());
        verify(gatewayRegistry).watch(any(RegistryClient.class));
    }

    @Test
    @DisplayName("with non-strict verification the client is still created with the secure SSL context")
    void additionalRegistrationWithNonStrictVerification() throws Exception {
        AdditionalRegistration configured = AdditionalRegistration.builder()
            .discoveryServiceUrls("https://another-apiml-1:10011/eureka")
            .build();
        AdditionalRegistrationGatewayRegistry gatewayRegistry = mock(AdditionalRegistrationGatewayRegistry.class);

        var holder = additionalRegistrations(
            List.of(configured), gatewayInstance(), gatewayRegistry, true, true);

        assertEquals(1, holder.count());
        verify(gatewayRegistry).watch(any(RegistryClient.class));
    }

    // ---------------------------------------------------------------------------------------------------------
    // Route overrides
    // ---------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("an empty route list keeps the primary's routes, just like an absent one")
    void emptyRoutesKeepThePrimaryRoutes() {
        ServiceInstance primary = ServiceInstance.builder()
            .instanceId("localhost:gateway:10010")
            .appName("gateway")
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(10010, true)
            .metadata(new java.util.LinkedHashMap<>(java.util.Map.of(
                "apiml.routes.0.gatewayUrl", "/api/v1",
                "apiml.routes.0.serviceUrl", "/service/api/v1")))
            .build();
        AdditionalRegistration registration = AdditionalRegistration.builder()
            .discoveryServiceUrls("https://another-apiml-1:10011/eureka")
            .routes(List.of())
            .build();

        ServiceInstance additional = GatewayRegistrationConfig.forAdditionalRegistration(primary, registration);

        assertEquals("/api/v1", additional.metadata().get("apiml.routes.0.gatewayUrl"));
        assertEquals("additional", additional.metadata().get("apiml.registrationType"));
    }

    @Test
    @DisplayName("route overrides remove only keys that are route gateway/service URLs, keeping other route metadata")
    void routeOverridesOnlyRemoveRouteUrlKeys() {
        ServiceInstance primary = ServiceInstance.builder()
            .instanceId("localhost:gateway:10010")
            .appName("gateway")
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(10010, true)
            .metadata(new java.util.LinkedHashMap<>(java.util.Map.of(
                "apiml.routes.0.gatewayUrl", "/api/v1",
                "apiml.routes.0.serviceUrl", "/service/api/v1",
                "apiml.routes.0.other", "/keep-me",
                "apiml.other", "/also-keep")))
            .build();
        AdditionalRegistration registration = AdditionalRegistration.builder()
            .discoveryServiceUrls("https://another-apiml-1:10011/eureka")
            .routes(List.of(new AdditionalRegistration.Route("/", "/")))
            .build();

        ServiceInstance additional = GatewayRegistrationConfig.forAdditionalRegistration(primary, registration);

        assertEquals("/", additional.metadata().get("apiml.routes.0.gatewayUrl"));
        assertEquals("/", additional.metadata().get("apiml.routes.0.serviceUrl"));
        assertEquals("/keep-me", additional.metadata().get("apiml.routes.0.other"));
        assertEquals("/also-keep", additional.metadata().get("apiml.other"));
        assertEquals("/api/v1", primary.metadata().get("apiml.routes.0.gatewayUrl"),
            "the primary's metadata must not be mutated");
    }

}
