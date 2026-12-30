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

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.zowe.apiml.registry.InMemoryServiceRegistry;
import org.zowe.apiml.registry.RegistrationKind;
import org.zowe.apiml.registry.RegistryReplicationDeniedException;
import org.zowe.apiml.registry.RegistrySettings;
import org.zowe.apiml.registry.ServiceRegistry;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.ServiceInstance;
import org.zowe.apiml.registry.spi.RegistrationInterceptor;
import org.zowe.apiml.registry.spi.RegistryCaller;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * Wiring of the registry beans. What matters here is whether the prefix-rewriting decorator is applied at all:
 * when the replacer is not configured the registry must not be wrapped, because wrapping is what rewrites every
 * write path.
 */
class RegistryConfigurationTest {

    private static ServiceInstance instance() {
        return ServiceInstance.builder()
            .instanceId("localhost:OLDprefix-service:1000")
            .appName("OLDPREFIX-SERVICE")
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(1000, true)
            .vipAddress("oldprefix-service")
            .status(InstanceStatus.UP)
            .build();
    }

    @Test
    @DisplayName("a configured prefix replacer wraps the registry, so writes are stored under the new prefix")
    void configuredPrefixReplacerWrapsTheRegistry() {
        RegistryConfiguration configuration = new RegistryConfiguration();
        ReflectionTestUtils.setField(configuration, "serviceIdPrefixReplacer", "OLDPREFIX,NEWPREFIX");

        ServiceRegistry registry = configuration.serviceRegistry(
            RegistrySettings.defaults(), List.of(), configuration.serviceIdPrefixRewriter());

        assertInstanceOf(PrefixRewritingServiceRegistry.class, registry);
        registry.register(instance(), RegistrationKind.DYNAMIC);
        assertTrue(registry.instance("NEWPREFIX-SERVICE", "localhost:NEWPREFIX-service:1000").isPresent());
        assertTrue(registry.instance("OLDPREFIX-SERVICE", "localhost:OLDprefix-service:1000").isEmpty());
    }

    @Test
    @DisplayName("without a configured prefix replacer the registry is the plain in-memory implementation")
    void absentPrefixReplacerLeavesTheRegistryUnwrapped() {
        RegistryConfiguration configuration = new RegistryConfiguration();

        ServiceRegistry registry = configuration.serviceRegistry(
            RegistrySettings.defaults(), List.of(), configuration.serviceIdPrefixRewriter());

        assertInstanceOf(InMemoryServiceRegistry.class, registry);
        registry.register(instance(), RegistrationKind.DYNAMIC);
        assertTrue(registry.instance("OLDPREFIX-SERVICE", "localhost:OLDprefix-service:1000").isPresent());
    }

    @Test
    @DisplayName("the settings bean carries the configured self-preservation and lease values")
    void registrySettingsCarryTheConfiguredValues() {
        RegistryConfiguration configuration = new RegistryConfiguration();
        ReflectionTestUtils.setField(configuration, "selfPreservationEnabled", false);
        ReflectionTestUtils.setField(configuration, "renewalPercentThreshold", 0.5);
        ReflectionTestUtils.setField(configuration, "expectedClientRenewalIntervalSeconds", 10);
        ReflectionTestUtils.setField(configuration, "deltaRetentionMs", 60000L);
        ReflectionTestUtils.setField(configuration, "defaultLeaseDurationSecs", 45);
        ReflectionTestUtils.setField(configuration, "defaultRenewalIntervalSecs", 15);
        ReflectionTestUtils.setField(configuration, "maxInstancesPerApp", 25);
        ReflectionTestUtils.setField(configuration, "maxMetadataEntries", 40);

        RegistrySettings settings = configuration.registrySettings();

        assertEquals(false, settings.selfPreservationEnabled());
        assertEquals(0.5, settings.renewalPercentThreshold());
        assertEquals(10, settings.expectedClientRenewalIntervalSeconds());
        assertEquals(60000L, settings.deltaRetentionMs());
        assertEquals(45, settings.defaultLeaseDurationSecs());
        assertEquals(15, settings.defaultRenewalIntervalSecs());
        assertEquals(25, settings.maxInstancesPerApp());
        assertEquals(40, settings.maxMetadataEntries());
    }

    @Test
    @DisplayName("unset capacity limits fall back to the defaults far above real use")
    void registrySettingsDefaultCapacityLimits() {
        RegistryConfiguration configuration = new RegistryConfiguration();

        RegistrySettings settings = configuration.registrySettings();

        assertEquals(RegistrySettings.DEFAULT_MAX_INSTANCES_PER_APP, settings.maxInstancesPerApp());
        assertEquals(RegistrySettings.DEFAULT_MAX_METADATA_ENTRIES, settings.maxMetadataEntries());
    }

    @Test
    @DisplayName("the registration interceptor chain contains translation, conformance, the allow list and ownership")
    void interceptorChainIsOrdered() {
        RegistryConfiguration configuration = new RegistryConfiguration();
        ReflectionTestUtils.setField(configuration, "ownershipMode", "warn");
        ReflectionTestUtils.setField(configuration, "ownershipMapping", "");

        var interceptors = configuration.registrationInterceptors(
            mock(org.zowe.apiml.discovery.metadata.MetadataTranslationService.class),
            mock(org.zowe.apiml.discovery.metadata.MetadataDefaultsService.class),
            mock(org.zowe.apiml.product.eureka.web.MetadataFilterService.class));

        assertEquals(4, interceptors.size());
        assertInstanceOf(org.zowe.apiml.discovery.registry.interceptor.MetadataTranslationInterceptor.class,
            interceptors.get(0));
        assertInstanceOf(org.zowe.apiml.discovery.registry.interceptor.ConformanceWarningInterceptor.class,
            interceptors.get(1));
        assertInstanceOf(org.zowe.apiml.discovery.registry.interceptor.DomainAllowListInterceptor.class,
            interceptors.get(2));
        assertInstanceOf(org.zowe.apiml.discovery.registry.interceptor.OwnershipInterceptor.class,
            interceptors.get(3));
    }

    @Test
    @DisplayName("the configured peers reach the ownership policy so a peer batch is accepted and a non-peer refused")
    void configuredPeersReachTheOwnershipPolicy() {
        RegistryConfiguration configuration = new RegistryConfiguration();
        ReflectionTestUtils.setField(configuration, "ownershipMode", "enforce");
        ReflectionTestUtils.setField(configuration, "ownershipMapping", "CN=service-a,OU=api,O=Zowe=>servicea");
        ReflectionTestUtils.setField(configuration, "ownershipPeers", "CN=peer, OU=api, O=Zowe");

        List<RegistrationInterceptor> interceptors = configuration.registrationInterceptors(
            mock(org.zowe.apiml.discovery.metadata.MetadataTranslationService.class),
            mock(org.zowe.apiml.discovery.metadata.MetadataDefaultsService.class),
            mock(org.zowe.apiml.product.eureka.web.MetadataFilterService.class));
        RegistrationInterceptor ownership = interceptors.get(interceptors.size() - 1);

        assertDoesNotThrow(() -> ownership.authorizeReplication(
            RegistryCaller.ofCertificate("CN=peer,OU=api,O=Zowe")));
        assertThrows(RegistryReplicationDeniedException.class, () -> ownership.authorizeReplication(
            RegistryCaller.ofCertificate("CN=service-a,OU=api,O=Zowe")));
    }

    @Test
    @DisplayName("a malformed ownership mode fails the configuration instead of silently disabling the policy")
    void malformedOwnershipModeIsRejected() {
        RegistryConfiguration configuration = new RegistryConfiguration();
        ReflectionTestUtils.setField(configuration, "ownershipMode", "strict");
        ReflectionTestUtils.setField(configuration, "ownershipMapping", "");

        assertThrows(IllegalArgumentException.class, () -> configuration.registrationInterceptors(
            mock(org.zowe.apiml.discovery.metadata.MetadataTranslationService.class),
            mock(org.zowe.apiml.discovery.metadata.MetadataDefaultsService.class),
            mock(org.zowe.apiml.product.eureka.web.MetadataFilterService.class)));
    }

}
