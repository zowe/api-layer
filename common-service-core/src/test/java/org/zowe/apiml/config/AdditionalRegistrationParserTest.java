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
import com.google.common.collect.ImmutableMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ByteArrayResource;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static java.util.Collections.emptyList;
import static java.util.Collections.singletonList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class AdditionalRegistrationParserTest {

    private final AdditionalRegistrationParser parser = new AdditionalRegistrationParser();

    @Nested
    class GivenInvalidEnvironmentPropertiesAreProvided {
        @Test
        void shouldParseEmptyListFromNullMap() {
            List<AdditionalRegistration> registrations = parser.extractAdditionalRegistrations(null);
            assertThat(registrations).isEmpty();
        }

        @Test
        void shouldParseEmptyListFromIrrelevantMap() {

            List<AdditionalRegistration> registrations = parser.extractAdditionalRegistrations(ImmutableMap.of("someKey", "someValue"));
            assertThat(registrations).isEmpty();
        }

        @Test
        void shouldParseEmptyListFromEmptyValues() {
            Map<String, String> allProperties = ImmutableMap.of(
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_DISCOVERYSERVICEURLS", "",
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_ROUTES_0_SERVICEURL", "",
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_ROUTES_0_GATEWAYURL", "");
            List<AdditionalRegistration> registrations = parser.extractAdditionalRegistrations(allProperties);
            assertThat(registrations).isEmpty();
        }

        @Test
        void shouldParseBadRoutesIndexToEmptyRoutes() {
            Map<String, String> allProperties = ImmutableMap.of(
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_DISCOVERYSERVICEURLS", "https://eureka",
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_ROUTES_A_SERVICEURL", "/",
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_ROUTES_A_GATEWAYURL", "/");
            List<AdditionalRegistration> registrations = parser.extractAdditionalRegistrations(allProperties);

            assertThat(registrations).containsExactly(AdditionalRegistration.builder().discoveryServiceUrls("https://eureka").routes(emptyList()).build());
        }

        @Test
        void shouldIgnoreARouteIndexAboveTheLimitWithAWarning() {
            Map<String, String> allProperties = ImmutableMap.of(
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_DISCOVERYSERVICEURLS", "https://eureka",
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_ROUTES_101_SERVICEURL", "/too-far",
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_ROUTES_0_GATEWAYURL", "/api/v1");
            Logger logger = (Logger) LoggerFactory.getLogger(AdditionalRegistrationParser.class);
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.start();
            logger.addAppender(appender);
            List<AdditionalRegistration> registrations;
            try {
                registrations = parser.extractAdditionalRegistrations(allProperties);
            } finally {
                logger.detachAppender(appender);
            }

            assertThat(registrations).containsExactly(AdditionalRegistration.builder()
                .discoveryServiceUrls("https://eureka")
                .routes(singletonList(new AdditionalRegistration.Route("/api/v1", null)))
                .build());
            assertThat(appender.list)
                .extracting(ILoggingEvent::getLevel, ILoggingEvent::getFormattedMessage)
                .containsExactly(tuple(Level.WARN,
                    "Ignoring route of additional registration 0: the route index 101 is outside 0..100"));
        }

        @Test
        void shouldIgnoreARouteIndexThatOverflowsAnIntegerInsteadOfFailingStartup() {
            Map<String, String> allProperties = ImmutableMap.of(
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_DISCOVERYSERVICEURLS", "https://eureka",
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_ROUTES_2147483648_SERVICEURL", "/overflow");

            List<AdditionalRegistration> registrations = parser.extractAdditionalRegistrations(allProperties);

            assertThat(registrations).containsExactly(AdditionalRegistration.builder()
                .discoveryServiceUrls("https://eureka")
                .routes(emptyList())
                .build());
        }

        @Test
        void shouldAcceptTheHighestAllowedRouteIndex() {
            Map<String, String> allProperties = ImmutableMap.of(
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_DISCOVERYSERVICEURLS", "https://eureka",
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_ROUTES_100_SERVICEURL", "/last");

            List<AdditionalRegistration> registrations = parser.extractAdditionalRegistrations(allProperties);

            assertThat(registrations).containsExactly(AdditionalRegistration.builder()
                .discoveryServiceUrls("https://eureka")
                .routes(singletonList(new AdditionalRegistration.Route(null, "/last")))
                .build());
        }

        private List<AdditionalRegistration> extractCapturingWarnings(Map<String, String> allProperties, ListAppender<ILoggingEvent> appender) {
            Logger logger = (Logger) LoggerFactory.getLogger(AdditionalRegistrationParser.class);
            appender.start();
            logger.addAppender(appender);
            try {
                return parser.extractAdditionalRegistrations(allProperties);
            } finally {
                logger.detachAppender(appender);
            }
        }

        @Test
        void shouldIgnoreARouteIndexBeyondTheLongRangeWithAWarning() {
            Map<String, String> allProperties = ImmutableMap.of(
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_DISCOVERYSERVICEURLS", "https://eureka",
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_ROUTES_99999999999999999999_SERVICEURL", "/overflow",
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_ROUTES_0_GATEWAYURL", "/api/v1");
            ListAppender<ILoggingEvent> appender = new ListAppender<>();

            List<AdditionalRegistration> registrations = extractCapturingWarnings(allProperties, appender);

            assertThat(registrations).containsExactly(AdditionalRegistration.builder()
                .discoveryServiceUrls("https://eureka")
                .routes(singletonList(new AdditionalRegistration.Route("/api/v1", null)))
                .build());
            assertThat(appender.list)
                .extracting(ILoggingEvent::getLevel, ILoggingEvent::getFormattedMessage)
                .containsExactly(tuple(Level.WARN,
                    "Ignoring route of additional registration 0: the route index 99999999999999999999 is outside 0..100"));
        }

        @Test
        void shouldParseLeadingZeroIndexesAsDecimal() {
            Map<String, String> allProperties = ImmutableMap.of(
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_DISCOVERYSERVICEURLS", "https://eureka",
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_ROUTES_08_SERVICEURL", "/eight",
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_ROUTES_010_GATEWAYURL", "/ten",
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_09_DISCOVERYSERVICEURLS", "https://eureka-9");

            List<AdditionalRegistration> registrations = parser.extractAdditionalRegistrations(allProperties);

            assertThat(registrations).hasSize(2);
            AdditionalRegistration first = registrations.get(0);
            assertThat(first.getDiscoveryServiceUrls()).isEqualTo("https://eureka");
            // 08 is route 8 and 010 is route 10 (decimal, not octal): two distinct routes in index order
            assertThat(first.getRoutes()).containsExactly(
                new AdditionalRegistration.Route(null, "/eight"),
                new AdditionalRegistration.Route("/ten", null));
            assertThat(registrations.get(1)).isEqualTo(new AdditionalRegistration("https://eureka-9", emptyList()));
        }

        @Test
        void shouldIgnoreARegistrationIndexOutOfTheIntegerRangeWithAWarning() {
            Map<String, String> allProperties = ImmutableMap.of(
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_DISCOVERYSERVICEURLS", "https://eureka",
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_2147483648_DISCOVERYSERVICEURLS", "https://ignored",
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_2147483648_ROUTES_0_SERVICEURL", "/ignored");
            ListAppender<ILoggingEvent> appender = new ListAppender<>();

            List<AdditionalRegistration> registrations = extractCapturingWarnings(allProperties, appender);

            assertThat(registrations).containsExactly(AdditionalRegistration.builder()
                .discoveryServiceUrls("https://eureka")
                .routes(emptyList())
                .build());
            assertThat(appender.list)
                .hasSize(2)
                .allMatch(event -> event.getLevel() == Level.WARN)
                .extracting(ILoggingEvent::getFormattedMessage)
                .allMatch(message -> message.contains("2147483648"));
        }

        @Test
        void shouldParseBadIndexToEmptyRegistrations() {
            Map<String, String> allProperties = ImmutableMap.of(
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION__DISCOVERYSERVICEURLS", "https://eureka");
            List<AdditionalRegistration> registrations = parser.extractAdditionalRegistrations(allProperties);

            assertThat(registrations).isEmpty();
        }
    }

    @Nested
    class GivenValidEnvironmentPropertiesAreProvided {

        private final Map<String, String> envProperties = new TreeMap<>();

        @BeforeEach
        void setUp() {
            envProperties.putAll(
                ImmutableMap.of(
                    "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_DISCOVERYSERVICEURLS", "https://eureka",
                    "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_ROUTES_0_SERVICEURL", "/",
                    "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_ROUTES_0_GATEWAYURL", "/")
            );
        }

        @Test
        void shouldParseFirstAdditionalRegistration() {

            List<AdditionalRegistration> registrations = parser.extractAdditionalRegistrations(envProperties);

            AdditionalRegistration expectedRegistration = new AdditionalRegistration("https://eureka", singletonList(new AdditionalRegistration.Route("/", "/")));

            assertThat(registrations).hasSize(1);
            assertThat(registrations.get(0)).isEqualTo(expectedRegistration);
        }

        @Test
        void shouldParseAdditionalRegistrationWithoutRoutes() {
            envProperties.put("ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_1_DISCOVERYSERVICEURLS", "https://eureka-2");
            envProperties.put("ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_1_ROUTES_0_SERVICEURL", "");
            envProperties.put("ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_1_ROUTES_0_GATEWAYURL", null);

            List<AdditionalRegistration> registrations = parser.extractAdditionalRegistrations(envProperties);

            AdditionalRegistration expectedSecondRegistration = new AdditionalRegistration("https://eureka-2", Collections.emptyList());

            assertThat(registrations).hasSize(2);
            assertThat(registrations.get(1)).isEqualTo(expectedSecondRegistration);
        }

        @Test
        void shouldParseAdditionalRegistrationWithPartiallyDefinedRoutes() {
            Map<String, String> properties = new HashMap<>();
            properties.put("ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_1_DISCOVERYSERVICEURLS", "https://eureka-2");
            properties.put("ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_1_ROUTES_0_SERVICEURL", "");
            properties.put("ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_1_ROUTES_0_GATEWAYURL", null);
            properties.put("ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_1_ROUTES_1_SERVICEURL", "/serviceUrl");
            properties.put("ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_1_ROUTES_1_GATEWAYURL", null);
            properties.put("ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_1_ROUTES_2_SERVICEURL", null);
            properties.put("ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_1_ROUTES_2_GATEWAYURL", "/gatewayUrl");

            List<AdditionalRegistration> registrations = parser.extractAdditionalRegistrations(properties);

            AdditionalRegistration expectedSecondRegistration = new AdditionalRegistration("https://eureka-2", Arrays.asList(new AdditionalRegistration.Route(null, "/serviceUrl"), new AdditionalRegistration.Route("/gatewayUrl", null)));

            assertThat(registrations).hasSize(1);
            assertThat(registrations.get(0).getRoutes()).hasSize(2);
            assertThat(registrations.get(0)).isEqualTo(expectedSecondRegistration);
        }

        @Test
        void shouldParseAdditionalRegistrationCaseInsensitively() {
            Map<String, String> properties = new HashMap<>();
            properties.put("ZWE_configs_apiml_service_additionalRegistration_0_discoveryServiceUrls", "https://eureka-service");
            properties.put("ZWE_configs_apiml_service_additionalRegistration_0_routes_0_serviceUrl", "/serviceUrl");
            properties.put("ZWE_configs_apiml_service_additionalRegistration_0_routes_0_gatewayUrl", "/gatewayUrl");

            List<AdditionalRegistration> registrations = parser.extractAdditionalRegistrations(properties);

            AdditionalRegistration expectedSecondRegistration = new AdditionalRegistration("https://eureka-service", singletonList(new AdditionalRegistration.Route("/gatewayUrl", "/serviceUrl")));
            assertThat(registrations).hasSize(1);
            assertThat(registrations.get(0).getRoutes()).hasSize(1);
            assertThat(registrations.get(0)).isEqualTo(expectedSecondRegistration);
        }
    }

    @Nested
    class GivenSpringPropertiesAreProvided {

        private StandardEnvironment environmentFromYaml(String yaml) {
            YamlPropertiesFactoryBean yamlFactory = new YamlPropertiesFactoryBean();
            yamlFactory.setResources(new ByteArrayResource(yaml.getBytes(StandardCharsets.UTF_8)));
            StandardEnvironment environment = new StandardEnvironment();
            environment.getPropertySources().addFirst(new PropertiesPropertySource("yaml", yamlFactory.getObject()));
            return environment;
        }

        @Test
        void shouldParseYamlListOfRegistrations() {
            StandardEnvironment environment = environmentFromYaml(
                """
                apiml:
                  service:
                    additionalRegistration:
                      - discoveryServiceUrls: https://eureka-1:8761/eureka/,https://eureka-2:8761/eureka/
                        routes:
                          - gatewayUrl: /api/v1
                            serviceUrl: /service/api/v1
                          - gatewayUrl: /api/v2
                            serviceUrl: /service/api/v2
                      - discoveryServiceUrls: https://eureka-3:8761/eureka/
                        routes:
                          - gatewayUrl: /catalog
                            serviceUrl: /service/catalog
                """);

            List<AdditionalRegistration> registrations = parser.extractAdditionalRegistrations(environment, Collections.emptyMap());

            assertThat(registrations).containsExactly(
                new AdditionalRegistration("https://eureka-1:8761/eureka/,https://eureka-2:8761/eureka/",
                    Arrays.asList(new AdditionalRegistration.Route("/api/v1", "/service/api/v1"), new AdditionalRegistration.Route("/api/v2", "/service/api/v2"))),
                new AdditionalRegistration("https://eureka-3:8761/eureka/",
                    singletonList(new AdditionalRegistration.Route("/catalog", "/service/catalog"))));
        }

        @Test
        void shouldParseYamlListEntryWithoutRoutes() {
            StandardEnvironment environment = environmentFromYaml(
                """
                apiml:
                  service:
                    additionalRegistration:
                      - discoveryServiceUrls: https://eureka-1:8761/eureka/
                """);

            List<AdditionalRegistration> registrations = parser.extractAdditionalRegistrations(environment, Collections.emptyMap());

            assertThat(registrations).containsExactly(new AdditionalRegistration("https://eureka-1:8761/eureka/", emptyList()));
        }

        @Test
        void shouldIgnoreYamlRoutesWithoutUrls() {
            StandardEnvironment environment = environmentFromYaml(
                """
                apiml:
                  service:
                    additionalRegistration:
                      - discoveryServiceUrls: https://eureka-1:8761/eureka/
                        routes:
                          - gatewayUrl: ""
                            serviceUrl: ""
                          - gatewayUrl: /api/v1
                """);

            List<AdditionalRegistration> registrations = parser.extractAdditionalRegistrations(environment, Collections.emptyMap());

            assertThat(registrations).containsExactly(new AdditionalRegistration("https://eureka-1:8761/eureka/",
                singletonList(new AdditionalRegistration.Route("/api/v1", null))));
        }

        @Test
        void shouldParseNoRegistrationsWhenSpringPropertyIsMissing() {
            List<AdditionalRegistration> registrations = parser.extractAdditionalRegistrations(new StandardEnvironment(), Collections.emptyMap());

            assertThat(registrations).isEmpty();
        }

        @Test
        void shouldParseNoRegistrationsWhenYamlListIsEmpty() {
            StandardEnvironment environment = environmentFromYaml(
                """
                apiml:
                  service:
                    additionalRegistration: []
                """);

            List<AdditionalRegistration> registrations = parser.extractAdditionalRegistrations(environment, Collections.emptyMap());

            assertThat(registrations).isEmpty();
        }

        @Test
        void shouldParseNoRegistrationsWhenYamlEntryHasNoDiscoveryServiceUrl() {
            StandardEnvironment environment = environmentFromYaml(
                """
                apiml:
                  service:
                    additionalRegistration:
                      - discoveryServiceUrls: ""
                        routes:
                          - gatewayUrl: /api/v1
                            serviceUrl: /service/api/v1
                """);

            List<AdditionalRegistration> registrations = parser.extractAdditionalRegistrations(environment, Collections.emptyMap());

            assertThat(registrations).isEmpty();
        }

        @Test
        void shouldPreferSpringListOverEnvironmentVariables() {
            StandardEnvironment environment = environmentFromYaml(
                """
                apiml:
                  service:
                    additionalRegistration:
                      - discoveryServiceUrls: https://yaml-eureka:8761/eureka/
                """);
            Map<String, String> envProperties = ImmutableMap.of(
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_DISCOVERYSERVICEURLS", "https://env-eureka:8761/eureka/",
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_ROUTES_0_GATEWAYURL", "/env",
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_ROUTES_0_SERVICEURL", "/env/service");

            List<AdditionalRegistration> registrations = parser.extractAdditionalRegistrations(environment, envProperties);

            assertThat(registrations).containsExactly(new AdditionalRegistration("https://yaml-eureka:8761/eureka/", emptyList()));
        }

        @Test
        void shouldWarnAboutEnvironmentRegistrationsIgnoredWhenSpringListWins() {
            StandardEnvironment environment = environmentFromYaml(
                """
                apiml:
                  service:
                    additionalRegistration:
                      - discoveryServiceUrls: https://yaml-eureka:8761/eureka/
                """);
            Map<String, String> envProperties = ImmutableMap.of(
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_DISCOVERYSERVICEURLS", "https://env-eureka:8761/eureka/");
            Logger logger = (Logger) LoggerFactory.getLogger(AdditionalRegistrationParser.class);
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.start();
            logger.addAppender(appender);
            try {
                parser.extractAdditionalRegistrations(environment, envProperties);
            } finally {
                logger.detachAppender(appender);
            }

            assertThat(appender.list)
                .extracting(ILoggingEvent::getLevel, ILoggingEvent::getFormattedMessage)
                .containsExactly(tuple(Level.WARN,
                    "apiml.service.additionalRegistration is defined as a Spring list; 1 registration(s) from the "
                        + "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_* environment variables are ignored"));
        }

        @Test
        void shouldNotWarnAboutEnvironmentRegistrationsAlreadyInSpringList() {
            StandardEnvironment environment = environmentFromYaml(
                """
                apiml:
                  service:
                    additionalRegistration:
                      - discoveryServiceUrls: https://eureka:8761/eureka/
                """);
            Map<String, String> envProperties = ImmutableMap.of(
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_DISCOVERYSERVICEURLS", "https://eureka:8761/eureka/");
            Logger logger = (Logger) LoggerFactory.getLogger(AdditionalRegistrationParser.class);
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.start();
            logger.addAppender(appender);
            try {
                parser.extractAdditionalRegistrations(environment, envProperties);
            } finally {
                logger.detachAppender(appender);
            }

            assertThat(appender.list).isEmpty();
        }

        @Test
        void shouldKeepValidEntriesAfterABlankBoundEntry() {
            StandardEnvironment environment = environmentFromYaml(
                """
                apiml:
                  service:
                    additionalRegistration:
                      - discoveryServiceUrls: ""
                      - discoveryServiceUrls: https://eureka-2:8761/eureka/
                        routes:
                          - gatewayUrl: /api/v1
                            serviceUrl: /service/api/v1
                """);

            List<AdditionalRegistration> registrations = parser.extractAdditionalRegistrations(environment, Collections.emptyMap());

            assertThat(registrations).containsExactly(new AdditionalRegistration("https://eureka-2:8761/eureka/",
                List.of(new AdditionalRegistration.Route("/api/v1", "/service/api/v1"))));
        }

        @Test
        void shouldFallBackToEnvironmentVariablesWhenSpringListEntriesAreBlank() {
            StandardEnvironment environment = environmentFromYaml(
                """
                apiml:
                  service:
                    additionalRegistration:
                      - discoveryServiceUrls: ""
                        routes:
                          - gatewayUrl: /api/v1
                            serviceUrl: /service/api/v1
                """);
            Map<String, String> envProperties = ImmutableMap.of(
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_DISCOVERYSERVICEURLS", "https://env-eureka:8761/eureka/");

            List<AdditionalRegistration> registrations = parser.extractAdditionalRegistrations(environment, envProperties);

            assertThat(registrations).containsExactly(new AdditionalRegistration("https://env-eureka:8761/eureka/", emptyList()));
        }

        @Test
        void shouldNotDuplicateRegistrationDefinedInBothForms() {
            StandardEnvironment environment = environmentFromYaml(
                """
                apiml:
                  service:
                    additionalRegistration:
                      - discoveryServiceUrls: https://eureka:8761/eureka/
                        routes:
                          - gatewayUrl: /api/v1
                            serviceUrl: /service/api/v1
                """);
            Map<String, String> envProperties = ImmutableMap.of(
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_DISCOVERYSERVICEURLS", "https://eureka:8761/eureka/",
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_ROUTES_0_GATEWAYURL", "/api/v1",
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_ROUTES_0_SERVICEURL", "/service/api/v1");

            List<AdditionalRegistration> registrations = parser.extractAdditionalRegistrations(environment, envProperties);

            assertThat(registrations).containsExactly(new AdditionalRegistration("https://eureka:8761/eureka/",
                singletonList(new AdditionalRegistration.Route("/api/v1", "/service/api/v1"))));
        }

        @Test
        void shouldDeduplicateIdenticalYamlListEntries() {
            StandardEnvironment environment = environmentFromYaml(
                """
                apiml:
                  service:
                    additionalRegistration:
                      - discoveryServiceUrls: https://eureka:8761/eureka/
                      - discoveryServiceUrls: https://eureka:8761/eureka/
                """);

            List<AdditionalRegistration> registrations = parser.extractAdditionalRegistrations(environment, Collections.emptyMap());

            assertThat(registrations).containsExactly(new AdditionalRegistration("https://eureka:8761/eureka/", emptyList()));
        }

        @Test
        void shouldFallBackToEnvironmentVariablesWhenSpringListIsMissing() {
            Map<String, String> envProperties = ImmutableMap.of(
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_DISCOVERYSERVICEURLS", "https://env-eureka:8761/eureka/",
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_ROUTES_0_GATEWAYURL", "/env",
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_ROUTES_0_SERVICEURL", "/env/service");

            List<AdditionalRegistration> registrations = parser.extractAdditionalRegistrations(new StandardEnvironment(), envProperties);

            assertThat(registrations).containsExactly(new AdditionalRegistration("https://env-eureka:8761/eureka/",
                singletonList(new AdditionalRegistration.Route("/env", "/env/service"))));
        }

        @Test
        void shouldNotDuplicateIdenticalEnvironmentVariablesEntries() {
            Map<String, String> envProperties = ImmutableMap.of(
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_0_DISCOVERYSERVICEURLS", "https://env-eureka:8761/eureka/",
                "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_1_DISCOVERYSERVICEURLS", "https://env-eureka:8761/eureka/");

            List<AdditionalRegistration> registrations = parser.extractAdditionalRegistrations(new StandardEnvironment(), envProperties);

            assertThat(registrations).containsExactly(new AdditionalRegistration("https://env-eureka:8761/eureka/", emptyList()));
        }
    }
}
