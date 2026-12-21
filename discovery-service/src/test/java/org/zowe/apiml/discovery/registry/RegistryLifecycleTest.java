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
import org.springframework.cloud.commons.util.InetUtils;
import org.springframework.context.ApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;
import org.zowe.apiml.discovery.staticdef.StaticServicesRegistrationService;
import org.zowe.apiml.product.service.ServiceStartupEventHandler;
import org.zowe.apiml.registry.InMemoryServiceRegistry;
import org.zowe.apiml.registry.RegistrySettings;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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
        ReflectionTestUtils.setField(lifecycle, "expectedClientsSendingRenews", 1);
    }

    @Test
    @DisplayName("self-registration succeeds when apiml.registry.instance.ipAddress is unset and resolves a non-blank IP")
    void registrationSucceedsWithResolvedIpAddressWhenIpAddressIsUnset() {
        lifecycle.onApplicationEvent(mock(ApplicationReadyEvent.class));

        Optional<ServiceInstance> self = registry.instance("DISCOVERY", "localhost:discovery:10011");
        assertTrue(self.isPresent(), "the Discovery Service must be registered in its own registry");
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
    @DisplayName("the modulith skips self-registration because ModulithConfig registers all services")
    void modulithSkipsSelfRegistration() {
        when(applicationContext.containsBean("modulithConfig")).thenReturn(true);

        lifecycle.onApplicationEvent(mock(ApplicationReadyEvent.class));

        assertTrue(registry.instance("DISCOVERY", "localhost:discovery:10011").isEmpty());
        verify(inetUtils, never()).findFirstNonLoopbackHostInfo();
    }

}
