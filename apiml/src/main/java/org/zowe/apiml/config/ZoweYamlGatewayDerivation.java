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

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Gateway, service, connection, discovery and server derivations from the reference launcher.
 *
 * <p>Reference lines: {@code apiml-package/src/main/resources/bin/start.sh:506-508,511-512,514-528,531,533,
 * 581-589,602,631-633,646-649} and {@code scripts/apiml-common-scripts.sh:297-300} at commit 861094c17.</p>
 */
final class ZoweYamlGatewayDerivation {

    static final String DEFAULT_COOKIE_NAME = "apimlAuthenticationToken";
    private static final String ANY_ADDRESS = "0.0.0.0";

    private final ZoweYamlDerivationContext context;

    ZoweYamlGatewayDerivation(ZoweYamlDerivationContext context) {
        this.context = context;
    }

    Map<String, Object> derive() {
        Map<String, Object> properties = new LinkedHashMap<>();

        // start.sh:506-508
        properties.put("apiml.connection.idleConnectionTimeoutSeconds", configOrDefault(
            "apiml_connection_idleConnectionTimeoutSeconds", "5"));
        properties.put("apiml.connection.timeout", configOrDefault("apiml_connection_timeout", "60000"));
        properties.put("apiml.connection.timeToLive", configOrDefault("apiml_connection_timeToLive", "10000"));

        // start.sh:511-512: serviceIdPrefixReplacer falls back to components.discovery only,
        // and staticApiDefinitionsDirectories reads the runtime ZWE_STATIC_DEFINITIONS_DIR (Q8).
        properties.put("apiml.discovery.serviceIdPrefixReplacer", ZoweYamlDerivationContext.orEmpty(
            ZoweYamlDerivationContext.firstNonEmpty(
                context.configs("apiml_discovery_serviceIdPrefixReplacer"),
                context.discovery("apiml_discovery_serviceIdPrefixReplacer"))));
        properties.put("apiml.discovery.staticApiDefinitionsDirectories",
            ZoweYamlDerivationContext.orEmpty(context.env("ZWE_STATIC_DEFINITIONS_DIR")));

        // start.sh:514-524
        properties.put("apiml.gateway.cachePeriodSec", configOrDefault(
            "apiml_gateway_registry_cachePeriodSec", "120"));
        String cookieName = cookieName(context);
        properties.put("apiml.gateway.cookieNameForRateLimit",
            cookieName == null ? DEFAULT_COOKIE_NAME : cookieName); // start.sh:515
        properties.put("apiml.gateway.maxSimultaneousRequests", configOrDefault(
            "apiml_gateway_registry_maxSimultaneousRequests", "20"));
        properties.put("apiml.gateway.rateLimiterCapacity", configOrDefault(
            "apiml_gateway_rateLimiterCapacity", "20"));
        properties.put("apiml.gateway.rateLimiterRefillDuration", configOrDefault(
            "apiml_gateway_rateLimiterRefillDuration", "1"));
        properties.put("apiml.gateway.rateLimiterTokens", configOrDefault(
            "apiml_gateway_rateLimiterTokens", "20"));
        properties.put("apiml.gateway.refresh-interval-ms", configOrDefault(
            "apiml_gateway_registry_refreshIntervalMs", "30000"));
        properties.put("apiml.gateway.registry.enabled", configOrDefault(
            "apiml_gateway_registry_enabled", "false"));
        properties.put("apiml.gateway.registry.metadata-key-allow-list", configOrDefault(
            "apiml_gateway_registry_metadataKeyAllowList", ""));
        properties.put("apiml.gateway.servicesToDisableRetry", configListOrDefault(
            "apiml_gateway_servicesToDisableRetry", ""));
        properties.put("apiml.gateway.servicesToLimitRequestRate", configListOrDefault(
            "apiml_gateway_servicesToLimitRequestRate", ""));
        properties.put("apiml.health.protected", configOrDefault("apiml_health_protected", "true"));

        // start.sh:526-528
        properties.put("apiml.internal-discovery.address", ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("internal_discovery_address"),
            context.configsList("zowe_network_server_listenAddresses"),
            context.zoweList("network_server_listenAddresses"),
            ANY_ADDRESS));
        properties.put("apiml.internal-discovery.port", ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_internal_discovery_port"),
            context.configs("internal_discovery_port"),
            context.discovery("port"),
            "7553"));
        properties.put("apiml.logs.location", ZoweYamlDerivationContext.orEmpty(context.zowe("logDirectory")));

        // start.sh:531,533
        properties.put("apiml.security.allowedDomains",
            ZoweYamlDerivationContext.orEmpty(context.env("ZWE_ALLOWED_DOMAINS")));
        properties.put("apiml.security.auth.cookieProperties.cookieName",
            cookieName == null ? DEFAULT_COOKIE_NAME : cookieName);

        // start.sh:581
        properties.put("apiml.security.zosmf.applid", ZoweYamlDerivationContext.firstNonEmpty(
            context.zosmf("applId"), "IZUDFLT"));

        // start.sh:582-589
        properties.put("apiml.service.apimlId", ZoweYamlDerivationContext.orEmpty(
            ZoweYamlDerivationContext.firstNonEmpty(
                context.configs("apimlId"), context.gateway("apimlId"))));
        properties.put("apiml.service.corsAllowedMethods", configOrDefault(
            "apiml_service_corsAllowedMethods", "GET,HEAD,POST,PATCH,DELETE,PUT,OPTIONS"));
        properties.put("apiml.service.corsDefaultAllowedOrigins", configOrDefault(
            "apiml_service_corsDefaultAllowedOrigins", ""));
        properties.put("apiml.service.corsDefaultAllowedHeaders", configOrDefault(
            "apiml_service_corsDefaultAllowedHeaders", ""));
        properties.put("apiml.service.hostname", context.hostname());
        properties.put("apiml.service.port", ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("port"), context.gateway("port"), "7554"));

        // start.sh:602
        properties.put("apiml.zoweManifest",
            ZoweYamlDerivationContext.orEmpty(context.zowe("runtimeDirectory")) + "/manifest.json");

        // start.sh:631-633
        properties.put("server.address", ZoweYamlDerivationContext.firstNonEmpty(
            context.configsList("zowe_network_server_listenAddresses"),
            context.zoweList("network_server_listenAddresses"),
            ANY_ADDRESS));
        properties.put("server.maxConnectionsPerRoute", configOrDefault(
            "server_maxConnectionsPerRoute", "100"));
        properties.put("server.maxTotalConnections", configOrDefault(
            "server_maxTotalConnections", "1000"));

        // start.sh:646-649
        properties.put("server.webSocket.asyncWriteTimeout", configOrDefault(
            "server_webSocket_asyncWriteTimeout", "60000"));
        properties.put("server.webSocket.connectTimeout", configOrDefault(
            "server_webSocket_connectTimeout", "45000"));
        properties.put("server.webSocket.maxIdleTimeout", configOrDefault(
            "server_webSocket_maxIdleTimeout", "3600000"));
        properties.put("spring.cloud.gateway.server.webflux.httpclient.websocket.max-frame-payload-length",
            configOrDefault("server_webSocket_requestBufferSize", "8192"));

        // apiml-common-scripts.sh:297-300: eureka.instance.ipAddress is set only when a
        // non-empty listen address other than 0.0.0.0 is configured, otherwise it stays unset
        // so Eureka keeps its own auto-detection.
        String eurekaIpAddress = ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_service_ipAddress"),
            context.gateway("apiml_service_ipAddress"),
            context.configs("zowe_network_server_listenAddresses_0"),
            context.zowe("network_server_listenAddresses_0"));
        if (eurekaIpAddress != null && !ANY_ADDRESS.equals(eurekaIpAddress)) {
            properties.put("eureka.instance.ipAddress", eurekaIpAddress);
        }
        return properties;
    }

    /**
     * Unique cookie name from {@code apiml.security.auth.uniqueCookie} and
     * {@code zowe.cookieIdentifier} (start.sh:415-417).
     */
    static String cookieName(ZoweYamlDerivationContext context) {
        String uniqueCookie = ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_security_auth_uniqueCookie"),
            context.gateway("apiml_security_auth_uniqueCookie"),
            "false");
        if (!"true".equals(uniqueCookie)) {
            return null;
        }
        return DEFAULT_COOKIE_NAME + "." + ZoweYamlDerivationContext.orEmpty(context.zowe("cookieIdentifier"));
    }

    private String configOrDefault(String configKey, String defaultValue) {
        // The reference pattern is ZWE_configs_<key>:-ZWE_components_gateway_<key>:-<default>
        String value = ZoweYamlDerivationContext.firstNonEmpty(
            context.configs(configKey), context.gateway(configKey));
        return value == null ? defaultValue : value;
    }

    private String configListOrDefault(String configKey, String defaultValue) {
        // apiml-config.json declares the key as an array: a YAML list is joined with ","
        // by zwe's Flattener, and Spring flattening emits only key[n] entries.
        String value = ZoweYamlDerivationContext.firstNonEmpty(
            context.configsList(configKey), context.gatewayList(configKey));
        return value == null ? defaultValue : value;
    }

}
