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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ZoweYamlEnvironmentPostProcessorTest {

    private static final String FIXTURES = "/org/zowe/apiml/config/fixtures/";

    private Logger postProcessorLogger;
    private ListAppender<ILoggingEvent> logAppender;
    private final Map<String, String> derivedJvmSystemPropertiesBefore = new LinkedHashMap<>();

    @BeforeEach
    void rememberDerivedJvmSystemPropertiesAndAttachLogAppender() {
        for (String property : ZoweYamlJvmSystemProperties.entries().keySet()) {
            derivedJvmSystemPropertiesBefore.put(property, System.getProperty(property));
        }
        postProcessorLogger = (Logger) LoggerFactory.getLogger(ZoweYamlEnvironmentPostProcessor.class);
        logAppender = new ListAppender<>();
        logAppender.start();
        postProcessorLogger.addAppender(logAppender);
    }

    @AfterEach
    void detachLogAppenderAndRestoreDerivedJvmSystemProperties() {
        postProcessorLogger.detachAppender(logAppender);
        for (Map.Entry<String, String> entry : derivedJvmSystemPropertiesBefore.entrySet()) {
            if (entry.getValue() == null) {
                System.clearProperty(entry.getKey());
            } else {
                System.setProperty(entry.getKey(), entry.getValue());
            }
        }
        derivedJvmSystemPropertiesBefore.clear();
    }

    private static String fixturePath(String name) throws Exception {
        return Path.of(Objects.requireNonNull(
            ZoweYamlEnvironmentPostProcessorTest.class.getResource(FIXTURES + name), "Missing fixture " + name).toURI()).toString();
    }

    private ConfigurableEnvironment process(Map<String, String> variables) {
        return process(variables, new StandardEnvironment());
    }

    private ConfigurableEnvironment process(Map<String, String> variables, ConfigurableEnvironment environment) {
        new ZoweYamlEnvironmentPostProcessor(variables::get)
            .postProcessEnvironment(environment, new SpringApplication());
        return environment;
    }

    private List<String> messages(Level level) {
        return logAppender.list.stream()
            .filter(event -> event.getLevel() == level)
            .map(ILoggingEvent::getFormattedMessage)
            .toList();
    }

    @Test
    void givenBothVariables_whenTheHaFileExists_thenTheHaFileWinsOverTheGlobalFile() throws Exception {
        String haFile = fixturePath("ha-instance.yaml");
        String globalFile = fixturePath("global.yaml");

        ConfigurableEnvironment environment = process(Map.of(
            ZoweYamlEnvironmentPostProcessor.HA_CONFIG_VARIABLE, haFile,
            ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE, globalFile));

        assertEquals("saf", environment.getProperty("apiml.security.auth.provider"));
        assertEquals("saf", environment.getProperty("apiml.security.auth.provider", String.class, "default"));
        List<String> info = messages(Level.INFO);
        assertEquals(1, info.size());
        assertTrue(info.get(0).contains("Loaded merged zowe.yaml from " + haFile), info.get(0));
        assertTrue(info.get(0).contains("keys under components.apiml"), info.get(0));
    }

    @Test
    void givenOnlyGlobalVariable_whenItPointsToAFile_thenItsComponentsApimlSubtreeIsLoaded() throws Exception {
        String globalFile = fixturePath("global.yaml");

        ConfigurableEnvironment environment = process(Map.of(
            ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE, globalFile));

        assertEquals("zosmf", environment.getProperty("apiml.security.auth.provider"));
        List<String> info = messages(Level.INFO);
        assertEquals(1, info.size());
        assertTrue(info.get(0).matches("Loaded merged zowe.yaml from .*: \\d+ keys under components\\.apiml"), info.get(0));
    }

    @Test
    void givenNoVariable_whenPostProcessing_thenNothingIsLoaded() {
        StandardEnvironment environment = new StandardEnvironment();
        int sourcesBefore = environment.getPropertySources().size();

        process(Map.of(), environment);

        assertEquals(sourcesBefore, environment.getPropertySources().size());
        assertNull(environment.getProperty("apiml.security.auth.provider"));
        assertTrue(messages(Level.INFO).isEmpty());
        assertTrue(messages(Level.WARN).isEmpty());
    }

    @Test
    void givenMissingFile_whenPostProcessing_thenOneWarningIsLoggedAndStartupContinues() {
        StandardEnvironment environment = new StandardEnvironment();
        int sourcesBefore = environment.getPropertySources().size();
        String missing = "/does/not/exist/zowe-merged.yaml";

        process(Map.of(ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE, missing), environment);

        assertEquals(sourcesBefore, environment.getPropertySources().size());
        List<String> warnings = messages(Level.WARN);
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).contains(ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE), warnings.get(0));
        assertTrue(warnings.get(0).contains(missing), warnings.get(0));
        assertTrue(messages(Level.INFO).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "FILE(/etc/zowe/zowe.yaml)",
        "PARMLIB(ZOWE.ZOWE.ZOWE)",
        "/etc/zowe/zowe.yaml:/etc/zowe/zowe-2.yaml"
    })
    void givenVariableWithNonPlainPathValue_whenPostProcessing_thenOneWarningIsLoggedAndNothingIsLoaded(String value) {
        StandardEnvironment environment = new StandardEnvironment();
        int sourcesBefore = environment.getPropertySources().size();

        process(Map.of(ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE, value), environment);

        assertEquals(sourcesBefore, environment.getPropertySources().size());
        List<String> warnings = messages(Level.WARN);
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).contains(ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE), warnings.get(0));
        assertTrue(warnings.get(0).contains(value), warnings.get(0));
    }

    @Test
    void givenMergedFile_whenLoaded_thenItsPropertySourceIsDirectlyAfterSystemEnvironment() throws Exception {
        ConfigurableEnvironment environment = process(Map.of(
            ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE, fixturePath("global.yaml")));

        List<String> names = environment.getPropertySources().stream().map(PropertySource::getName).toList();
        int systemEnvironment = names.indexOf("systemEnvironment");
        assertTrue(systemEnvironment >= 0, "StandardEnvironment has systemEnvironment");
        assertEquals("zoweYaml:components.apiml", names.get(systemEnvironment + 1), names.toString());
    }

    @Test
    void givenEnvironmentVariableAndMergedFile_whenBothSetTheSameProperty_thenTheEnvironmentVariableWins() throws Exception {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().replace("systemEnvironment",
            new SystemEnvironmentPropertySource("systemEnvironment", Map.of("APIML_SERVICE_PORT", "1234")));

        process(Map.of(ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE, fixturePath("precedence.yaml")), environment);

        assertEquals("1234", environment.getProperty("apiml.service.port"));
    }

    @Test
    void givenSystemPropertyAndMergedFile_whenBothSetTheSameProperty_thenTheSystemPropertyWins() throws Exception {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().replace("systemProperties",
            new MapPropertySource("systemProperties", Map.of("apiml.service.port", "2222")));

        process(Map.of(ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE, fixturePath("precedence.yaml")), environment);

        assertEquals("2222", environment.getProperty("apiml.service.port"));
    }

    @Test
    void givenMergedFileAndPackagedApplicationYml_whenBothSetAProperty_thenTheMergedFileWins() throws Exception {
        StandardEnvironment baseline = new StandardEnvironment();
        ConfigDataEnvironmentPostProcessor.applyTo(baseline);
        assertEquals("gateway", baseline.getProperty("spring.application.name"),
            "The packaged application.yml must supply the default for this test to be meaningful");

        StandardEnvironment environment = new StandardEnvironment();

        process(Map.of(ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE,
            fixturePath("beats-application-yml.yaml")), environment);
        ConfigDataEnvironmentPostProcessor.applyTo(environment);

        assertEquals("merged-app", environment.getProperty("spring.application.name"));
    }

    @Test
    void givenProfileActivatedFromMergedFile_whenConfigDataIsProcessed_thenTheProfileSpecificDocumentIsApplied() throws Exception {
        StandardEnvironment environment = new StandardEnvironment();

        ZoweYamlEnvironmentPostProcessor postProcessor = new ZoweYamlEnvironmentPostProcessor(
            Map.of(ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE, fixturePath("profile-activation.yaml"))::get);
        assertTrue(postProcessor.getOrder() < ConfigDataEnvironmentPostProcessor.ORDER,
            "The loader must run before ConfigDataEnvironmentPostProcessor");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());
        ConfigDataEnvironmentPostProcessor.applyTo(environment);

        assertEquals("profile-document-active", environment.getProperty("zowe.yaml.profileTest.marker"));
    }

    @Test
    void givenYamlListUnderComponentsApiml_whenLoaded_thenTheListElementsAreAvailableAsIndexedProperties() throws Exception {
        ConfigurableEnvironment environment = process(Map.of(
            ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE, fixturePath("list.yaml")));

        assertEquals("https://eureka-1:8761/eureka/",
            environment.getProperty("apiml.service.additionalRegistration[0].discoveryServiceUrls"));
        assertEquals("/api/v1",
            environment.getProperty("apiml.service.additionalRegistration[0].routes[0].gatewayUrl"));
        assertEquals("/service/api/v1",
            environment.getProperty("apiml.service.additionalRegistration[0].routes[0].serviceUrl"));
    }

    @Test
    void givenKeysWithDifferentSpringNames_whenLoaded_thenTheAliasTableProvidesTheSpringProperties() throws Exception {
        ConfigurableEnvironment environment = process(Map.of(
            ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE, fixturePath("alias.yaml")));

        assertEquals("9000", environment.getProperty("apiml.service.port"));
        assertEquals("gw1", environment.getProperty("apiml.service.apimlId"));
        assertEquals("memory", environment.getProperty("caching.storage.mode"));
        assertTrue(messages(Level.WARN).isEmpty());
    }

    @Test
    void givenDeprecatedPathAlias_whenItSuppliesTheValue_thenTheValueIsUsedAndTheReplacementIsWarned() throws Exception {
        ConfigurableEnvironment environment = process(Map.of(
            ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE, fixturePath("deprecated-alias.yaml")));

        assertEquals("redis", environment.getProperty("caching.storage.mode"));
        List<String> warnings = messages(Level.WARN);
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).contains("components.apiml.storage.mode"), warnings.get(0));
        assertTrue(warnings.get(0).contains("components.apiml.apiml.storage.mode"), warnings.get(0));
    }

    @Test
    void givenDeprecatedPathAliasWithSeveralSpringNames_whenItSuppliesTheValues_thenAllBindAndOneWarningIsLogged() throws Exception {
        ConfigurableEnvironment environment = process(Map.of(
            ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE, fixturePath("deprecated-virtual-threads.yaml")));

        assertEquals("true", environment.getProperty("org.infinispan.threads.virtual"));
        assertEquals("true", environment.getProperty("jgroups.thread.virtual"));
        List<String> warnings = messages(Level.WARN);
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("components.apiml.storage.infinispan.useVirtualThreads"), warnings.get(0));
        assertTrue(warnings.get(0).contains("components.apiml.apiml.storage.infinispan.useVirtualThreads"), warnings.get(0));
    }

    @Test
    void givenComponentsApimlAndLegacyNamespaceSet_whenBothSetTheSameKey_thenComponentsApimlWinsWithoutWarning() throws Exception {
        ConfigurableEnvironment environment = process(Map.of(
            ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE, fixturePath("legacy-both.yaml")));

        assertEquals("saf", environment.getProperty("apiml.security.auth.provider"));
        assertTrue(messages(Level.WARN).isEmpty(), messages(Level.WARN).toString());
    }

    @Test
    void givenOnlyLegacyNamespaceSet_whenItSuppliesTheValue_thenItIsUsedWithExactlyOneWarning() throws Exception {
        ConfigurableEnvironment environment = process(Map.of(
            ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE, fixturePath("legacy-only.yaml")));

        assertEquals("saf", environment.getProperty("apiml.security.auth.provider"));
        List<String> warnings = messages(Level.WARN);
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("components.gateway.apiml.security.auth.provider"), warnings.get(0));
        assertTrue(warnings.get(0).contains("components.apiml.apiml.security.auth.provider"), warnings.get(0));
    }

    @Test
    void givenOnlyLegacyNamespaceSet_whenDerivedPropertiesCoverTheSpringNames_thenEachLegacyKeyWarnsOnceAndTheValueIsUnchanged() throws Exception {
        ConfigurableEnvironment environment = process(Map.of(
            ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE, fixturePath("legacy-derived.yaml")));

        assertEquals("https://legacy/zss", environment.getProperty("apiml.security.x509.externalMapperUrl"));
        assertEquals("true", environment.getProperty("apiml.service.corsEnabled"));
        assertEquals("false", environment.getProperty("server.ssl.enabled"));
        assertEquals("legacy-user", environment.getProperty("apiml.discovery.userid"));
        assertEquals("legacy-pass", environment.getProperty("apiml.discovery.password"));
        List<String> warnings = messages(Level.WARN);
        assertEquals(5, warnings.size(), warnings.toString());
        assertLegacyWarning(warnings, "components.gateway.apiml.security.x509.externalMapperUrl",
            "components.apiml.apiml.security.x509.externalMapperUrl");
        assertLegacyWarning(warnings, "components.gateway.apiml.service.corsEnabled",
            "components.apiml.apiml.service.corsEnabled");
        assertLegacyWarning(warnings, "components.gateway.server.ssl.enabled",
            "components.apiml.server.ssl.enabled");
        assertLegacyWarning(warnings, "components.discovery.apiml.discovery.userid",
            "components.apiml.apiml.discovery.userid");
        assertLegacyWarning(warnings, "components.discovery.apiml.discovery.password",
            "components.apiml.apiml.discovery.password");
    }

    private static void assertLegacyWarning(List<String> warnings, String legacyKey, String replacementKey) {
        List<String> matching = warnings.stream().filter(message -> message.contains(legacyKey + " ")).toList();
        assertEquals(1, matching.size(), "Expected one warning for " + legacyKey + ": " + warnings);
        assertTrue(matching.get(0).contains(replacementKey), matching.get(0));
    }

    @Test
    void givenNeitherLegacyNamespaceSet_whenComponentsApimlSuppliesTheValue_thenNoLegacyWarningIsLogged() throws Exception {
        ConfigurableEnvironment environment = process(Map.of(
            ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE, fixturePath("neither.yaml")));

        assertEquals("saf", environment.getProperty("apiml.security.auth.provider"));
        assertTrue(messages(Level.WARN).isEmpty(), messages(Level.WARN).toString());
    }

    @Test
    void givenTwoLegacyNamespacesSet_whenGatewayHasHigherPriority_thenGatewaySuppliesTheValueAndWarnsOnce() throws Exception {
        ConfigurableEnvironment environment = process(Map.of(
            ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE, fixturePath("legacy-gateway-vs-discovery.yaml")));

        assertEquals("zosmf", environment.getProperty("apiml.security.auth.provider"));
        List<String> warnings = messages(Level.WARN);
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("components.gateway.apiml.security.auth.provider"), warnings.get(0));
    }

    @Test
    void givenKeyReadFromSpecificLegacyNamespace_whenAnotherLegacyNamespaceSetsItToo_thenTheMappedNamespaceWins() throws Exception {
        ConfigurableEnvironment environment = process(Map.of(
            ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE, fixturePath("legacy-discovery-onlywarn.yaml")));

        assertEquals("false", environment.getProperty("apiml.security.domains.onlyWarn"));
        List<String> warnings = messages(Level.WARN);
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("components.discovery.apiml.security.domains.onlyWarn"), warnings.get(0));
    }

    @Test
    void givenUnresolvedTemplateUnderComponentsApiml_whenLoaded_thenStartupStopsNamingTheKey() throws Exception {
        Map<String, String> variables = Map.of(
            ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE, fixturePath("template.yaml"));

        IllegalStateException exception = assertThrows(IllegalStateException.class, () -> process(variables));

        assertTrue(exception.getMessage().contains("components.apiml.apiml.security.auth.provider"), exception.getMessage());
        assertTrue(exception.getMessage().contains("configmgr must resolve the template"), exception.getMessage());
    }

    @Test
    void givenSpringFactories_whenRead_thenTheLoaderIsRegisteredNextToServerAddressPropertiesUpdater() throws Exception {
        StringBuilder factories = new StringBuilder();
        java.util.Enumeration<java.net.URL> resources = getClass().getClassLoader().getResources("META-INF/spring.factories");
        while (resources.hasMoreElements()) {
            try (java.io.InputStream stream = resources.nextElement().openStream()) {
                factories.append(new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)).append('\n');
            }
        }
        String content = factories.toString();

        assertTrue(content.lines().anyMatch(line -> line.startsWith("org.springframework.boot.EnvironmentPostProcessor=")
            && line.contains("org.zowe.apiml.product.config.ServerAddressPropertiesUpdater")
            && line.contains("org.zowe.apiml.config.ZoweYamlEnvironmentPostProcessor")), content);
        assertTrue(content.contains("org.zowe.apiml.product.config.ServerAddressPropertiesUpdater.connector.1.portKey = apiml.internal-discovery.port"),
            content);
    }

    @Test
    void givenYamlListFormOfArrayKeys_whenLoaded_thenTheDerivedSpringPropertiesAreCommaJoined() throws Exception {
        ConfigurableEnvironment environment = process(Map.of(
            ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE, fixturePath("arrays.yaml")));

        assertEquals("a,b", environment.getProperty("apiml.gateway.servicesToLimitRequestRate"));
        assertEquals("x,y", environment.getProperty("apiml.gateway.servicesToDisableRetry"));
        assertEquals("a", environment.getProperty("apiml.gateway.servicesToLimitRequestRate[0]"));
        assertEquals("DEBUG", environment.getProperty("logging.level.org.zowe.apiml"));
        assertEquals("TRACE", environment.getProperty("logging.level.org.apache.http"));
    }

    @Test
    void givenLegacyGatewayYamlList_whenLoaded_thenTheDerivedSpringPropertyIsCommaJoined() throws Exception {
        ConfigurableEnvironment environment = process(Map.of(
            ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE, fixturePath("arrays-legacy-gateway.yaml")));

        assertEquals("zosmf,discoverableclient", environment.getProperty("apiml.gateway.servicesToDisableRetry"));
    }

    @Test
    void givenUnresolvedTemplateUnderLegacyNamespace_whenLoaded_thenStartupStopsNamingTheKey() throws Exception {
        Map<String, String> variables = Map.of(
            ZoweYamlEnvironmentPostProcessor.CLI_CONFIG_VARIABLE, fixturePath("template-legacy.yaml"));

        IllegalStateException exception = assertThrows(IllegalStateException.class, () -> process(variables));

        assertTrue(exception.getMessage().contains("components.gateway.apiml.security.auth.provider"), exception.getMessage());
        assertTrue(exception.getMessage().contains("configmgr must resolve the template"), exception.getMessage());
    }

}
