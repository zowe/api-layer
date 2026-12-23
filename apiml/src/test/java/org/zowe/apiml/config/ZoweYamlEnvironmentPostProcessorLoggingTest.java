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
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.bootstrap.ConfigurableBootstrapContext;
import org.springframework.boot.bootstrap.DefaultBootstrapContext;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.logging.DeferredLogFactory;
import org.springframework.boot.logging.DeferredLogs;
import org.springframework.boot.support.EnvironmentPostProcessorApplicationListener;
import org.springframework.boot.support.EnvironmentPostProcessorsFactory;
import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs the real Spring Boot startup - {@code EnvironmentPostProcessor} instantiation through
 * Spring's listener, listener ordering and logging initialization - and checks that the loader
 * messages reach a logger once the logging system is ready.
 *
 * <p>The unit tests in {@link ZoweYamlEnvironmentPostProcessorTest} attach a Logback appender
 * to a logger that is already initialized and call the post-processor directly, so they cannot
 * tell whether the messages survive the startup phase in which the post-processor runs. This
 * test attaches the appender from a listener ordered after
 * {@code LoggingApplicationListener} (the listener that initializes the logging system) and
 * therefore only sees messages emitted after the logging system is initialized.</p>
 *
 * <p>The test loader is registered through an extra
 * {@code EnvironmentPostProcessorApplicationListener} instead of a test
 * {@code META-INF/spring.factories}: the test file would be the first
 * {@code META-INF/spring.factories} on the test classpath and shadow the main one that
 * {@code ServerAddressPropertiesUpdater} reads its connector definitions from.</p>
 *
 * <p>The {@code diag} profile is included the way the apiml container image does it
 * ({@code /docker/apiml.yml} sets {@code spring.profiles.include: diag,debug}): {@code diag}
 * turns off the {@code LogLevelInfoFilter} of the API ML logback configuration, which hides
 * INFO messages of {@code org.zowe.apiml} loggers unless they carry the API ML logger
 * marker.</p>
 */
class ZoweYamlEnvironmentPostProcessorLoggingTest {

    private final Map<String, String> derivedJvmSystemPropertiesBefore = new LinkedHashMap<>();
    private LoggingReadyListener loggingReadyListener;
    private Level rootLevelBefore;

    @BeforeEach
    void rememberDerivedJvmSystemProperties() {
        for (String property : ZoweYamlJvmSystemProperties.entries().keySet()) {
            derivedJvmSystemPropertiesBefore.put(property, System.getProperty(property));
        }
        // Starting a Spring application initializes the logging system of this JVM (the API ML
        // logback-spring.xml sets the root level to ERROR). Put the level back so the other
        // tests in the same JVM keep capturing whatever level they captured before.
        rootLevelBefore = rootLogger().getLevel();
    }

    private static Logger rootLogger() {
        return (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    }

    @AfterEach
    void restore() {
        System.clearProperty(ZoweYamlEnvironmentPostProcessorTestLoader.CONFIG_SYSTEM_PROPERTY);
        if (loggingReadyListener != null) {
            loggingReadyListener.detach();
            loggingReadyListener = null;
        }
        for (Map.Entry<String, String> entry : derivedJvmSystemPropertiesBefore.entrySet()) {
            if (entry.getValue() == null) {
                System.clearProperty(entry.getKey());
            } else {
                System.setProperty(entry.getKey(), entry.getValue());
            }
        }
        derivedJvmSystemPropertiesBefore.clear();
        rootLogger().setLevel(rootLevelBefore);
    }

    private List<String> startApplication(Path config) {
        System.setProperty(ZoweYamlEnvironmentPostProcessorTestLoader.CONFIG_SYSTEM_PROPERTY, config.toString());
        loggingReadyListener = new LoggingReadyListener();
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(MinimalApplication.class)
            .web(WebApplicationType.NONE)
            .listeners(loggingReadyListener, testLoaderListener())
            .run("--spring.main.web-application-type=none",
                "--spring.profiles.include=diag")) {
            assertTrue(context.isRunning());
            return loggingReadyListener.messages();
        }
    }

    /**
     * Registers the test loader through Spring's own {@code EnvironmentPostProcessor} listener
     * (same listener that instantiates the processors from {@code META-INF/spring.factories} in
     * production), injecting the {@code DeferredLogFactory} the same way. No test
     * {@code META-INF/spring.factories} is used so the main one is not shadowed.
     */
    private static EnvironmentPostProcessorApplicationListener testLoaderListener() {
        return EnvironmentPostProcessorApplicationListener.with(
            (DeferredLogFactory deferredLogFactory, ConfigurableBootstrapContext bootstrapContext) ->
                List.of(new ZoweYamlEnvironmentPostProcessorTestLoader(deferredLogFactory)));
    }

    @Test
    void givenAMergedFile_whenTheApplicationStarts_thenTheLoaderInfoAndTheLegacyWarningAreLogged(@TempDir Path tempDir)
        throws Exception {
        Path config = tempDir.resolve("zowe-merged-logging.yaml");
        Files.writeString(config, String.join("\n",
            "components:",
            "  apiml:",
            "    apiml:",
            "      security:",
            "        auth:",
            "          provider: zosmf",
            "  gateway:",
            "    apiml:",
            "      security:",
            "        auth:",
            "          zosmf:",
            "            serviceId: mockzosmf",
            ""));

        List<String> messages = startApplication(config);

        assertTrue(messages.contains("INFO Loaded merged zowe.yaml from " + config
                + ": 1 keys under components.apiml"),
            "The loader INFO line is missing from the log: " + messages);
        assertTrue(messages.contains("WARN Deprecated configuration key"
                + " components.gateway.apiml.security.auth.zosmf.serviceId is used;"
                + " move it to components.apiml.apiml.security.auth.zosmf.serviceId"),
            "The legacy key WARN line is missing from the log: " + messages);
    }

    @Test
    void givenAnUnparsableMergedFile_whenTheApplicationStarts_thenTheWarningIsLogged(@TempDir Path tempDir)
        throws Exception {
        Path config = tempDir.resolve("zowe-merged-broken.yaml");
        Files.writeString(config, "components:\n\tapiml:\n  port: 10010\n");

        List<String> messages = startApplication(config);

        assertTrue(messages.stream().anyMatch(message -> message.startsWith("WARN Cannot parse merged zowe.yaml"
                + " from ZWE_CLI_PARAMETER_CONFIG=" + config)
                && message.endsWith("No configuration loaded, startup continues.")),
            "The parse failure WARN line is missing from the log: " + messages);
    }

    @Test
    void givenTheProductionLoader_whenSpringInstantiatesIt_thenItGetsTheDeferredLogFactory() {
        // Spring Boot picks a constructor by parameter count and prefers the no-argument one
        // when the class offers it, which would silently restore the static logger whose
        // messages are lost. Keep the deferred log constructor the only public one.
        Constructor<?>[] publicConstructors = ZoweYamlEnvironmentPostProcessor.class.getConstructors();
        assertEquals(1, publicConstructors.length,
            "ZoweYamlEnvironmentPostProcessor must expose exactly one public constructor");
        assertEquals(List.of(DeferredLogFactory.class), List.of(publicConstructors[0].getParameterTypes()));

        List<org.springframework.boot.EnvironmentPostProcessor> processors =
            EnvironmentPostProcessorsFactory.fromSpringFactories(getClass().getClassLoader())
                .getEnvironmentPostProcessors(new DeferredLogs(), new DefaultBootstrapContext());
        assertTrue(processors.stream().anyMatch(ZoweYamlEnvironmentPostProcessor.class::isInstance),
            "The loader must be instantiated from META-INF/spring.factories: " + processors);
    }

    @Test
    void givenTheTestClasspath_whenTheFirstSpringFactoriesIsRead_thenItIsTheMainOneWithTheConnectorDefinitions()
        throws Exception {
        // ServerAddressPropertiesUpdater reads the first META-INF/spring.factories on the
        // classpath. A test-classpath file of the same name shadows the main one and the
        // internal discovery connector never opens (AvailabilityTest: Connection refused).
        try (InputStream stream = getClass().getClassLoader().getResourceAsStream("META-INF/spring.factories")) {
            assertNotNull(stream, "META-INF/spring.factories is missing from the test classpath");
            String factories = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(factories.contains("connector.1.portKey = apiml.internal-discovery.port"),
                "The first META-INF/spring.factories on the test classpath must be the main one with the "
                    + "ServerAddressPropertiesUpdater connector definitions, not a test shadow: " + factories);
        }
    }

    /**
     * Attaches the appender once the logging system is initialized: the
     * {@code LoggingApplicationListener} that initializes it runs with a much higher
     * precedence than an unordered listener.
     */
    static class LoggingReadyListener implements ApplicationListener<ApplicationEnvironmentPreparedEvent>, Ordered {

        private Logger logger;
        private ListAppender<ILoggingEvent> appender;

        @Override
        public void onApplicationEvent(ApplicationEnvironmentPreparedEvent event) {
            logger = (Logger) LoggerFactory.getLogger(ZoweYamlEnvironmentPostProcessor.class);
            appender = new ListAppender<>();
            appender.setContext(logger.getLoggerContext());
            appender.start();
            logger.addAppender(appender);
            // The minimal application has no auto-configuration, so nothing applies
            // logging.level.* from the API ML configuration; lift the root level of the API ML
            // logback-spring.xml (ERROR) so the loader messages are not filtered by level.
            ((Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)).setLevel(Level.INFO);
        }

        void detach() {
            if (logger != null && appender != null) {
                logger.detachAppender(appender);
                appender.stop();
            }
            logger = null;
            appender = null;
        }

        List<String> messages() {
            return appender.list.stream()
                .filter(event -> ZoweYamlEnvironmentPostProcessor.class.getName().equals(event.getLoggerName()))
                .map(event -> event.getLevel() + " " + event.getFormattedMessage())
                .toList();
        }

        @Override
        public int getOrder() {
            return Ordered.LOWEST_PRECEDENCE;
        }

    }

    @Configuration
    static class MinimalApplication {

    }

}
