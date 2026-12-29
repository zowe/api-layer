/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.discovery.registry;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.cloud.commons.util.InetUtils;
import org.springframework.context.ApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;
import org.mockito.ArgumentCaptor;
import org.zowe.apiml.discovery.staticdef.StaticServicesRegistrationService;
import org.zowe.apiml.product.service.ServiceStartupEventHandler;
import org.zowe.apiml.registry.InMemoryServiceRegistry;
import org.zowe.apiml.registry.RegistrySettings;
import org.zowe.apiml.registry.ServiceRegistry;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RegistryLifecycleTest {

    private static final long NOW = 1_700_000_000_000L;

    private ApplicationContext applicationContext;
    private InMemoryServiceRegistry registry;
    private StaticServicesRegistrationService staticServicesRegistrationService;
    private ServiceStartupEventHandler startupEventHandler;
    private ObjectProvider<InetUtils> inetUtilsProvider;
    private InetUtils inetUtils;
    private InetUtils.HostInfo hostInfo;
    private RegistryLifecycle lifecycle;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        applicationContext = mock(ApplicationContext.class);
        registry = new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), () -> NOW);
        staticServicesRegistrationService = mock(StaticServicesRegistrationService.class);
        startupEventHandler = mock(ServiceStartupEventHandler.class);
        inetUtilsProvider = mock(ObjectProvider.class);
        inetUtils = mock(InetUtils.class);
        hostInfo = mock(InetUtils.HostInfo.class);
        when(inetUtils.findFirstNonLoopbackHostInfo()).thenReturn(hostInfo);
        when(hostInfo.getIpAddress()).thenReturn("10.1.2.3");
        when(inetUtilsProvider.getIfAvailable(any())).thenReturn(inetUtils);

        lifecycle = new RegistryLifecycle(
            applicationContext,
            registry,
            staticServicesRegistrationService,
            startupEventHandler,
            inetUtilsProvider);
        ReflectionTestUtils.setField(lifecycle, "serviceId", "discovery");
        ReflectionTestUtils.setField(lifecycle, "hostname", "localhost");
        ReflectionTestUtils.setField(lifecycle, "port", 10011);
        ReflectionTestUtils.setField(lifecycle, "sslEnabled", true);
        ReflectionTestUtils.setField(lifecycle, "configuredIpAddress", null);
    }

    @Test
    @DisplayName("self-registration succeeds when apiml.registry.instance.ipAddress is unset and resolves a non-blank IP")
    void registrationSucceedsWithResolvedIpAddressWhenIpAddressIsUnset() {
        lifecycle.onApplicationEvent(mock(ApplicationReadyEvent.class));

        Optional<ServiceInstance> self = registry.instance("DISCOVERY", "localhost:discovery:10011");
        assertTrue(self.isPresent(), "the Discovery Service must be registered in its own registry");
        assertEquals(0, registry.expectedClientsSendingRenews());
        assertEquals("10.1.2.3", self.get().ipAddr());
        assertNotNull(self.get().ipAddr());
        verify(staticServicesRegistrationService).registerServices();
    }

    @Test
    @DisplayName("a blank apiml.registry.instance.ipAddress falls back to the resolved address")
    void registrationFallsBackWhenConfiguredIpAddressIsBlank() {
        ReflectionTestUtils.setField(lifecycle, "configuredIpAddress", "   ");

        lifecycle.onApplicationEvent(mock(ApplicationReadyEvent.class));

        Optional<ServiceInstance> self = registry.instance("DISCOVERY", "localhost:discovery:10011");
        assertTrue(self.isPresent());
        assertEquals("10.1.2.3", self.get().ipAddr());
    }

    @Test
    @DisplayName("an explicit apiml.registry.instance.ipAddress override is kept and no lookup is performed")
    void explicitIpAddressOverrideIsKept() {
        ReflectionTestUtils.setField(lifecycle, "configuredIpAddress", "192.168.10.20");

        lifecycle.onApplicationEvent(mock(ApplicationReadyEvent.class));

        Optional<ServiceInstance> self = registry.instance("DISCOVERY", "localhost:discovery:10011");
        assertTrue(self.isPresent());
        assertEquals("192.168.10.20", self.get().ipAddr());
        verify(inetUtils, never()).findFirstNonLoopbackHostInfo();
    }

    @Test
    @DisplayName("a blank resolved address falls back to loopback so the registry never rejects self-registration")
    void blankResolvedAddressFallsBackToLoopback() {
        when(hostInfo.getIpAddress()).thenReturn(" ");

        lifecycle.onApplicationEvent(mock(ApplicationReadyEvent.class));

        Optional<ServiceInstance> self = registry.instance("DISCOVERY", "localhost:discovery:10011");
        assertTrue(self.isPresent());
        assertEquals("127.0.0.1", self.get().ipAddr());
    }

    @Test
    @DisplayName("the modulith skips self-registration because ApimlConfig registers all services")
    void modulithSkipsSelfRegistration() {
        when(applicationContext.containsBean("apimlConfig")).thenReturn(true);

        lifecycle.onApplicationEvent(mock(ApplicationReadyEvent.class));

        assertTrue(registry.instance("DISCOVERY", "localhost:discovery:10011").isEmpty());
        verify(inetUtils, never()).findFirstNonLoopbackHostInfo();
    }

    @Test
    @DisplayName("a bean name nothing defines does not count as the modulith: the standalone service still registers")
    void aMissingModulithBeanStillSelfRegisters() {
        when(applicationContext.containsBean("apimlConfig")).thenReturn(false);
        when(applicationContext.containsBean("modulithConfig")).thenReturn(false);

        lifecycle.onApplicationEvent(mock(ApplicationReadyEvent.class));

        assertTrue(registry.instance("DISCOVERY", "localhost:discovery:10011").isPresent());
    }

    @Test
    @DisplayName("a failure to register itself is logged and startup continues with traffic opened and static services")
    void selfRegistrationFailureDoesNotPreventStartup() {
        ServiceRegistry failingRegistry = mock(ServiceRegistry.class);
        doThrow(new IllegalStateException("registry refused self registration"))
            .when(failingRegistry).register(any(), any());
        RegistryLifecycle failingLifecycle = new RegistryLifecycle(
            applicationContext,
            failingRegistry,
            staticServicesRegistrationService,
            startupEventHandler,
            inetUtilsProvider);
        ReflectionTestUtils.setField(failingLifecycle, "serviceId", "discovery");
        ReflectionTestUtils.setField(failingLifecycle, "hostname", "localhost");
        ReflectionTestUtils.setField(failingLifecycle, "port", 10011);
        ReflectionTestUtils.setField(failingLifecycle, "sslEnabled", true);
        ReflectionTestUtils.setField(failingLifecycle, "configuredIpAddress", null);
        ReflectionTestUtils.setField(failingLifecycle, "expectedClientsSendingRenews", 1);

        failingLifecycle.onApplicationEvent(mock(ApplicationReadyEvent.class));

        verify(failingRegistry).openForTraffic(1);
        verify(staticServicesRegistrationService).registerServices();
        verify(startupEventHandler).onServiceStartup("Discovery Service", ServiceStartupEventHandler.DEFAULT_DELAY_FACTOR);
    }

    @Test
    @DisplayName("a second ApplicationReady event does not publish the startup info again")
    void startupInfoIsPublishedOnlyOnce() {
        lifecycle.onApplicationEvent(mock(ApplicationReadyEvent.class));
        lifecycle.onApplicationEvent(mock(ApplicationReadyEvent.class));

        verify(startupEventHandler, times(1))
            .onServiceStartup("Discovery Service", ServiceStartupEventHandler.DEFAULT_DELAY_FACTOR);
    }

    @Test
    @DisplayName("with TLS disabled the self registration advertises http URLs and only a non-secure port")
    void sslDisabledAdvertisesHttp() {
        ReflectionTestUtils.setField(lifecycle, "sslEnabled", false);

        lifecycle.onApplicationEvent(mock(ApplicationReadyEvent.class));

        ServiceInstance self = registry.instance("DISCOVERY", "localhost:discovery:10011").orElseThrow();
        assertEquals("http://localhost:10011/", self.homePageUrl());
        assertEquals("http://localhost:10011/application/health", self.healthCheckUrl());
        assertNull(self.secureHealthCheckUrl());
        assertTrue(self.port().enabled());
        assertFalse(self.securePort().enabled());
        assertEquals(0, self.securePort().port());
    }

    @Test
    @DisplayName("a null resolved address falls back to loopback so the registration is not rejected")
    void nullResolvedAddressFallsBackToLoopback() {
        when(hostInfo.getIpAddress()).thenReturn(null);

        lifecycle.onApplicationEvent(mock(ApplicationReadyEvent.class));

        assertEquals("127.0.0.1",
            registry.instance("DISCOVERY", "localhost:discovery:10011").orElseThrow().ipAddr());
    }

    @Test
    @DisplayName("the default InetUtils is constructed when the context provides none and still yields an address")
    void defaultInetUtilsIsUsedWhenTheProviderHasNone() {
        ObjectProvider<InetUtils> emptyProvider = new DefaultListableBeanFactory().getBeanProvider(InetUtils.class);
        RegistryLifecycle defaulting = new RegistryLifecycle(
            applicationContext,
            registry,
            staticServicesRegistrationService,
            startupEventHandler,
            emptyProvider);
        ReflectionTestUtils.setField(defaulting, "serviceId", "discovery");
        ReflectionTestUtils.setField(defaulting, "hostname", "localhost");
        ReflectionTestUtils.setField(defaulting, "port", 10011);
        ReflectionTestUtils.setField(defaulting, "sslEnabled", true);
        ReflectionTestUtils.setField(defaulting, "configuredIpAddress", null);
        ReflectionTestUtils.setField(defaulting, "expectedClientsSendingRenews", 1);

        defaulting.onApplicationEvent(mock(ApplicationReadyEvent.class));

        ServiceInstance self = registry.instance("DISCOVERY", "localhost:discovery:10011").orElseThrow();
        assertNotNull(self.ipAddr());
        assertFalse(self.ipAddr().isBlank());
    }

    @Test
    @DisplayName("lease eviction is skipped while self-preservation suspends it")
    void evictionIsSuspendedBySelfPreservation() {
        ServiceRegistry suspended = mock(ServiceRegistry.class);
        when(suspended.evictionAllowed()).thenReturn(false);
        RegistryLifecycle evicting = new RegistryLifecycle(
            applicationContext, suspended, staticServicesRegistrationService, startupEventHandler, inetUtilsProvider);

        evicting.evictExpiredLeases();

        verify(suspended, never()).evict(anyLong());
    }

    @Test
    @DisplayName("the first eviction sweep after startup runs with no lease slack")
    void firstEvictionRunsWithoutSlack() {
        ServiceRegistry allowed = mock(ServiceRegistry.class);
        when(allowed.evictionAllowed()).thenReturn(true);
        when(allowed.evict(0)).thenReturn(2);
        RegistryLifecycle evicting = new RegistryLifecycle(
            applicationContext, allowed, staticServicesRegistrationService, startupEventHandler, inetUtilsProvider);

        evicting.evictExpiredLeases();

        verify(allowed).evict(0);
    }

    @Test
    @DisplayName("a sweep that fires later than its interval passes the lateness as lease slack, as Eureka did")
    void delayedEvictionPassesTheDelayAsSlack() {
        ServiceRegistry allowed = mock(ServiceRegistry.class);
        when(allowed.evictionAllowed()).thenReturn(true);
        RegistryLifecycle evicting = new RegistryLifecycle(
            applicationContext, allowed, staticServicesRegistrationService, startupEventHandler, inetUtilsProvider);
        ReflectionTestUtils.setField(evicting, "evictionIntervalMs", 60_000L);
        // The previous sweep ran 90 seconds ago: 30 seconds later than the 60 second interval.
        ReflectionTestUtils.setField(evicting, "lastEvictionNanos",
            new AtomicLong(System.nanoTime() - TimeUnit.SECONDS.toNanos(90)));

        evicting.evictExpiredLeases();

        ArgumentCaptor<Long> slack = ArgumentCaptor.forClass(Long.class);
        verify(allowed).evict(slack.capture());
        assertTrue(slack.getValue() >= 20_000L && slack.getValue() <= 40_000L,
            "expected roughly 30s of slack, got " + slack.getValue() + "ms");
    }

    @Test
    @DisplayName("time spent under self-preservation is not passed on as lease slack")
    void suspendedSweepsDoNotAccumulateSlack() {
        ServiceRegistry recovering = mock(ServiceRegistry.class);
        when(recovering.evictionAllowed()).thenReturn(false, true);
        RegistryLifecycle evicting = new RegistryLifecycle(
            applicationContext, recovering, staticServicesRegistrationService, startupEventHandler, inetUtilsProvider);
        ReflectionTestUtils.setField(evicting, "evictionIntervalMs", 60_000L);
        ReflectionTestUtils.setField(evicting, "lastEvictionNanos",
            new AtomicLong(System.nanoTime() - TimeUnit.SECONDS.toNanos(240)));

        evicting.evictExpiredLeases();
        evicting.evictExpiredLeases();

        verify(recovering).evict(0);
    }

    @Test
    @DisplayName("a sweep that runs ahead of its interval never adds negative slack")
    void anEarlySweepAddsNoSlack() {
        RegistryLifecycle evicting = new RegistryLifecycle(
            applicationContext, registry, staticServicesRegistrationService, startupEventHandler, inetUtilsProvider);
        ReflectionTestUtils.setField(evicting, "evictionIntervalMs", 60_000L);
        ReflectionTestUtils.setField(evicting, "lastEvictionNanos",
            new AtomicLong(System.nanoTime() - TimeUnit.SECONDS.toNanos(30)));

        assertEquals(0L, evicting.compensationTimeMs());
    }

}
