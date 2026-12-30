/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.registry.client.spring;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.registry.model.DataCenterInfo;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Builds this service's own registration from its instance configuration.
 * <p>
 * Two shapes matter: registering under the address the service binds to, and registering under an external base
 * URL (the Gateway behind a load balancer). In the second shape every URL is rebuilt from the advertised base and
 * metadata values pointing at the bound address are rewritten - a {@code swaggerUrl} on an unreachable host is a
 * broken API Catalog entry.
 */
class SelfInstanceFactoryTest {

    private static final String ADVERTISED_BASE = "https://apiml.example.com:443";

    private static RegistryInstanceProperties config() {
        RegistryInstanceProperties config = new RegistryInstanceProperties();
        config.setAppname("gateway");
        config.setHostname("localhost");
        config.setIpAddress("127.0.0.1");
        config.setNonSecurePort(10010);
        config.setSecurePort(10010);
        config.setNonSecurePortEnabled(true);
        config.setSecurePortEnabled(true);
        config.setHomePageUrlPath("/");
        config.setStatusPageUrlPath("/application/info");
        config.setHealthCheckUrlPath("/application/health");
        return config;
    }

    private static ServiceInstance advertised(RegistryInstanceProperties config) {
        return SelfInstanceFactory.create(config, 1_700_000_000_000L, ADVERTISED_BASE);
    }

    @Nested
    class GivenAConfiguredRegistration {

        @Test
        @DisplayName("Then the bound address, ports, lease and initial status are advertised")
        void thenTheConfiguredAddressIsAdvertised() {
            RegistryInstanceProperties config = config();

            ServiceInstance instance = SelfInstanceFactory.create(config, 1_700_000_000_000L);

            assertEquals("localhost:gateway:10010", instance.instanceId());
            assertEquals("localhost", instance.hostName());
            assertEquals("127.0.0.1", instance.ipAddr());
            assertEquals(10010, instance.port().port());
            assertTrue(instance.port().enabled());
            assertEquals(10010, instance.securePort().port());
            assertTrue(instance.securePort().enabled());
            assertEquals("http://localhost:10010/", instance.homePageUrl());
            assertEquals("http://localhost:10010/application/info", instance.statusPageUrl());
            assertEquals("http://localhost:10010/application/health", instance.healthCheckUrl());
            assertEquals("https://localhost:10010/application/health", instance.secureHealthCheckUrl());
            assertEquals(InstanceStatus.STARTING, instance.status(), "nothing routes to a service before it is ready");
            assertEquals(DataCenterInfo.MY_OWN, instance.dataCenterInfo());
            assertEquals(30, instance.lease().renewalIntervalSecs());
            assertEquals(90, instance.lease().durationSecs());
            assertEquals(1_700_000_000_000L, instance.lastUpdatedTimestamp());
            assertEquals(1_700_000_000_000L, instance.lastDirtyTimestamp());
        }

        @Test
        @DisplayName("Then an explicit instance id replaces the derived one")
        void thenAnExplicitInstanceIdWins() {
            RegistryInstanceProperties config = config();
            config.setInstanceId("gateway-7");

            assertEquals("gateway-7", SelfInstanceFactory.create(config, 1L).instanceId());
        }

        @Test
        @DisplayName("Then the virtual hosts come from the instance configuration, defaulted by the autoconfiguration")
        void thenVirtualHostsAreAdvertised() {
            RegistryInstanceProperties config = config();
            RegistryInstanceDefaults.apply(config, "gateway", null);

            ServiceInstance derived = SelfInstanceFactory.create(config, 1L);
            assertEquals("gateway", derived.vipAddress());
            assertEquals("gateway", derived.secureVipAddress());

            config.setVirtualHostName("api.example.com");
            config.setSecureVirtualHostName("secure.api.example.com");
            ServiceInstance explicit = SelfInstanceFactory.create(config, 1L);
            assertEquals("api.example.com", explicit.vipAddress());
            assertEquals("secure.api.example.com", explicit.secureVipAddress());
        }

    }

    @Nested
    class GivenAnExternalUrl {

        @Test
        void defaultsToPort80ForHttpWithoutAPort() {
            ServiceInstance instance = SelfInstanceFactory.create(config(), 1L, "http://public.example.com");
            assertEquals(80, instance.port().port());
            assertEquals("http://public.example.com/", instance.homePageUrl());
        }

        @Test
        @DisplayName("Then every URL is rebuilt on the advertised base and the enabled ports")
        void thenUrlsAreRebuiltOnTheAdvertisedBase() {
            ServiceInstance instance = advertised(config());

            assertEquals("apiml.example.com", instance.hostName());
            assertEquals(443, instance.port().port());
            assertEquals(443, instance.securePort().port());
            assertEquals("https://apiml.example.com:443/", instance.homePageUrl());
            assertEquals("https://apiml.example.com:443/application/info", instance.statusPageUrl());
            assertEquals("http://apiml.example.com:443/application/health", instance.healthCheckUrl());
            assertEquals("https://apiml.example.com:443/application/health", instance.secureHealthCheckUrl());
        }

        @Test
        @DisplayName("Then a disabled plain port advertises no plain health-check URL")
        void thenADisabledPlainPortHasNoHealthCheckUrl() {
            RegistryInstanceProperties config = config();
            config.setNonSecurePortEnabled(false);

            ServiceInstance instance = advertised(config);

            assertNull(instance.healthCheckUrl(), "a port that is not served must not be advertised");
            assertEquals("https://apiml.example.com:443/application/health", instance.secureHealthCheckUrl());
        }

        @Test
        @DisplayName("Then a disabled secure port advertises no secure health-check URL")
        void thenADisabledSecurePortHasNoSecureHealthCheckUrl() {
            RegistryInstanceProperties config = config();
            config.setSecurePortEnabled(false);

            ServiceInstance instance = advertised(config);

            assertNull(instance.secureHealthCheckUrl());
            assertEquals("http://apiml.example.com:443/application/health", instance.healthCheckUrl());
        }

        @Test
        @DisplayName("Then missing paths yield no health-check or status URLs and the base root as the home page")
        void thenMissingPathsYieldNoUrls() {
            RegistryInstanceProperties config = config();
            config.setHomePageUrlPath(null);
            config.setStatusPageUrlPath(null);
            config.setHealthCheckUrlPath(null);

            ServiceInstance instance = advertised(config);

            assertEquals("https://apiml.example.com:443/", instance.homePageUrl(),
                "a home page without a configured path is still the advertised root");
            assertNull(instance.statusPageUrl());
            assertNull(instance.healthCheckUrl());
            assertNull(instance.secureHealthCheckUrl());
        }

        @Test
        @DisplayName("Then an absolute status page URL is not prefixed with the advertised base")
        void thenAnAbsoluteStatusPageUrlIsKept() {
            RegistryInstanceProperties config = config();
            config.setStatusPageUrlPath("https://docs.example.com/gateway/status");

            assertEquals("https://docs.example.com/gateway/status", advertised(config).statusPageUrl(),
                "a complete URL must not become a double-scheme URL the domain allow list rejects");
        }

        @Test
        @DisplayName("Then metadata URLs on the bound address are rewritten and empty values dropped")
        void thenMetadataIsRewrittenAndEmptyValuesDropped() {
            RegistryInstanceProperties config = config();
            Map<String, String> metadata = new LinkedHashMap<>();
            metadata.put("apiml.apiInfo.0.swaggerUrl", "http://localhost:10010/gateway/api-docs/");
            metadata.put("apiml.service.externalUrl", "http://localhost:10010");
            metadata.put("apiml.registrationType", "primary");
            metadata.put("apiml.empty", "");
            metadata.put("apiml.nullable", null);
            config.setMetadataMap(metadata);

            ServiceInstance instance = advertised(config);

            Map<String, String> expected = new LinkedHashMap<>();
            expected.put("apiml.apiInfo.0.swaggerUrl", "https://apiml.example.com:443/gateway/api-docs/");
            expected.put("apiml.service.externalUrl", "http://localhost:10010");
            expected.put("apiml.registrationType", "primary");
            assertEquals(expected, instance.metadata(),
                "URLs on the bound address are unreachable to clients, and empty values are indistinguishable "
                    + "on the wire from keys that were never set");
        }

        @Test
        @DisplayName("Then without a configured home page URL metadata is kept as configured")
        void thenMetadataIsKeptWithoutAConfiguredBase() {
            RegistryInstanceProperties config = config();
            config.setHomePageUrlPath(null);
            Map<String, String> metadata = new LinkedHashMap<>();
            metadata.put("apiml.registrationType", "primary");
            config.setMetadataMap(metadata);

            ServiceInstance instance = advertised(config);

            assertEquals(Map.of("apiml.registrationType", "primary"), instance.metadata());
            assertEquals("https://apiml.example.com:443/", instance.homePageUrl());
        }

    }

}
