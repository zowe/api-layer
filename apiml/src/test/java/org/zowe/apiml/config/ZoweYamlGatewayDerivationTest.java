/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.config;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class ZoweYamlGatewayDerivationTest {

    private static final String EXTERNAL_DOMAINS_LOCALHOST_YAML = """
            zowe:
              externalDomains:
                - localhost
            """;

    private static final String CONFIGURED_VALUES_YAML = """
            zowe:
              cookieIdentifier: ID1
              runtimeDirectory: /runtime
              logDirectory: /logs
              externalDomains:
                - ext.example.com
              network:
                server:
                  listenAddresses:
                    - 10.20.30.40
            zOSMF:
              applId: APPL1
            components:
              gateway:
                port: 7777
                apiml:
                  gateway:
                    registry:
                      maxSimultaneousRequests: 99
              apiml:
                port: 9001
                apimlId: my-id
                apiml:
                  connection:
                    idleConnectionTimeoutSeconds: 8
                    timeout: 8000
                    timeToLive: 12000
                  gateway:
                    registry:
                      cachePeriodSec: 240
                      maxSimultaneousRequests: 40
                      refreshIntervalMs: 60000
                      enabled: true
                      metadataKeyAllowList: k1,k2
                    rateLimiterCapacity: 30
                    rateLimiterRefillDuration: 2
                    rateLimiterTokens: 25
                    servicesToDisableRetry: svc1
                    servicesToLimitRequestRate: svc2
                  health:
                    protected: false
                  internal:
                    discovery:
                      port: 9999
                  security:
                    auth:
                      uniqueCookie: true
                  service:
                    corsAllowedMethods: GET
                    corsDefaultAllowedOrigins: https://origin.example.com
                    corsDefaultAllowedHeaders: X-Header
                zowe:
                  network:
                    server:
                      listenAddresses:
                        - 10.1.1.1
            """;

    private static final Map<String, String> CONFIGURED_VALUES_ENV = Map.of(
        "ZWE_haInstance_hostname", "inst.example.com",
        "ZWE_STATIC_DEFINITIONS_DIR", "/static",
        "ZWE_ALLOWED_DOMAINS", "a.example.com,b.example.com");

    private static Map<String, Object> derive(String yaml, Map<String, String> env) {
        return ZoweYamlDerivationTestSupport.derive(yaml, env);
    }

    @Test
    void givenNoGatewayConfig_whenDerived_thenConnectionGatewayAndDiscoveryDefaultsAreUsed() {
        Map<String, Object> properties = derive(EXTERNAL_DOMAINS_LOCALHOST_YAML, Map.of());

        assertEquals("5", properties.get("apiml.connection.idleConnectionTimeoutSeconds"));
        assertEquals("60000", properties.get("apiml.connection.timeout"));
        assertEquals("10000", properties.get("apiml.connection.timeToLive"));
        assertEquals("", properties.get("apiml.discovery.serviceIdPrefixReplacer"));
        assertEquals("", properties.get("apiml.discovery.staticApiDefinitionsDirectories"));
        assertEquals("120", properties.get("apiml.gateway.cachePeriodSec"));
        assertEquals("apimlAuthenticationToken", properties.get("apiml.gateway.cookieNameForRateLimit"));
        assertEquals("20", properties.get("apiml.gateway.maxSimultaneousRequests"));
        assertEquals("20", properties.get("apiml.gateway.rateLimiterCapacity"));
        assertEquals("1", properties.get("apiml.gateway.rateLimiterRefillDuration"));
        assertEquals("20", properties.get("apiml.gateway.rateLimiterTokens"));
        assertEquals("30000", properties.get("apiml.gateway.refresh-interval-ms"));
        assertEquals("false", properties.get("apiml.gateway.registry.enabled"));
        assertEquals("", properties.get("apiml.gateway.registry.metadata-key-allow-list"));
        assertEquals("", properties.get("apiml.gateway.servicesToDisableRetry"));
        assertEquals("", properties.get("apiml.gateway.servicesToLimitRequestRate"));
        assertEquals("true", properties.get("apiml.health.protected"));
        assertEquals("7553", properties.get("apiml.internal-discovery.port"));
        assertEquals("0.0.0.0", properties.get("apiml.internal-discovery.address"));
        assertEquals("", properties.get("apiml.logs.location"));
        assertEquals("", properties.get("apiml.security.allowedDomains"));
        assertEquals("apimlAuthenticationToken", properties.get("apiml.security.auth.cookieProperties.cookieName"));
    }

    @Test
    void givenNoGatewayConfig_whenDerived_thenServiceServerAndWebSocketDefaultsAreUsed() {
        Map<String, Object> properties = derive(EXTERNAL_DOMAINS_LOCALHOST_YAML, Map.of());

        assertEquals("IZUDFLT", properties.get("apiml.security.zosmf.applid"));
        assertEquals("", properties.get("apiml.service.apimlId"));
        assertEquals("GET,HEAD,POST,PATCH,DELETE,PUT,OPTIONS", properties.get("apiml.service.corsAllowedMethods"));
        assertEquals("", properties.get("apiml.service.corsDefaultAllowedOrigins"));
        assertEquals("", properties.get("apiml.service.corsDefaultAllowedHeaders"));
        assertEquals("localhost", properties.get("apiml.service.hostname"));
        assertEquals("7554", properties.get("apiml.service.port"));
        assertEquals("/manifest.json", properties.get("apiml.zoweManifest"));
        assertEquals("0.0.0.0", properties.get("server.address"));
        assertEquals("100", properties.get("server.maxConnectionsPerRoute"));
        assertEquals("1000", properties.get("server.maxTotalConnections"));
        assertEquals("60000", properties.get("server.webSocket.asyncWriteTimeout"));
        assertEquals("45000", properties.get("server.webSocket.connectTimeout"));
        assertEquals("3600000", properties.get("server.webSocket.maxIdleTimeout"));
        assertEquals("8192",
            properties.get("spring.cloud.gateway.server.webflux.httpclient.websocket.max-frame-payload-length"));
        assertFalse(properties.containsKey("eureka.instance.ipAddress"));
    }

    @Test
    void givenConfiguredValues_whenDerived_thenConnectionAndGatewayValuesAreUsed() {
        Map<String, Object> properties = derive(CONFIGURED_VALUES_YAML, CONFIGURED_VALUES_ENV);

        assertEquals("8", properties.get("apiml.connection.idleConnectionTimeoutSeconds"));
        assertEquals("8000", properties.get("apiml.connection.timeout"));
        assertEquals("12000", properties.get("apiml.connection.timeToLive"));
        assertEquals("240", properties.get("apiml.gateway.cachePeriodSec"));
        assertEquals("40", properties.get("apiml.gateway.maxSimultaneousRequests"));
        assertEquals("60000", properties.get("apiml.gateway.refresh-interval-ms"));
        assertEquals("true", properties.get("apiml.gateway.registry.enabled"));
        assertEquals("k1,k2", properties.get("apiml.gateway.registry.metadata-key-allow-list"));
        assertEquals("30", properties.get("apiml.gateway.rateLimiterCapacity"));
        assertEquals("2", properties.get("apiml.gateway.rateLimiterRefillDuration"));
        assertEquals("25", properties.get("apiml.gateway.rateLimiterTokens"));
        assertEquals("svc1", properties.get("apiml.gateway.servicesToDisableRetry"));
        assertEquals("svc2", properties.get("apiml.gateway.servicesToLimitRequestRate"));
        assertEquals("false", properties.get("apiml.health.protected"));
        assertEquals("9999", properties.get("apiml.internal-discovery.port"));
        assertEquals("10.1.1.1", properties.get("apiml.internal-discovery.address"));
        assertEquals("10.1.1.1", properties.get("server.address"));
    }

    @Test
    void givenConfiguredValues_whenDerived_thenServiceAndRuntimeEnvironmentValuesAreUsed() {
        Map<String, Object> properties = derive(CONFIGURED_VALUES_YAML, CONFIGURED_VALUES_ENV);

        assertEquals("10.1.1.1", properties.get("eureka.instance.ipAddress"));
        assertEquals("apimlAuthenticationToken.ID1", properties.get("apiml.gateway.cookieNameForRateLimit"));
        assertEquals("apimlAuthenticationToken.ID1",
            properties.get("apiml.security.auth.cookieProperties.cookieName"));
        assertEquals("/logs", properties.get("apiml.logs.location"));
        assertEquals("/static", properties.get("apiml.discovery.staticApiDefinitionsDirectories"));
        assertEquals("a.example.com,b.example.com", properties.get("apiml.security.allowedDomains"));
        assertEquals("APPL1", properties.get("apiml.security.zosmf.applid"));
        assertEquals("my-id", properties.get("apiml.service.apimlId"));
        assertEquals("GET", properties.get("apiml.service.corsAllowedMethods"));
        assertEquals("https://origin.example.com", properties.get("apiml.service.corsDefaultAllowedOrigins"));
        assertEquals("X-Header", properties.get("apiml.service.corsDefaultAllowedHeaders"));
        assertEquals("inst.example.com", properties.get("apiml.service.hostname"));
        assertEquals("9001", properties.get("apiml.service.port"));
        assertEquals("/runtime/manifest.json", properties.get("apiml.zoweManifest"));
    }

    @Test
    void givenLegacyGatewayAndDiscoveryFallbacks_whenDerived_thenTheySupplyUnsetValues() {
        Map<String, Object> properties = derive("""
            components:
              gateway:
                port: 7777
                apimlId: legacy-id
                apiml:
                  gateway:
                    registry:
                      maxSimultaneousRequests: 99
                      metadataKeyAllowList: legacy-key
                  service:
                    corsDefaultAllowedOrigins: https://legacy-origin
              discovery:
                apiml:
                  discovery:
                    serviceIdPrefixReplacer: legacy-
            """, Map.of());

        assertEquals("7777", properties.get("apiml.service.port"));
        assertEquals("legacy-id", properties.get("apiml.service.apimlId"));
        assertEquals("99", properties.get("apiml.gateway.maxSimultaneousRequests"));
        assertEquals("legacy-key", properties.get("apiml.gateway.registry.metadata-key-allow-list"));
        assertEquals("https://legacy-origin", properties.get("apiml.service.corsDefaultAllowedOrigins"));
        assertEquals("legacy-", properties.get("apiml.discovery.serviceIdPrefixReplacer"));
    }

    @Test
    void givenYamlLists_whenDerived_thenServiceListsAreCommaJoined() {
        Map<String, Object> properties = derive("""
            components:
              apiml:
                apiml:
                  gateway:
                    servicesToDisableRetry:
                      - discoverableclient
                      - mockzosmf
                    servicesToLimitRequestRate:
                      - discoverableclient
                      - mockzosmf
            """, Map.of());

        assertEquals("discoverableclient,mockzosmf",
            properties.get("apiml.gateway.servicesToDisableRetry"));
        assertEquals("discoverableclient,mockzosmf",
            properties.get("apiml.gateway.servicesToLimitRequestRate"));
    }

    @Test
    void givenLegacyGatewayYamlLists_whenDerived_thenServiceListsAreCommaJoined() {
        Map<String, Object> properties = derive("""
            components:
              gateway:
                apiml:
                  gateway:
                    servicesToDisableRetry:
                      - zosmf
                      - discoverableclient
                    servicesToLimitRequestRate:
                      - zosmf
                      - discoverableclient
            """, Map.of());

        assertEquals("zosmf,discoverableclient", properties.get("apiml.gateway.servicesToDisableRetry"));
        assertEquals("zosmf,discoverableclient", properties.get("apiml.gateway.servicesToLimitRequestRate"));
    }

    @Test
    void givenListenAddressZero_whenDerived_thenEurekaIpAddressStaysUnset() {
        Map<String, Object> properties = derive("""
            zowe:
              network:
                server:
                  listenAddresses:
                    - 0.0.0.0
            """, Map.of());

        assertEquals("0.0.0.0", properties.get("server.address"));
        assertFalse(properties.containsKey("eureka.instance.ipAddress"));
    }

    @Test
    void givenOnlyListenAddress_whenDerived_thenEurekaIpAddressComesFromIt() {
        Map<String, Object> properties = derive("""
            zowe:
              network:
                server:
                  listenAddresses:
                    - 10.20.30.40
            """, Map.of());

        assertEquals("10.20.30.40", properties.get("server.address"));
        assertEquals("10.20.30.40", properties.get("eureka.instance.ipAddress"));
    }

    @Test
    void givenLegacyGatewayDebug_whenDerived_thenProfileOrderRemainsReferenceCompatible() {
        Map<String, Object> properties = derive("""
            components:
              apiml:
                spring:
                  profiles:
                    active: base
            """, Map.of());

        assertEquals("base,info", properties.get("spring.profiles.active"));
    }

}
