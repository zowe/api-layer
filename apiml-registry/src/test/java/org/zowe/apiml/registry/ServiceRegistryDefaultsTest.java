/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.registry;

import org.junit.jupiter.api.Test;
import org.zowe.apiml.registry.model.Application;
import org.zowe.apiml.registry.model.Applications;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.ServiceInstance;
import org.zowe.apiml.registry.spi.RegistrationInterceptor;
import org.zowe.apiml.registry.spi.RegistryCaller;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The default methods on {@link ServiceRegistry}, the interface that every implementation inherits but that no
 * implementation is required to override; plus the constructor and default-method surface of the exceptions and
 * interceptor interfaces they depend on.
 */
class ServiceRegistryDefaultsTest {

    private static ServiceInstance instance(String app, String id) {
        return ServiceInstance.builder()
            .instanceId(id)
            .appName(app)
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .build();
    }

    /** Implements only the abstract members; serviceIds() and instances() come from the interface. */
    private static final class MinimalRegistry implements ServiceRegistry {

        private final List<Application> applications;

        private MinimalRegistry(List<Application> applications) {
            this.applications = applications;
        }

        @Override
        public Applications applications() {
            return new Applications(applications, 4L, "UP_1_");
        }

        @Override
        public Optional<Application> application(String appName) {
            return applications.stream()
                .filter(application -> application.name().equalsIgnoreCase(appName))
                .findFirst();
        }

        @Override
        public void register(ServiceInstance instance, RegistrationKind kind) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void register(ServiceInstance instance, RegistrationKind kind, RegistryCaller caller) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean renew(String appName, String instanceId, boolean fromPeer) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean renew(String appName, String instanceId, boolean fromPeer, RegistryCaller caller) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean cancel(String appName, String instanceId, boolean fromPeer) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean cancel(String appName, String instanceId, boolean fromPeer, RegistryCaller caller) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean removeOwned(String appName, String instanceId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean overrideStatus(String appName, String instanceId, InstanceStatus status, Long lastDirtyTimestamp,
                                      boolean fromPeer) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean overrideStatus(String appName, String instanceId, InstanceStatus status, Long lastDirtyTimestamp,
                                      boolean fromPeer, RegistryCaller caller) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean clearStatusOverride(String appName, String instanceId, InstanceStatus revertTo,
                                           boolean fromPeer) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean clearStatusOverride(String appName, String instanceId, InstanceStatus revertTo,
                                           boolean fromPeer, RegistryCaller caller) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean updateMetadata(String appName, String instanceId, Map<String, String> metadata) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean updateMetadata(String appName, String instanceId, Map<String, String> metadata,
                                      RegistryCaller caller) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void authorizeReplication(RegistryCaller caller) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long version() {
            return 4L;
        }

        @Override
        public boolean adoptVersion(long version) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Applications delta() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<ServiceInstance> instance(String appName, String instanceId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<ServiceInstance> byVipAddress(String vipAddress) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<ServiceInstance> bySecureVipAddress(String secureVipAddress) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int evict(long additionalLeaseMs) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean evictionAllowed() {
            throw new UnsupportedOperationException();
        }

        @Override
        public int size() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void addListener(RegistryListener listener) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void openForTraffic(int expectedClientsSendingRenews) {
            throw new UnsupportedOperationException();
        }
    }

    @Test
    void serviceIdsComesFromTheApplicationsViewLowerCased() {
        ServiceInstance gateway = instance("GATEWAY", "gateway:1");
        ServiceInstance catalog = instance("ApiCatalog", "catalog:1");
        MinimalRegistry registry = new MinimalRegistry(List.of(
            new Application("GATEWAY", List.of(gateway)),
            new Application("ApiCatalog", List.of(catalog))
        ));

        assertEquals(List.of("gateway", "apicatalog"), registry.serviceIds(),
            "service ids are what a configured service name compares against, so they are lower-case");
    }

    @Test
    void instancesDelegatesToApplicationAndReturnsEmptyWhenUnknown() {
        ServiceInstance gateway = instance("GATEWAY", "gateway:1");
        Application app = new Application("GATEWAY", List.of(gateway));
        MinimalRegistry registry = new MinimalRegistry(List.of(app));

        assertEquals(List.of(gateway), registry.instances("gateway"));
        assertTrue(registry.instances("missing").isEmpty());
    }

    @Test
    void registrationInterceptorDefaultsToOrderZero() {
        ServiceInstance candidate = instance("GATEWAY", "gateway:1");
        RegistrationInterceptor interceptor = instance -> instance;

        assertEquals(0, interceptor.order());
        assertSame(candidate, interceptor.intercept(candidate));
        assertDoesNotThrow(() -> interceptor.authorize(
            org.zowe.apiml.registry.spi.RegistryOperation.REGISTER, "gateway", "gateway:1",
            RegistryCaller.UNIDENTIFIED));
        assertDoesNotThrow(() -> interceptor.authorizeReplication(RegistryCaller.UNIDENTIFIED));
    }

    @Test
    void replicationDeniedExceptionCarriesTheSanitizedPrincipal() {
        RegistryReplicationDeniedException exception = new RegistryReplicationDeniedException("CN=caller");

        assertEquals("CN=caller", exception.principal());
        assertEquals("The caller is not a configured registry peer and may not submit a replication batch",
            exception.getMessage());
    }

    @Test
    void registrationRejectedExceptionPreservesMessageAndCause() {
        RuntimeException cause = new IllegalStateException("root cause");
        RegistrationRejectedException withCause = new RegistrationRejectedException("rejected", cause);
        assertEquals("rejected", withCause.getMessage());
        assertSame(cause, withCause.getCause());

        RegistrationRejectedException messageOnly = new RegistrationRejectedException("rejected alone");
        assertEquals("rejected alone", messageOnly.getMessage());
        assertNull(messageOnly.getCause());
    }

    @Test
    void registrySettingsWithersKeepEveryOtherSetting() {
        RegistrySettings defaults = RegistrySettings.defaults();
        assertEquals(209_000L, defaults.withDeltaRetentionMs(209_000L).deltaRetentionMs());
        assertEquals(defaults.selfPreservationEnabled(),
            defaults.withDeltaRetentionMs(209_000L).selfPreservationEnabled());
        assertEquals(defaults.renewalPercentThreshold(), defaults.withDeltaRetentionMs(209_000L).renewalPercentThreshold());
        assertEquals(defaults.expectedClientRenewalIntervalSeconds(),
            defaults.withDeltaRetentionMs(209_000L).expectedClientRenewalIntervalSeconds());
        assertEquals(defaults.defaultLeaseDurationSecs(), defaults.withDeltaRetentionMs(209_000L).defaultLeaseDurationSecs());
        assertEquals(defaults.defaultRenewalIntervalSecs(),
            defaults.withDeltaRetentionMs(209_000L).defaultRenewalIntervalSecs());
        assertEquals(defaults.withDeltaRetentionMs(500L), defaults.withDeltaRetentionMs(500L));
    }
}
