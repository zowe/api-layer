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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.commons.util.InetUtils;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Fills in the parts of a registration that are not configured: the service id, the virtual hosts, the host name
 * and address, and the port the service listens on.
 * <p>
 * The port is the one that bites: a service that configures no port still has to register the port it actually
 * listens on, or nothing downstream can reach it. A registered service on 80 while it listens on 10023 is present
 * in the registry and unreachable, which is how ZAAS broke the Discovery Service's own startup check.
 */
class RegistryInstanceDefaultsTest {

    @Nested
    class GivenAnUnconfiguredInstance {

        @Test
        @DisplayName("Then the service id and virtual hosts are derived from the application name")
        void thenTheIdentityIsDerived() {
            RegistryInstanceProperties config = new RegistryInstanceProperties();

            RegistryInstanceDefaults.apply(config, "zaas", null);

            assertEquals("zaas", config.getAppname());
            assertEquals("zaas", config.getVirtualHostName());
            assertEquals("zaas", config.getSecureVirtualHostName());
            assertNull(config.getHostname(), "no InetUtils means no machine-dependent defaulting");
            assertNull(config.getIpAddress());
        }

        @Test
        @DisplayName("Then without an application name nothing is derived")
        void thenWithoutAnApplicationNameNothingIsDerived() {
            RegistryInstanceProperties config = new RegistryInstanceProperties();

            RegistryInstanceDefaults.apply(config, null, null);

            assertEquals(RegistryInstanceProperties.UNKNOWN, config.getAppname(),
                "spring.application.name is where the service id comes from; without it the default stands");
            assertEquals(RegistryInstanceProperties.UNKNOWN, config.getVirtualHostName());
            assertEquals(RegistryInstanceProperties.UNKNOWN, config.getSecureVirtualHostName());
        }

    }

    @Nested
    class GivenAConfiguredIdentity {

        @Test
        @DisplayName("Then configured values are never overwritten")
        void thenConfiguredValuesAreKept() {
            RegistryInstanceProperties config = new RegistryInstanceProperties();
            config.setAppname("own");
            config.setVirtualHostName("own.vip");
            config.setSecureVirtualHostName("own.secure.vip");

            RegistryInstanceDefaults.apply(config, "zaas", null);

            assertEquals("own", config.getAppname());
            assertEquals("own.vip", config.getVirtualHostName());
            assertEquals("own.secure.vip", config.getSecureVirtualHostName());
        }

    }

    @Nested
    class GivenAnInetUtils {

        private InetUtils inetUtils;
        private InetUtils.HostInfo hostInfo;

        @BeforeEach
        void setUp() {
            inetUtils = mock(InetUtils.class);
            hostInfo = new InetUtils.HostInfo("zos-host");
            hostInfo.setIpAddress("10.1.2.3");
            when(inetUtils.findFirstNonLoopbackHostInfo()).thenReturn(hostInfo);
        }

        @Test
        @DisplayName("Then the host name and the address are both resolved")
        void thenHostnameAndAddressAreResolved() {
            RegistryInstanceProperties config = new RegistryInstanceProperties();

            RegistryInstanceDefaults.apply(config, "zaas", inetUtils);

            assertEquals("zos-host", config.getHostname());
            assertEquals("10.1.2.3", config.getIpAddress(),
                "the address is registered even when the host name is, because the wire schema requires it");
        }

        @Test
        @DisplayName("Then a configured host name is kept and only the address is resolved")
        void thenAConfiguredHostnameIsKept() {
            RegistryInstanceProperties config = new RegistryInstanceProperties();
            config.setHostname("configured.example.com");

            RegistryInstanceDefaults.apply(config, "zaas", inetUtils);

            assertEquals("configured.example.com", config.getHostname());
            assertEquals("10.1.2.3", config.getIpAddress());
        }

        @Test
        @DisplayName("Then nothing is resolved when the instance already has both")
        void thenNothingIsResolvedWhenBothAreConfigured() {
            RegistryInstanceProperties config = new RegistryInstanceProperties();
            config.setHostname("configured.example.com");
            config.setIpAddress("10.9.9.9");

            RegistryInstanceDefaults.apply(config, "zaas", inetUtils);

            assertEquals("configured.example.com", config.getHostname());
            assertEquals("10.9.9.9", config.getIpAddress());
            verifyNoInteractions(inetUtils);
        }

    }

    @Nested
    class GivenThePortsToAdvertise {

        @Test
        @DisplayName("Then without an environment the configured ports are left alone")
        void thenNoEnvironmentLeavesTheDefaultsAlone() {
            RegistryInstanceProperties config = new RegistryInstanceProperties();

            RegistryInstanceDefaults.applyPorts(config, null);

            assertEquals(80, config.getNonSecurePort());
            assertEquals(443, config.getSecurePort());
        }

        @Test
        @DisplayName("Then server.port becomes the plain port and the secure port is untouched")
        void thenTheServerPortBecomesThePlainPort() {
            RegistryInstanceProperties config = new RegistryInstanceProperties();
            MockEnvironment environment = new MockEnvironment().withProperty("server.port", "10023");

            RegistryInstanceDefaults.applyPorts(config, environment);

            assertEquals(10023, config.getNonSecurePort());
            assertEquals(443, config.getSecurePort(), "the secure port is only derived when TLS is enabled");
        }

        @Test
        @DisplayName("Then the plain port property is the fallback chain's second step")
        void thenThePortPropertyIsTheFallback() {
            RegistryInstanceProperties config = new RegistryInstanceProperties();
            MockEnvironment environment = new MockEnvironment().withProperty("port", "18080");

            RegistryInstanceDefaults.applyPorts(config, environment);

            assertEquals(18080, config.getNonSecurePort(),
                "EurekaClientAutoConfiguration read server.port and then port before falling back to 8080");
        }

        @Test
        @DisplayName("Then the fallback port is 8080 when nothing is configured")
        void thenThePortFallsBackTo8080() {
            RegistryInstanceProperties config = new RegistryInstanceProperties();

            RegistryInstanceDefaults.applyPorts(config, new MockEnvironment());

            assertEquals(8080, config.getNonSecurePort());
            assertEquals(443, config.getSecurePort());
        }

        @Test
        @DisplayName("Then with TLS enabled the listening port is advertised on the secure port as well")
        void thenWithTlsTheSamePortIsTheSecurePort() {
            RegistryInstanceProperties config = new RegistryInstanceProperties();
            MockEnvironment environment = new MockEnvironment()
                .withProperty("server.port", "10023")
                .withProperty("apiml.registry.instance.secure-port-enabled", "true");

            RegistryInstanceDefaults.applyPorts(config, environment);

            assertEquals(10023, config.getNonSecurePort());
            assertEquals(10023, config.getSecurePort(),
                "a TLS-only service listens on the same port for both, and must not register 443");
        }

        @Test
        @DisplayName("Then the camel-case spelling of the TLS switch is understood too")
        void thenTheCamelCaseTlsSwitchIsUnderstood() {
            RegistryInstanceProperties config = new RegistryInstanceProperties();
            MockEnvironment environment = new MockEnvironment()
                .withProperty("server.port", "10023")
                .withProperty("apiml.registry.instance.securePortEnabled", "true");

            RegistryInstanceDefaults.applyPorts(config, environment);

            assertEquals(10023, config.getSecurePort());
        }

    }

}
