/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.product.web;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.Ordered;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegistryPropertyAliasesEnvironmentPostProcessorTest {

    private final RegistryPropertyAliasesEnvironmentPostProcessor postProcessor =
        new RegistryPropertyAliasesEnvironmentPostProcessor();

    @Test
    void givenLegacyProperties_whenPostProcessed_thenTheyBindAsCanonicalRegistryProperties() {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("eureka.instance.hostname", "legacy-host");
        environment.setProperty("eureka.instance.ipAddress", "10.1.2.3");
        environment.setProperty("eureka.instance.securePortEnabled", "true");
        environment.setProperty("eureka.instance.metadata-map.apiml.routes.api_v1.gatewayUrl", "/api/v1");
        environment.setProperty("eureka.server.evictionIntervalTimerInMs", "1500");
        environment.setProperty("eureka.client.enabled", "false");
        environment.setProperty("eureka.client.serviceUrl.defaultZone", "https://localhost:10011/eureka/");
        environment.setProperty("apiml.gateway.eureka.instance.metadata-map.apiml.catalog.tile.id", "gateway-tile");
        environment.setProperty("apiml.catalog.eureka.instance.metadata-map.apiml.catalog.tile.id", "catalog-tile");
        environment.setProperty("apiml.caching.eureka.instance.metadata-map.apiml.catalog.tile.id", "caching-tile");

        postProcessor.postProcessEnvironment(environment, null);

        InstanceConfig instance = new InstanceConfig();
        Binder.get(environment).bind("apiml.registry.instance", Bindable.ofInstance(instance));
        assertEquals("legacy-host", instance.getHostname());
        assertEquals("10.1.2.3", instance.getIpAddress());
        assertTrue(instance.isSecurePortEnabled());
        assertEquals("/api/v1", instance.getMetadataMap().get("apiml.routes.api_v1.gatewayUrl"));
        assertEquals("legacy-host", environment.getProperty("apiml.registry.instance.hostname"));

        ClientConfig client = new ClientConfig();
        Binder.get(environment).bind("apiml.registry.client", Bindable.ofInstance(client));
        assertFalse(client.isEnabled());
        assertTrue(client.getServiceUrl().values().contains("https://localhost:10011/eureka/"));
        assertEquals("https://localhost:10011/eureka/",
            environment.getProperty("apiml.registry.client.serviceUrl.defaultZone"));

        ServerConfig server = new ServerConfig();
        Binder.get(environment).bind("apiml.registry.server", Bindable.ofInstance(server));
        assertEquals(1500, server.getEvictionIntervalTimerInMs());

        assertEquals("gateway-tile", metadataMap(environment, "apiml.gateway.registry.instance")
            .get("apiml.catalog.tile.id"));
        assertEquals("catalog-tile", metadataMap(environment, "apiml.catalog.registry.instance")
            .get("apiml.catalog.tile.id"));
        assertEquals("caching-tile", metadataMap(environment, "apiml.caching.registry.instance")
            .get("apiml.catalog.tile.id"));
    }

    @Test
    void givenBothCanonicalAndLegacyKeys_whenPostProcessed_thenCanonicalWins() {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("eureka.instance.hostname", "legacy-host");
        environment.setProperty("apiml.registry.instance.hostname", "canonical-host");
        environment.setProperty("eureka.client.serviceUrl.defaultZone", "https://legacy:10011/eureka/");
        environment.setProperty("apiml.registry.client.serviceUrl.defaultZone", "https://canonical:10011/eureka/");

        postProcessor.postProcessEnvironment(environment, null);

        InstanceConfig instance = new InstanceConfig();
        Binder.get(environment).bind("apiml.registry.instance", Bindable.ofInstance(instance));
        assertEquals("canonical-host", instance.getHostname());
        assertEquals("canonical-host", environment.getProperty("apiml.registry.instance.hostname"));
        assertEquals("https://canonical:10011/eureka/",
            environment.getProperty("apiml.registry.client.serviceUrl.defaultZone"));
        assertNoAliases(environment);
    }

    @Test
    void givenCanonicalEnvironmentVariableAndLegacyProperty_whenPostProcessed_thenCanonicalWins() {
        MockEnvironment environment = new MockEnvironment();
        environment.getPropertySources().addFirst(new SystemEnvironmentPropertySource("testEnvironment",
            Map.of("APIML_REGISTRY_INSTANCE_HOSTNAME", "canonical-from-env")));
        environment.setProperty("eureka.instance.hostname", "legacy-host");

        postProcessor.postProcessEnvironment(environment, null);

        assertEquals("canonical-from-env", environment.getProperty("apiml.registry.instance.hostname"));
        InstanceConfig instance = new InstanceConfig();
        Binder.get(environment).bind("apiml.registry.instance", Bindable.ofInstance(instance));
        assertEquals("canonical-from-env", instance.getHostname());
    }

    @Test
    void givenLegacyEnvironmentVariableNames_whenPostProcessed_thenTheyBindAsCanonicalProperties() {
        MockEnvironment environment = new MockEnvironment();
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("EUREKA_INSTANCE_IPADDRESS", "10.1.2.3");
        env.put("EUREKA_INSTANCE_SECUREPORTENABLED", "true");
        env.put("EUREKA_CLIENT_ENABLED", "false");
        env.put("EUREKA_SERVER_EVICTIONINTERVALTIMERINMS", "1500");
        env.put("APIML_CATALOG_EUREKA_INSTANCE_HOSTNAME", "catalog-host");
        env.put("APIML_CATALOG_EUREKA_INSTANCE_SECUREPORTENABLED", "true");
        environment.getPropertySources().addFirst(new SystemEnvironmentPropertySource("testEnvironment", env));

        postProcessor.postProcessEnvironment(environment, null);

        InstanceConfig instance = new InstanceConfig();
        Binder.get(environment).bind("apiml.registry.instance", Bindable.ofInstance(instance));
        assertEquals("10.1.2.3", instance.getIpAddress());
        assertTrue(instance.isSecurePortEnabled());
        // Exact camel-case lookup, as @Value placeholders use.
        assertEquals("10.1.2.3", environment.getProperty("apiml.registry.instance.ipAddress"));

        ClientConfig client = new ClientConfig();
        Binder.get(environment).bind("apiml.registry.client", Bindable.ofInstance(client));
        assertFalse(client.isEnabled());

        ServerConfig server = new ServerConfig();
        Binder.get(environment).bind("apiml.registry.server", Bindable.ofInstance(server));
        assertEquals(1500, server.getEvictionIntervalTimerInMs());

        InstanceConfig catalog = new InstanceConfig();
        Binder.get(environment).bind("apiml.catalog.registry.instance", Bindable.ofInstance(catalog));
        assertEquals("catalog-host", catalog.getHostname());
        assertTrue(catalog.isSecurePortEnabled());
    }

    @Test
    void givenLegacyProperties_whenPostProcessed_thenOneWarningNamesThem() {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("eureka.instance.hostname", "legacy-host");
        environment.setProperty("eureka.client.serviceUrl.defaultZone", "https://localhost:10011/eureka/");

        Logger logger = (Logger) LoggerFactory.getLogger(RegistryPropertyAliasesEnvironmentPostProcessor.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            postProcessor.postProcessEnvironment(environment, null);
        } finally {
            logger.detachAppender(appender);
        }

        assertEquals(1, appender.list.size());
        ILoggingEvent event = appender.list.get(0);
        assertEquals(Level.WARN, event.getLevel());
        assertTrue(event.getFormattedMessage().contains("eureka.instance.hostname"), event.getFormattedMessage());
        assertTrue(event.getFormattedMessage().contains("eureka.client.serviceUrl.defaultZone"),
            event.getFormattedMessage());
        assertTrue(event.getFormattedMessage().contains("apiml.registry"), event.getFormattedMessage());
    }

    @Test
    void givenNoLegacyProperties_whenPostProcessed_thenNoAliasSourceIsAdded() {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("apiml.registry.instance.hostname", "canonical-host");

        postProcessor.postProcessEnvironment(environment, null);

        assertNoAliases(environment);
        assertEquals("canonical-host", environment.getProperty("apiml.registry.instance.hostname"));
    }

    @Test
    void givenThePostProcessor_whenOrdered_thenItRunsBeforeBasicAuth() {
        assertEquals(Ordered.LOWEST_PRECEDENCE - 1, postProcessor.getOrder());
        assertTrue(postProcessor.getOrder() < new EurekaBasicAuthEnvironmentPostProcessor().getOrder());
    }

    private static void assertNoAliases(MockEnvironment environment) {
        assertFalse(environment.getPropertySources().stream().anyMatch(source -> source.getName()
            .startsWith(RegistryPropertyAliasesEnvironmentPostProcessor.PROPERTY_SOURCE_NAME + ":")));
    }

    @Test
    void legacyOverridesKeepTheirPrecedenceOverPackagedDefaults() {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("apiml.registry.client.registerWithEureka", "true");
        environment.setProperty("apiml.registry.instance.hostname", "packaged");
        environment.getPropertySources().addFirst(new MapPropertySource("commandLine",
            Map.of("eureka.client.registerWithEureka", "false", "eureka.instance.hostname", "command-line")));
        environment.getPropertySources().addFirst(new SystemEnvironmentPropertySource("testEnvironment",
            Map.of("EUREKA_INSTANCE_HOSTNAME", "environment")));

        postProcessor.postProcessEnvironment(environment, null);
        postProcessor.postProcessEnvironment(environment, null);

        assertEquals("false", environment.getProperty("apiml.registry.client.registerWithEureka"));
        assertFalse(Binder.get(environment).bind("apiml.registry.client.register-with-eureka", Boolean.class).get());
        assertEquals("environment", environment.getProperty("apiml.registry.instance.hostname"));
        assertEquals("environment", Binder.get(environment).bind("apiml.registry.instance.hostname", String.class).get());
    }

    private static Map<String, String> metadataMap(MockEnvironment environment, String prefix) {
        MetadataConfig config = new MetadataConfig();
        Binder.get(environment).bind(prefix, Bindable.ofInstance(config));
        return config.getMetadataMap();
    }

    static class InstanceConfig {

        private String hostname;
        private String ipAddress;
        private boolean securePortEnabled;
        private Map<String, String> metadataMap = new LinkedHashMap<>();

        public String getHostname() {
            return hostname;
        }

        public void setHostname(String hostname) {
            this.hostname = hostname;
        }

        public String getIpAddress() {
            return ipAddress;
        }

        public void setIpAddress(String ipAddress) {
            this.ipAddress = ipAddress;
        }

        public boolean isSecurePortEnabled() {
            return securePortEnabled;
        }

        public void setSecurePortEnabled(boolean securePortEnabled) {
            this.securePortEnabled = securePortEnabled;
        }

        public Map<String, String> getMetadataMap() {
            return metadataMap;
        }

        public void setMetadataMap(Map<String, String> metadataMap) {
            this.metadataMap = metadataMap;
        }

    }

    static class ClientConfig {

        private boolean enabled = true;
        private Map<String, String> serviceUrl = new LinkedHashMap<>();

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public Map<String, String> getServiceUrl() {
            return serviceUrl;
        }

        public void setServiceUrl(Map<String, String> serviceUrl) {
            this.serviceUrl = serviceUrl;
        }

    }

    static class ServerConfig {

        private long evictionIntervalTimerInMs;

        public long getEvictionIntervalTimerInMs() {
            return evictionIntervalTimerInMs;
        }

        public void setEvictionIntervalTimerInMs(long evictionIntervalTimerInMs) {
            this.evictionIntervalTimerInMs = evictionIntervalTimerInMs;
        }

    }

    static class MetadataConfig {

        private Map<String, String> metadataMap = new LinkedHashMap<>();

        public Map<String, String> getMetadataMap() {
            return metadataMap;
        }

        public void setMetadataMap(Map<String, String> metadataMap) {
            this.metadataMap = metadataMap;
        }

    }

}
