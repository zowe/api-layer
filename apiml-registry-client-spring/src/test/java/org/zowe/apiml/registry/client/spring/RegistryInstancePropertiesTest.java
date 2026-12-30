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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The derivations on {@link RegistryInstanceProperties}: the URLs and addresses the registration carries.
 * <p>
 * These reproduce what Netflix's {@code EurekaInstanceConfigBean} and {@code InstanceInfo.Builder} did with the
 * same inputs, quirks included. The contract test proves the shipped service configurations agree; this pins the
 * paths no shipped configuration takes, so a rewrite cannot silently change an onboarded service's registration.
 */
class RegistryInstancePropertiesTest {

    private static RegistryInstanceProperties config() {
        RegistryInstanceProperties config = new RegistryInstanceProperties();
        config.setAppname("apisaas");
        config.setHostname("zos.example.com");
        config.setIpAddress("10.1.2.3");
        return config;
    }

    @Nested
    class GivenHealthCheckUrlPaths {

        @Test
        @DisplayName("Then the secure health-check URL is derived from the path when the secure port is enabled")
        void thenTheSecureUrlIsDerived() {
            RegistryInstanceProperties config = config();
            config.setHealthCheckUrlPath("/application/health");
            config.setSecurePortEnabled(true);
            config.setSecurePort(10023);

            assertEquals("https://zos.example.com:10023/application/health", config.resolvedSecureHealthCheckUrl());
        }

        @Test
        @DisplayName("Then an explicit secure health-check URL wins over the path")
        void thenAnExplicitSecureUrlWins() {
            RegistryInstanceProperties config = config();
            config.setHealthCheckUrlPath("/application/health");
            config.setSecurePortEnabled(true);
            config.setSecureHealthCheckUrl("https://zos.example.com:10023/custom/health");

            assertEquals("https://zos.example.com:10023/custom/health", config.resolvedSecureHealthCheckUrl());
        }

        @Test
        @DisplayName("Then no secure or plain health-check URL is derived without a path")
        void thenNoUrlWithoutAPath() {
            RegistryInstanceProperties config = config();
            config.setSecurePortEnabled(true);

            assertNull(config.resolvedSecureHealthCheckUrl());
            assertNull(config.resolvedHealthCheckUrl());
        }

        @Test
        @DisplayName("Then a disabled port yields no health-check URL for that port")
        void thenADisabledPortYieldsNoUrl() {
            RegistryInstanceProperties config = config();
            config.setHealthCheckUrlPath("/application/health");
            config.setSecurePortEnabled(false);
            config.setNonSecurePortEnabled(false);

            assertNull(config.resolvedSecureHealthCheckUrl());
            assertNull(config.resolvedHealthCheckUrl());
        }

        @Test
        @DisplayName("Then an explicit plain health-check URL wins over the path")
        void thenAnExplicitPlainUrlWins() {
            RegistryInstanceProperties config = config();
            config.setHealthCheckUrlPath("/application/health");
            config.setHealthCheckUrl("http://zos.example.com:10023/custom/health");

            assertEquals("http://zos.example.com:10023/custom/health", config.resolvedHealthCheckUrl());
        }

    }

    @Nested
    class GivenTheAdvertisedHostname {

        @Test
        @DisplayName("Then preferIpAddress without an address keeps the configured host name")
        void thenPreferIpFallsBackToTheHostname() {
            RegistryInstanceProperties config = config();
            config.setIpAddress(null);
            config.setPreferIpAddress(true);

            assertEquals("zos.example.com", config.resolvedHostname(),
                "a service that prefers its IP but has none must still register a resolvable host");
        }

    }

    @Nested
    class GivenPageUrlPaths {

        @Test
        @DisplayName("Then an explicit page URL wins over the path")
        void thenExplicitPageUrlsWin() {
            RegistryInstanceProperties config = config();
            config.setHomePageUrlPath("/api");
            config.setStatusPageUrlPath("/api/status");
            config.setHomePageUrl("https://explicit.example.com/home");
            config.setStatusPageUrl("https://explicit.example.com/status");

            assertEquals("https://explicit.example.com/home", config.resolvedHomePageUrl());
            assertEquals("https://explicit.example.com/status", config.resolvedStatusPageUrl());
        }

        @Test
        @DisplayName("Then an absolute home-page path is not prefixed as if it were relative")
        void thenAnAbsoluteHomePagePathIsKept() {
            RegistryInstanceProperties config = config();
            config.setHomePageUrlPath("https://portal.example.com/apisaas");

            assertEquals("https://portal.example.com/apisaas", config.resolvedHomePageUrl());
        }

        @Test
        @DisplayName("Then no path yields no page URL")
        void thenNoPathYieldsNoUrl() {
            RegistryInstanceProperties config = config();
            config.setHomePageUrlPath(null);

            assertNull(config.resolvedHomePageUrl());
            assertNull(config.resolvedStatusPageUrl());
        }

    }

    @Nested
    class GivenAConfiguredUrlValue {

        @ParameterizedTest
        @ValueSource(strings = {
            "https://zos.example.com/status",
            "http://zos.example.com:10010/status",
            "zos+custom-1.0://status",
            "a:b"
        })
        @DisplayName("Then a value with a scheme is recognised as a complete URL")
        void thenASchemeMakesItAbsolute(String value) {
            assertTrue(RegistryInstanceProperties.isAbsoluteUrl(value));
        }

        @ParameterizedTest
        @ValueSource(strings = {
            "",
            "/status",
            "application/status",
            "status/value:x",
            "://status",
            "bad scheme/status",
            "not a url:status"
        })
        @DisplayName("Then anything without a valid scheme is treated as a relative path")
        void thenAnythingElseIsRelative(String value) {
            assertFalse(RegistryInstanceProperties.isAbsoluteUrl(value));
        }

    }

}
