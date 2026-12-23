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
 * AT-TLS profiles, internal/external protocol, discovery URL rewrite and the internal URL defaults.
 *
 * <p>Reference lines: {@code scripts/apiml-common-scripts.sh:132-151} and
 * {@code apiml-package/src/main/resources/bin/start.sh:375,358-360,420-441,509,541,552,569-570,578,584,611,636,650}
 * at commit 861094c17.</p>
 */
final class ZoweYamlAttlsDerivation {

    private final ZoweYamlDerivationContext context;

    ZoweYamlAttlsDerivation(ZoweYamlDerivationContext context) {
        this.context = context;
    }

    Map<String, Object> derive() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("spring.profiles.active", profiles()); // start.sh:650
        String serverSslEnabled = ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("server_ssl_enabled"),
            context.gateway("server_ssl_enabled"),
            "true");
        properties.put("server.ssl.enabled", context.attlsServer() ? "false" : serverSslEnabled); // start.sh:422,636
        String corsEnabled = ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_service_corsEnabled"),
            context.gateway("apiml_service_corsEnabled"),
            "false");
        properties.put("apiml.service.corsEnabled", // start.sh:423,429,584
            (context.attlsServer() || context.attlsClient()) ? "true" : corsEnabled);

        String discoveryServices = discoveryServicesList();
        properties.put("apiml.discovery.allPeersUrls", discoveryServices); // start.sh:509
        properties.put("eureka.client.serviceUrl.defaultZone", discoveryServices); // start.sh:611

        String externalDomain = context.zowe("externalDomains_0");
        String externalPort = context.zowe("externalPort");
        if (externalDomain != null && !externalDomain.isEmpty()
            && externalPort != null && !externalPort.isEmpty()) {
            properties.put("apiml.service.externalUrl", // start.sh:440-441
                externalProtocol() + "://" + externalDomain + ":" + externalPort);
        }

        String baseUrl = context.internalProtocol() + "://" + context.hostname() + ":" + context.gatewayPort();
        putUrl(properties, "apiml.security.authorization.endpoint.url", // start.sh:541
            "apiml_security_authorization_endpoint_url", baseUrl + "/zss/api/v1/saf-auth");
        putUrl(properties, "apiml.security.oidc.identityMapperUrl", // start.sh:552
            "apiml_security_oidc_identityMapperUrl", baseUrl + "/zss/api/v1/certificate/dn");
        putUrl(properties, "apiml.security.saf.urls.authenticate", // start.sh:569
            "apiml_security_saf_urls_authenticate", baseUrl + "/zss/api/v1/saf/authenticate");
        putUrl(properties, "apiml.security.saf.urls.verify", // start.sh:570
            "apiml_security_saf_urls_verify", baseUrl + "/zss/api/v1/saf/verify");
        putUrl(properties, "apiml.security.x509.externalMapperUrl", // start.sh:578
            "apiml_security_x509_externalMapperUrl", baseUrl + "/zss/api/v1/certificate/x509/map");
        return properties;
    }

    String internalProtocol() {
        return context.internalProtocol();
    }

    String externalProtocol() {
        // start.sh:433-437
        String sslEnabled = ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("server_ssl_enabled"),
            context.gateway("server_ssl_enabled"),
            context.discovery("server_ssl_enabled"),
            "true");
        return ("true".equals(sslEnabled) || context.attlsServer()) ? "https" : "http";
    }

    String profiles() {
        // start.sh:358-360,375,420-430. The logging-level profile is the default "info" when unset.
        // The debug-feature profiles (start.sh:377-398) are added by the follow-up S2b step.
        String profiles = ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("spring_profiles_active"),
            context.gateway("spring_profiles_active"),
            "");
        profiles = addProfile(profiles, ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("logging_level"),
            context.gateway("logging_level"),
            "info"));
        if (context.attlsServer()) {
            profiles = addProfile(profiles, "attlsServer");
        }
        if (context.attlsClient()) {
            profiles = addProfile(profiles, "attlsClient");
        }
        return profiles;
    }

    String discoveryServicesList() {
        // apiml-common-scripts.sh:145-151
        String list = ZoweYamlDerivationContext.firstNonEmpty(
            context.env("ZWE_DISCOVERY_SERVICES_LIST"),
            "https://" + context.hostname() + ":" + context.discoveryPort() + "/eureka/");
        if (context.attlsClient()) {
            list = list.replace("https://", "http://");
        }
        return list;
    }

    private static String addProfile(String current, String profile) {
        // apiml-common-scripts.sh:50-56
        if (current == null || current.isEmpty()) {
            return profile;
        }
        return current + "," + profile;
    }

    private void putUrl(Map<String, Object> properties, String springKey, String configKey, String defaultUrl) {
        properties.put(springKey, ZoweYamlDerivationContext.firstNonEmpty(
            context.configs(configKey),
            context.gateway(configKey),
            defaultUrl));
    }

}
