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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;
import org.zowe.apiml.config.AdditionalRegistration;
import org.zowe.apiml.gateway.filters.proxyheaders.AdditionalRegistrationGatewayRegistry;
import org.zowe.apiml.registry.client.HttpRegistryTransport;
import org.zowe.apiml.registry.client.RegistryClient;
import org.zowe.apiml.registry.client.spring.HealthStatusSource;
import org.zowe.apiml.registry.client.spring.RegistryClientAutoConfiguration;
import org.zowe.apiml.registry.client.spring.RegistryClientLifecycle;
import org.zowe.apiml.registry.client.spring.RegistryFetchProperties;
import org.zowe.apiml.registry.client.spring.RegistryInstanceProperties;
import org.zowe.apiml.registry.model.ServiceInstance;

import javax.net.ssl.SSLContext;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GatewayRegistrationConfigTest {

    @Test
    void primaryRegistrationKeepsTheNodeAddressBehindALoadBalancer() {
        new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(RegistryClientAutoConfiguration.class))
            .withUserConfiguration(GatewayRegistrationConfig.class)
            .withInitializer(context -> context.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance()))
            .withBean(AdditionalRegistrationGatewayRegistry.class)
            .withPropertyValues(
                "spring.application.name=gateway",
                "server.port=10010",
                "apiml.registry.client.registerWithEureka=false",
                "apiml.registry.client.fetchRegistry=false",
                "apiml.registry.instance.hostname=gateway-1",
                "apiml.service.externalUrl=https://public.example.com")
            .run(context -> {
                ServiceInstance instance = context.getBean("selfServiceInstance", ServiceInstance.class);
                assertEquals("gateway-1", instance.hostName());
                assertEquals(10010, instance.port().port());
                assertEquals("gateway-1:gateway:10010", instance.instanceId());
            });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void additionalRegistrationUsesExternalAddressAndPreservesGatewayIdentity(boolean modulith) throws Exception {
        ServiceInstance gateway = gatewayInstance().toBuilder()
            .port(10010, false)
            .securePort(10010, true)
            .homePageUrl("https://localhost:10010/")
            .metadata(Map.of("apiml.service.apimlId", "cluster", "swaggerUrl", "https://localhost:10010/docs"))
            .build();
        var override = emptyOverrideProvider();
        if (modulith) {
            doReturn(gateway).when(override).getIfAvailable(any());
        }
        var registry = mock(AdditionalRegistrationGatewayRegistry.class);
        var registration = AdditionalRegistration.builder().discoveryServiceUrls("https://other:10011/eureka").build();
        new GatewayRegistrationConfig().additionalRegistrations(
            List.of(registration), modulith ? gatewayInstance() : gateway, override,
            new RegistryFetchProperties(), new RegistryInstanceProperties(), registry, event -> { },
            emptyHealthProvider(), sslContextProvider(), true, false,
            "https://public.example.com");

        var captured = ArgumentCaptor.forClass(RegistryClient.class);
        verify(registry).watch(captured.capture());
        ServiceInstance additional = captured.getValue().self();
        assertEquals(gateway.instanceId(), additional.instanceId());
        assertEquals("public.example.com", additional.hostName());
        assertEquals(443, additional.securePort().port());
        assertTrue(additional.securePort().enabled());
        assertEquals("https://public.example.com/", additional.homePageUrl());
        assertEquals("https://public.example.com/docs", additional.metadata().get("swaggerUrl"));
        assertEquals("cluster", additional.metadata().get("apiml.service.apimlId"));
        assertEquals("additional", additional.metadata().get("apiml.registrationType"));
        assertEquals("localhost", gateway.hostName());
    }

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
            "");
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
    @DisplayName("with TLS verification off the additional registration sends none of this API ML's credentials")
    void additionalRegistrationWithoutEmbeddedCredentialsSendsNoAuthorization() throws Exception {
        AdditionalRegistration configured = AdditionalRegistration.builder()
            .discoveryServiceUrls("https://another-apiml-1:10011/eureka, https://another-apiml-2:10011/eureka")
            .build();
        AdditionalRegistrationGatewayRegistry gatewayRegistry = mock(AdditionalRegistrationGatewayRegistry.class);

        var holder = additionalRegistrations(
            List.of(configured), gatewayInstance(), gatewayRegistry, false, false);

        assertEquals(1, holder.count());
        verify(gatewayRegistry).watch(any(RegistryClient.class));
        assertThat(authorizationHeaders(holder)).containsOnlyNulls();
    }

    @Test
    @DisplayName("an additional registration authenticates only with credentials embedded in its own URL")
    void additionalRegistrationUsesCredentialsFromItsOwnUrlOnly() throws Exception {
        AdditionalRegistration configured = AdditionalRegistration.builder()
            .discoveryServiceUrls("https://foreign:foreign-secret@another-apiml-1:10011/eureka, "
                + "https://another-apiml-2:10011/eureka")
            .build();
        AdditionalRegistrationGatewayRegistry gatewayRegistry = mock(AdditionalRegistrationGatewayRegistry.class);

        var holder = additionalRegistrations(
            List.of(configured), gatewayInstance(), gatewayRegistry, false, false);

        assertEquals(1, holder.count());
        var expected = "Basic " + Base64.getEncoder()
            .encodeToString("foreign:foreign-secret".getBytes(StandardCharsets.UTF_8));
        assertThat(authorizationHeaders(holder)).containsExactly(expected, null);
    }

    @SuppressWarnings("unchecked")
    private static List<String> authorizationHeaders(GatewayRegistrationConfig.AdditionalRegistrations holder) {
        var lifecycles = (List<RegistryClientLifecycle>) ReflectionTestUtils.getField(holder, "lifecycles");
        var client = (RegistryClient) ReflectionTestUtils.getField(lifecycles.get(0), "client");
        var transport = (HttpRegistryTransport) ReflectionTestUtils.getField(client, "transport");
        return (List<String>) ReflectionTestUtils.invokeMethod(transport, "authorizationHeaders");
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
