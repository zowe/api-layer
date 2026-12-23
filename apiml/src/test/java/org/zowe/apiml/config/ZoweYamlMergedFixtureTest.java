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
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.StandardEnvironment;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ZoweYamlMergedFixtureTest {

    private static final Map<String, String> SETTINGS = new LinkedHashMap<>();

    static {
        SETTINGS.put("apiml.service.port", "10010");
        SETTINGS.put("apiml.internal-discovery.port", "10011");
        SETTINGS.put("apiml.service.hostname", "apiml");
        SETTINGS.put("apiml.service.apimlId", "apiml1");
        SETTINGS.put("apiml.discovery.allPeersUrls", "https://apiml:10011/eureka");
        SETTINGS.put("apiml.discovery.staticApiDefinitionsDirectories", "/api-defs;/docker/api-defs");
        SETTINGS.put("apiml.security.allowedDomains", "apiml:*,testrunner:*");
        SETTINGS.put("caching.storage.mode", "infinispan");
        SETTINGS.put("caching.storage.infinispan.standalone", "true");
        SETTINGS.put("apiml.security.auth.jwt.customAuthHeader", "customJwtHeader");
        SETTINGS.put("apiml.security.auth.passticket.customUserHeader", "customUserHeader");
        SETTINGS.put("apiml.security.auth.passticket.customAuthHeader", "customPassticketHeader");
        SETTINGS.put("apiml.security.auth.zosmf.serviceId", "mockzosmf");
        SETTINGS.put("apiml.security.authorization.provider", "dummy");
        SETTINGS.put("apiml.security.x509.enabled", "true");
        SETTINGS.put("apiml.security.allowTokenRefresh", "true");
        SETTINGS.put("apiml.security.personalAccessToken.enabled", "true");
        SETTINGS.put("apiml.security.oidc.enabled", "true");
        SETTINGS.put("apiml.security.saf.urls.authenticate", "https://mock-services:10013/zss/saf/authenticate");
        SETTINGS.put("apiml.security.saf.urls.verify", "https://mock-services:10013/zss/saf/verify");
        SETTINGS.put("apiml.service.corsEnabled", "true");
        SETTINGS.put("apiml.service.corsDefaultAllowedOrigins", "https://localhost:10010,https://localhost2:10010");
        SETTINGS.put("apiml.service.ssl.key-store", "/service/client-cert.p12");
        SETTINGS.put("apiml.service.ssl.trust-store", "/service/service.truststore.p12");
        SETTINGS.put("apiml.gateway.servicesToLimitRequestRate", "discoverableclient");
        SETTINGS.put("apiml.gateway.servicesToDisableRetry", "discoverableclient");
        SETTINGS.put("apiml.gateway.cookieNameForRateLimit", "apimlAuthenticationToken");
        SETTINGS.put("server.max-http-request-header-size", "16348");
        SETTINGS.put("spring.cloud.gateway.server.webflux.httpclient.websocket.max-frame-payload-length", "3145728");
        SETTINGS.put("server.ssl.keyStore", "/service/server-only.p12");
        SETTINGS.put("server.ssl.trustStore", "/service/service.truststore.p12");
    }

    @Test
    void givenTheMergedFixture_whenTheLoaderReadsItWithTheQ8RuntimeEnvironment_thenTheITJobSettingsTakeEffect()
        throws Exception {
        Path fixture = ZoweYamlDerivationTestSupport.repositoryRoot()
            .resolve("integration-tests/src/test/resources/zowe-yaml-merged.yaml");
        Map<String, String> environment = new LinkedHashMap<>();
        environment.put(ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE, fixture.toString());
        environment.put("ZWE_haInstance_hostname", "apiml");
        environment.put("ZWE_DISCOVERY_SERVICES_LIST", "https://apiml:10011/eureka");
        environment.put("ZWE_STATIC_DEFINITIONS_DIR", "/api-defs;/docker/api-defs");
        environment.put("ZWE_ALLOWED_DOMAINS", "apiml:*,testrunner:*");

        Map<String, String> previous = new LinkedHashMap<>();
        for (String property : ZoweYamlJvmSystemProperties.entries().keySet()) {
            previous.put(property, System.getProperty(property));
        }
        try {
            StandardEnvironment environmentObject = new StandardEnvironment();
            new ZoweYamlEnvironmentPostProcessor(environment::get)
                .postProcessEnvironment(environmentObject, new SpringApplication());
            for (Map.Entry<String, String> setting : SETTINGS.entrySet()) {
                assertEquals(setting.getValue(), environmentObject.getProperty(setting.getKey()),
                    "Fixture setting " + setting.getKey());
            }
        } finally {
            for (Map.Entry<String, String> entry : previous.entrySet()) {
                if (entry.getValue() == null) {
                    System.clearProperty(entry.getKey());
                } else {
                    System.setProperty(entry.getKey(), entry.getValue());
                }
            }
        }
    }

}
