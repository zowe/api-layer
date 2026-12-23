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
        SETTINGS.put("apiml.security.useInternalMapper", "false");
        SETTINGS.put("apiml.security.x509.enabled", "true");
        SETTINGS.put("apiml.security.x509.externalMapperUrl",
            "https://mock-services:10013/zss/api/v1/certificate/x509/map");
        SETTINGS.put("apiml.security.x509.externalMapperUser", "ZWESVUSR");
        SETTINGS.put("apiml.security.allowTokenRefresh", "true");
        SETTINGS.put("apiml.security.personalAccessToken.enabled", "true");
        SETTINGS.put("apiml.security.oidc.enabled", "true");
        SETTINGS.put("apiml.security.saf.urls.authenticate", "https://mock-services:10013/zss/saf/authenticate");
        SETTINGS.put("apiml.security.saf.urls.verify", "https://mock-services:10013/zss/saf/verify");
        SETTINGS.put("apiml.service.corsEnabled", "true");
        SETTINGS.put("apiml.service.corsDefaultAllowedOrigins", "https://localhost:10010,https://localhost2:10010");
        SETTINGS.put("apiml.service.ssl.key-store", "/service/client-cert.p12");
        SETTINGS.put("apiml.service.ssl.key-store-password", "password");
        SETTINGS.put("apiml.service.ssl.key-password", "password");
        SETTINGS.put("apiml.service.ssl.key-alias", "localhost");
        SETTINGS.put("apiml.service.ssl.trust-store", "/service/service.truststore.p12");
        SETTINGS.put("apiml.service.ssl.trust-store-password", "password");
        SETTINGS.put("apiml.security.ssl.verifySslCertificatesOfServices", "true");
        SETTINGS.put("apiml.security.oidc.identityMapperUser", "ZWESVUSR");
        SETTINGS.put("apiml.security.oidc.identityMapperUrl", "https://apiml:7554/zss/api/v1/certificate/dn");
        SETTINGS.put("apiml.security.oidc.registry", "");
        SETTINGS.put("apiml.security.oidc.jwks.uri", "");
        SETTINGS.put("apiml.gateway.servicesToLimitRequestRate", "discoverableclient");
        SETTINGS.put("apiml.gateway.servicesToDisableRetry", "discoverableclient");
        SETTINGS.put("apiml.gateway.cookieNameForRateLimit", "apimlAuthenticationToken");
        SETTINGS.put("server.address", "0.0.0.0");
        SETTINGS.put("server.max-http-request-header-size", "16348");
        SETTINGS.put("spring.cloud.gateway.server.webflux.httpclient.websocket.max-frame-payload-length", "3145728");
        SETTINGS.put("server.ssl.keyAlias", "localhost");
        SETTINGS.put("server.ssl.keyPassword", "password");
        SETTINGS.put("server.ssl.keyStore", "/service/server-only.p12");
        SETTINGS.put("server.ssl.keyStorePassword", "password");
        SETTINGS.put("server.ssl.trustStore", "/service/service.truststore.p12");
        SETTINGS.put("server.ssl.trustStorePassword", "password");
    }

    /**
     * Effective settings of the merged fixture the local service-registration harness passes to
     * apiml (the values that used to be ZWE_configs_* environment variables).
     */
    private static final Map<String, String> REGISTRATION_SETTINGS = new LinkedHashMap<>();

    static {
        REGISTRATION_SETTINGS.put("apiml.service.port", "10010");
        REGISTRATION_SETTINGS.put("apiml.internal-discovery.port", "10011");
        REGISTRATION_SETTINGS.put("apiml.service.hostname", "localhost");
        REGISTRATION_SETTINGS.put("apiml.discovery.allPeersUrls", "https://localhost:10011/eureka/");
        REGISTRATION_SETTINGS.put("apiml.discovery.staticApiDefinitionsDirectories", "config/local/api-defs");
        REGISTRATION_SETTINGS.put("apiml.security.allowedDomains",
            "localhost:*,localhost2:*,www.zowe.org,zowe.github.io,www.ibm.com");
        REGISTRATION_SETTINGS.put("server.ssl.enabled", "true");
        REGISTRATION_SETTINGS.put("server.ssl.keyStore", "keystore/service/service.keystore.p12");
        REGISTRATION_SETTINGS.put("server.ssl.keyStorePassword", "password");
        REGISTRATION_SETTINGS.put("server.ssl.keyAlias", "localhost");
        REGISTRATION_SETTINGS.put("server.ssl.trustStore", "keystore/service/service.truststore.p12");
        REGISTRATION_SETTINGS.put("apiml.service.ssl.key-store", "keystore/service/service.keystore.p12");
        REGISTRATION_SETTINGS.put("server.maxConnectionsPerRoute", "10");
        REGISTRATION_SETTINGS.put("server.maxTotalConnections", "100");
        REGISTRATION_SETTINGS.put("apiml.connection.timeout", "10000");
        REGISTRATION_SETTINGS.put("apiml.health.protected", "false");
        REGISTRATION_SETTINGS.put("apiml.catalog.serviceId", "apicatalog");
        REGISTRATION_SETTINGS.put("apiml.service.corsEnabled", "true");
        REGISTRATION_SETTINGS.put("apiml.security.enableStrictUrlValidation", "false");
        REGISTRATION_SETTINGS.put("apiml.security.useInternalMapper", "false");
        REGISTRATION_SETTINGS.put("apiml.security.x509.enabled", "true");
        REGISTRATION_SETTINGS.put("apiml.security.authorization.provider", "endpoint");
        REGISTRATION_SETTINGS.put("apiml.security.auth.provider", "zosmf");
        REGISTRATION_SETTINGS.put("apiml.security.auth.zosmf.serviceId", "mockzosmf");
        REGISTRATION_SETTINGS.put("apiml.security.auth.zosmf.jwtAutoconfiguration", "JWT");
        REGISTRATION_SETTINGS.put("apiml.security.auth.jwt.customAuthHeader", "customJwtHeader");
        REGISTRATION_SETTINGS.put("apiml.security.auth.passticket.customUserHeader", "customUserHeader");
        REGISTRATION_SETTINGS.put("apiml.security.auth.passticket.customAuthHeader", "customPassticketHeader");
        REGISTRATION_SETTINGS.put("otel.sdk.disabled", "false");
        REGISTRATION_SETTINGS.put("otel.resource.attributes.service.namespace",
            "GITHUB_SERVICE_REGISTRATION_IT");
        REGISTRATION_SETTINGS.put("otel.resource.attributes.deployment.environment.name", "TEST");
        REGISTRATION_SETTINGS.put("otel.exporter.otlp.protocol", "http/protobuf");
        REGISTRATION_SETTINGS.put("otel.exporter.otlp.endpoint", "http://localhost:4318");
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

    @Test
    void givenTheJGroupStabilityFixtures_whenTheLoaderReadsThemWithTheQ8RuntimeEnvironment_thenTheHarnessSettingsTakeEffect()
        throws Exception {
        Path root = ZoweYamlDerivationTestSupport.repositoryRoot();
        Map<String, String> environment = new LinkedHashMap<>();
        environment.put("ZWE_haInstance_hostname", "localhost");
        environment.put("ZWE_DISCOVERY_SERVICES_LIST",
            "https://localhost:17001/eureka/,https://localhost:27001/eureka/");
        environment.put("ZWE_ALLOWED_DOMAINS",
            "localhost:*,localhost2:*,www.zowe.org,zowe.github.io,www.ibm.com");

        Map<String, String> previous = new LinkedHashMap<>();
        for (String property : ZoweYamlJvmSystemProperties.entries().keySet()) {
            previous.put(property, System.getProperty(property));
        }
        try {
            for (int index = 0; index < 2; index++) {
                int basePort = index == 0 ? 17000 : 27000;
                Path fixture = root.resolve("integration-tests/src/test/resources/zowe-yaml-merged-jgroups-"
                    + (index + 1) + ".yaml");
                environment.put(ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE, fixture.toString());
                StandardEnvironment environmentObject = new StandardEnvironment();
                new ZoweYamlEnvironmentPostProcessor(environment::get)
                    .postProcessEnvironment(environmentObject, new SpringApplication());

                Map<String, String> expected = new LinkedHashMap<>();
                expected.put("apiml.service.port", String.valueOf(basePort + 25));
                expected.put("apiml.internal-discovery.port", String.valueOf(basePort + 1));
                expected.put("server.ssl.keyStore", "keystore/service/service.keystore.p12");
                expected.put("server.ssl.keyStorePassword", "password");
                expected.put("server.ssl.keyAlias", "localhost");
                expected.put("server.ssl.keyPassword", "password");
                expected.put("server.ssl.trustStore", "keystore/service/service.truststore.p12");
                expected.put("server.ssl.trustStorePassword", "password");
                expected.put("apiml.health.protected", "false");
                expected.put("apiml.security.authorization.provider", "dummy");
                expected.put("apiml.security.auth.provider", "saf");
                expected.put("apiml.discovery.allPeersUrls",
                    "https://localhost:17001/eureka/,https://localhost:27001/eureka/");
                expected.put("apiml.security.allowedDomains",
                    "localhost:*,localhost2:*,www.zowe.org,zowe.github.io,www.ibm.com");
                expected.put("caching.storage.mode", "infinispan");
                expected.put("caching.storage.infinispan.initialHosts",
                    "localhost[17600],localhost[27600]");
                for (Map.Entry<String, String> setting : expected.entrySet()) {
                    assertEquals(setting.getValue(), environmentObject.getProperty(setting.getKey()),
                        "JGroups fixture " + (index + 1) + " setting " + setting.getKey());
                }
                assertEquals("localhost", System.getProperty("jgroups.bind.address"));
                assertEquals(String.valueOf(basePort + 600), System.getProperty("jgroups.bind.port"));
                assertEquals(String.valueOf(basePort + 601), System.getProperty("jgroups.keyExchange.port"));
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

    @Test
    void givenTheRegistrationFixture_whenTheLoaderReadsItWithTheQ8RuntimeEnvironment_thenTheHarnessSettingsTakeEffect()
        throws Exception {
        Path fixture = ZoweYamlDerivationTestSupport.repositoryRoot()
            .resolve("integration-tests/src/test/resources/zowe-yaml-merged-registration.yaml");
        Map<String, String> environment = new LinkedHashMap<>();
        environment.put(ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE, fixture.toString());
        environment.put("ZWE_haInstance_hostname", "localhost");
        environment.put("ZWE_DISCOVERY_SERVICES_LIST", "https://localhost:10011/eureka/");
        environment.put("ZWE_STATIC_DEFINITIONS_DIR", "config/local/api-defs");
        environment.put("ZWE_ALLOWED_DOMAINS", "localhost:*,localhost2:*,www.zowe.org,zowe.github.io,www.ibm.com");

        Map<String, String> previous = new LinkedHashMap<>();
        for (String property : ZoweYamlJvmSystemProperties.entries().keySet()) {
            previous.put(property, System.getProperty(property));
        }
        try {
            StandardEnvironment environmentObject = new StandardEnvironment();
            new ZoweYamlEnvironmentPostProcessor(environment::get)
                .postProcessEnvironment(environmentObject, new SpringApplication());
            for (Map.Entry<String, String> setting : REGISTRATION_SETTINGS.entrySet()) {
                assertEquals(setting.getValue(), environmentObject.getProperty(setting.getKey()),
                    "Registration fixture setting " + setting.getKey());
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
