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
import org.mockito.ArgumentCaptor;
import org.zowe.apiml.registry.RegistrationKind;
import org.zowe.apiml.registry.RegistryListener;
import org.zowe.apiml.registry.ServiceRegistry;
import org.zowe.apiml.registry.model.Application;
import org.zowe.apiml.registry.model.Applications;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The decorator that applies {@code apiml.discovery.serviceIdPrefixReplacer} to every write.
 * <p>
 * A service that registered under the old prefix keeps heartbeating and cancelling under the old prefix, so every
 * write path has to rewrite both the app name and the instance ID - otherwise the heartbeat misses the stored
 * entry and the instance is evicted while it is still healthy. Reads deliberately pass straight through.
 */
class PrefixRewritingServiceRegistryTest {

    private static final String OLD_APP = "OLDPREFIX-APP";
    private static final String OLD_INSTANCE_ID = "localhost:OLDprefix-service:1000";
    private static final String NEW_APP = "NEWPREFIX-APP";
    private static final String NEW_INSTANCE_ID = "localhost:NEWPREFIX-service:1000";

    private ServiceRegistry delegate;
    private PrefixRewritingServiceRegistry registry;

    @BeforeEach
    void setUp() {
        delegate = mock(ServiceRegistry.class);
        registry = new PrefixRewritingServiceRegistry(delegate, new ServiceIdPrefixRewriter("OLDPREFIX,NEWPREFIX"));
    }

    private static ServiceInstance instance() {
        return ServiceInstance.builder()
            .instanceId(OLD_INSTANCE_ID)
            .appName(OLD_APP)
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(1000, true)
            .vipAddress("oldprefix-app")
            .status(InstanceStatus.UP)
            .build();
    }

    @Test
    @DisplayName("register rewrites the app name, group, instance id and vip address before storing")
    void registerRewritesTheInstance() {
        registry.register(instance(), RegistrationKind.DYNAMIC);

        ArgumentCaptor<ServiceInstance> captor = ArgumentCaptor.forClass(ServiceInstance.class);
        verify(delegate).register(captor.capture(), org.mockito.ArgumentMatchers.eq(RegistrationKind.DYNAMIC));
        ServiceInstance stored = captor.getValue();
        assertEquals(NEW_APP, stored.appName());
        assertEquals(NEW_APP, stored.appGroupName());
        assertEquals(NEW_INSTANCE_ID, stored.instanceId());
        assertEquals("newprefix-app", stored.vipAddress());
    }

    @Test
    @DisplayName("register passes the registration kind through unchanged")
    void registerKeepsTheKind() {
        registry.register(instance(), RegistrationKind.REPLICATED);

        verify(delegate).register(any(ServiceInstance.class), org.mockito.ArgumentMatchers.eq(RegistrationKind.REPLICATED));
    }

    @Test
    @DisplayName("register of an instance without the old prefix is stored unchanged")
    void registerLeavesOtherAppsAlone() {
        ServiceInstance foreign = ServiceInstance.builder()
            .instanceId("localhost:other:2000")
            .appName("OTHERAPP")
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(2000, true)
            .status(InstanceStatus.UP)
            .build();

        registry.register(foreign, RegistrationKind.DYNAMIC);

        ArgumentCaptor<ServiceInstance> captor = ArgumentCaptor.forClass(ServiceInstance.class);
        verify(delegate).register(captor.capture(), any());
        assertSame(foreign, captor.getValue());
    }

    @Test
    void renewRewritesAndReturnsTheDelegatesVerdict() {
        when(delegate.renew(NEW_APP, NEW_INSTANCE_ID, true)).thenReturn(true);

        assertTrue(registry.renew(OLD_APP, OLD_INSTANCE_ID, true));
        verify(delegate).renew(NEW_APP, NEW_INSTANCE_ID, true);
    }

    @Test
    void renewReportsAnUnknownInstance() {
        when(delegate.renew(NEW_APP, NEW_INSTANCE_ID, false)).thenReturn(false);

        assertFalse(registry.renew(OLD_APP, OLD_INSTANCE_ID, false));
    }

    @Test
    void cancelRewritesAndReturnsTheDelegatesVerdict() {
        when(delegate.cancel(NEW_APP, NEW_INSTANCE_ID, false)).thenReturn(true);

        assertTrue(registry.cancel(OLD_APP, OLD_INSTANCE_ID, false));
        verify(delegate).cancel(NEW_APP, NEW_INSTANCE_ID, false);
    }

    @Test
    void cancelReportsAnUnknownInstance() {
        when(delegate.cancel(NEW_APP, NEW_INSTANCE_ID, true)).thenReturn(false);

        assertFalse(registry.cancel(OLD_APP, OLD_INSTANCE_ID, true));
    }

    @Test
    void removeOwnedRewritesAndReturnsTheDelegatesVerdict() {
        when(delegate.removeOwned(NEW_APP, NEW_INSTANCE_ID)).thenReturn(true);

        assertTrue(registry.removeOwned(OLD_APP, OLD_INSTANCE_ID));
        verify(delegate).removeOwned(NEW_APP, NEW_INSTANCE_ID);
    }

    @Test
    void overrideStatusRewritesAndReturnsTheDelegatesVerdict() {
        when(delegate.overrideStatus(NEW_APP, NEW_INSTANCE_ID, InstanceStatus.OUT_OF_SERVICE, null, false))
            .thenReturn(true);

        assertTrue(registry.overrideStatus(OLD_APP, OLD_INSTANCE_ID, InstanceStatus.OUT_OF_SERVICE, false));
        verify(delegate).overrideStatus(NEW_APP, NEW_INSTANCE_ID, InstanceStatus.OUT_OF_SERVICE, null, false);
    }

    @Test
    void overrideStatusPassesTheDirtyTimestampThrough() {
        when(delegate.overrideStatus(NEW_APP, NEW_INSTANCE_ID, InstanceStatus.OUT_OF_SERVICE, 9000L, true))
            .thenReturn(true);

        assertTrue(registry.overrideStatus(OLD_APP, OLD_INSTANCE_ID, InstanceStatus.OUT_OF_SERVICE, 9000L, true));
        verify(delegate).overrideStatus(NEW_APP, NEW_INSTANCE_ID, InstanceStatus.OUT_OF_SERVICE, 9000L, true);
    }

    @Test
    void clearStatusOverrideRewritesAndReturnsTheDelegatesVerdict() {
        when(delegate.clearStatusOverride(NEW_APP, NEW_INSTANCE_ID, InstanceStatus.UP, true)).thenReturn(false);

        assertFalse(registry.clearStatusOverride(OLD_APP, OLD_INSTANCE_ID, InstanceStatus.UP, true));
        verify(delegate).clearStatusOverride(NEW_APP, NEW_INSTANCE_ID, InstanceStatus.UP, true);
    }

    @Test
    void updateMetadataRewritesAndReturnsTheDelegatesVerdict() {
        Map<String, String> metadata = Map.of("apiml.service.title", "Old");
        when(delegate.updateMetadata(NEW_APP, NEW_INSTANCE_ID, metadata)).thenReturn(true);

        assertTrue(registry.updateMetadata(OLD_APP, OLD_INSTANCE_ID, metadata));
        verify(delegate).updateMetadata(NEW_APP, NEW_INSTANCE_ID, metadata);
    }

    @Test
    @DisplayName("with the rewriter disabled every write passes through verbatim")
    void disabledRewriterDelegatesVerbatim() {
        ServiceRegistry plainDelegate = mock(ServiceRegistry.class);
        PrefixRewritingServiceRegistry plain =
            new PrefixRewritingServiceRegistry(plainDelegate, new ServiceIdPrefixRewriter("not-a-tuple"));
        when(plainDelegate.renew(OLD_APP, OLD_INSTANCE_ID, false)).thenReturn(true);

        assertTrue(plain.renew(OLD_APP, OLD_INSTANCE_ID, false));
        verify(plainDelegate).renew(OLD_APP, OLD_INSTANCE_ID, false);
    }

    // ---------------------------------------------------------------------------------------------------------
    // Reads are not rewritten - storage already holds the new names
    // ---------------------------------------------------------------------------------------------------------

    @Test
    void readsDelegateUntouched() {
        Applications snapshot = new Applications(List.of(), 7L, "UP_0_");
        Applications delta = new Applications(List.of(), 3L, "UP_0_");
        Application application = new Application("APP", List.of());
        Optional<Application> optionalApplication = Optional.of(application);
        ServiceInstance stored = instance();
        Optional<ServiceInstance> optionalInstance = Optional.of(stored);
        List<ServiceInstance> vipMatches = List.of(stored);
        RegistryListener listener = mock(RegistryListener.class);

        when(delegate.applications()).thenReturn(snapshot);
        when(delegate.version()).thenReturn(42L);
        when(delegate.delta()).thenReturn(delta);
        when(delegate.application("APP")).thenReturn(optionalApplication);
        when(delegate.instance("APP", "localhost:app:1000")).thenReturn(optionalInstance);
        when(delegate.byVipAddress("app")).thenReturn(vipMatches);
        when(delegate.bySecureVipAddress("secure-app")).thenReturn(vipMatches);
        when(delegate.evict(500L)).thenReturn(2);
        when(delegate.evictionAllowed()).thenReturn(true);
        when(delegate.size()).thenReturn(5);

        assertSame(snapshot, registry.applications());
        assertEquals(42L, registry.version());
        registry.adoptVersion(42L);
        assertSame(delta, registry.delta());
        assertEquals(optionalApplication, registry.application("APP"));
        assertEquals(optionalInstance, registry.instance("APP", "localhost:app:1000"));
        assertSame(vipMatches, registry.byVipAddress("app"));
        assertSame(vipMatches, registry.bySecureVipAddress("secure-app"));
        assertEquals(2, registry.evict(500L));
        assertTrue(registry.evictionAllowed());
        assertEquals(5, registry.size());

        registry.addListener(listener);
        registry.openForTraffic(3);

        verify(delegate).adoptVersion(42L);
        verify(delegate).addListener(listener);
        verify(delegate).openForTraffic(3);
        // The read with the old prefix must ask for the stored (new) name verbatim, not a rewritten one.
        verify(delegate).application("APP");
    }

    @Test
    @DisplayName("the registry is only wrapped when the prefix rewriter is configured")
    void disabledRewriterLeavesWritesUntouched() {
        ServiceRegistry empty = mock(ServiceRegistry.class);
        PrefixRewritingServiceRegistry wrapper =
            new PrefixRewritingServiceRegistry(empty, new ServiceIdPrefixRewriter(null));
        when(empty.renew("APP", "localhost:app:1000", false)).thenReturn(true);

        assertTrue(wrapper.renew("APP", "localhost:app:1000", false));
        verify(empty).renew("APP", "localhost:app:1000", false);
    }

}
