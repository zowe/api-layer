/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.mcp;

import org.junit.jupiter.api.Test;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpDiscoveryPropertiesTest {

    private static McpDiscoveryProperties properties(
        boolean enabled,
        Duration refreshInterval,
        String keystore,
        String keyAlias
    ) {
        return new McpDiscoveryProperties(
            enabled, refreshInterval, keystore, "PKCS12", "secret", keyAlias,
            "/truststore.p12", "PKCS12", "trustsecret", true, false
        );
    }

    @Test
    void givenDefaults_whenValidate_thenDiscoveryIsOffAndRefreshIntervalIsTenMinutes() {
        McpDiscoveryProperties properties = properties(false, McpDiscoveryProperties.DEFAULT_REFRESH_INTERVAL, null, null);

        assertFalse(properties.isEnabled());
        assertEquals(Duration.ofMinutes(10), properties.getRefreshInterval());
        assertDoesNotThrow(properties::validate);
        assertDoesNotThrow(properties::afterPropertiesSet);
    }

    @Test
    void givenCompleteConfiguration_whenValidate_thenPasses() {
        McpDiscoveryProperties properties = properties(true, Duration.ofMinutes(10), "/catalog.p12", "mcpuser");

        assertDoesNotThrow(properties::validate);
        assertEquals("/catalog.p12", properties.getCertificate().keystore());
        assertEquals("PKCS12", properties.getCertificate().keystoreType());
        assertEquals("secret", properties.getCertificate().keystorePassword());
        assertEquals("mcpuser", properties.getCertificate().keyAlias());
        assertEquals("/truststore.p12", properties.getTrustStore());
        assertTrue(properties.isVerifySslCertificatesOfServices());
        assertFalse(properties.isNonStrictVerifySslCertificatesOfServices());
    }

    @Test
    void givenEnabledWithoutKeyAlias_whenValidate_thenFails() {
        McpDiscoveryProperties properties = properties(true, Duration.ofMinutes(10), "/catalog.p12", "");

        IllegalStateException exception = assertThrows(IllegalStateException.class, properties::validate);

        assertTrue(exception.getMessage().contains("apiml.catalog.mcp.discovery.certificate.keyAlias"), exception.getMessage());
    }

    @Test
    void givenEnabledWithoutKeyAlias_whenAfterPropertiesSet_thenFails() {
        McpDiscoveryProperties properties = properties(true, Duration.ofMinutes(10), "/catalog.p12", null);

        assertThrows(IllegalStateException.class, properties::afterPropertiesSet);
    }

    @Test
    void givenEnabledWithoutKeystore_whenValidate_thenFails() {
        McpDiscoveryProperties properties = properties(true, Duration.ofMinutes(10), "", "mcpuser");

        IllegalStateException exception = assertThrows(IllegalStateException.class, properties::validate);

        assertTrue(exception.getMessage().contains("apiml.catalog.mcp.discovery.certificate.keystore"), exception.getMessage());
    }

    @Test
    void givenEnabledWithZeroRefreshInterval_whenValidate_thenFails() {
        McpDiscoveryProperties properties = properties(true, Duration.ZERO, "/catalog.p12", "mcpuser");

        IllegalStateException exception = assertThrows(IllegalStateException.class, properties::validate);

        assertTrue(exception.getMessage().contains("apiml.catalog.mcp.discovery.refreshInterval"), exception.getMessage());
    }

    @Test
    void givenOnlyCatalogKeystoreConfigured_whenResolve_thenCertificateDefaultsToItAndKeyAliasIsEmpty() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            TestPropertyValues.of(
                "apiml.service.ssl.key-store=/catalog/catalog.keystore.p12",
                "apiml.service.ssl.key-store-type=PKCS12",
                "apiml.service.ssl.key-store-password=catalogsecret",
                "apiml.service.ssl.trust-store=/catalog/catalog.truststore.p12",
                "apiml.service.ssl.trust-store-type=PKCS12",
                "apiml.service.ssl.trust-store-password=trustsecret"
            ).applyTo(context);
            context.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance());
            context.register(McpDiscoveryProperties.class);
            context.refresh();

            McpDiscoveryProperties properties = context.getBean(McpDiscoveryProperties.class);

            assertFalse(properties.isEnabled());
            assertEquals(Duration.ofMinutes(10), properties.getRefreshInterval());
            assertEquals("/catalog/catalog.keystore.p12", properties.getCertificate().keystore());
            assertEquals("PKCS12", properties.getCertificate().keystoreType());
            assertEquals("catalogsecret", properties.getCertificate().keystorePassword());
            assertEquals("", properties.getCertificate().keyAlias());
            assertEquals("/catalog/catalog.truststore.p12", properties.getTrustStore());
            assertEquals("trustsecret", properties.getTrustStorePassword());
        }
    }

    @Test
    void givenExplicitDiscoveryCertificate_whenResolve_thenOverridesCatalogDefaults() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            TestPropertyValues.of(
                "apiml.catalog.mcp.discovery.enabled=true",
                "apiml.catalog.mcp.discovery.refreshInterval=5m",
                "apiml.catalog.mcp.discovery.certificate.keystore=/mcp/mcp.keystore.p12",
                "apiml.catalog.mcp.discovery.certificate.keystoreType=PKCS12",
                "apiml.catalog.mcp.discovery.certificate.keystorePassword=mcpsecret",
                "apiml.catalog.mcp.discovery.certificate.keyAlias=mcpuser",
                "apiml.service.ssl.key-store=/catalog/catalog.keystore.p12",
                "apiml.service.ssl.key-store-password=catalogsecret"
            ).applyTo(context);
            context.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance());
            context.register(McpDiscoveryProperties.class);
            context.refresh();

            McpDiscoveryProperties properties = context.getBean(McpDiscoveryProperties.class);

            assertTrue(properties.isEnabled());
            assertEquals(Duration.ofMinutes(5), properties.getRefreshInterval());
            assertEquals("/mcp/mcp.keystore.p12", properties.getCertificate().keystore());
            assertEquals("mcpsecret", properties.getCertificate().keystorePassword());
            assertEquals("mcpuser", properties.getCertificate().keyAlias());
        }
    }

}
