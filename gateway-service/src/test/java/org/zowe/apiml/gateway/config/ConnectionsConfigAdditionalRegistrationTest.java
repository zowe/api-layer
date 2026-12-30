/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.config;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.env.MockEnvironment;
import org.zowe.apiml.config.AdditionalRegistration;

import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ConnectionsConfigAdditionalRegistrationTest {

    private final ConnectionsConfig connectionsConfig = new ConnectionsConfig(null, null, Collections.emptyList());

    private MockEnvironment yamlListEnvironment() {
        return new MockEnvironment()
            .withProperty("apiml.service.additionalRegistration[0].discoveryServiceUrls", "https://eureka-1:8761/eureka/")
            .withProperty("apiml.service.additionalRegistration[0].routes[0].gatewayUrl", "/api/v1")
            .withProperty("apiml.service.additionalRegistration[0].routes[0].serviceUrl", "/service/api/v1")
            .withProperty("apiml.service.additionalRegistration[1].discoveryServiceUrls", "https://eureka-2:8761/eureka/");
    }

    @Test
    void givenSpringListProperty_whenAdditionalRegistrationBeanIsCreated_thenReturnsBoundRegistrations() {
        List<AdditionalRegistration> registrations = connectionsConfig.additionalRegistration(yamlListEnvironment());

        assertThat(registrations).containsExactly(
            new AdditionalRegistration("https://eureka-1:8761/eureka/", List.of(new AdditionalRegistration.Route("/api/v1", "/service/api/v1"))),
            new AdditionalRegistration("https://eureka-2:8761/eureka/", Collections.emptyList()));
    }

    @Test
    void givenCredentialsEmbeddedInTheUrl_whenTheRegistrationIsParsed_thenNoCredentialReachesTheLog() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("apiml.service.additionalRegistration[0].discoveryServiceUrls", "https://user:dummy-pw@eureka-1:8761/eureka/");
        Logger logger = (Logger) LoggerFactory.getLogger(ConnectionsConfig.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        Level previousLevel = logger.getLevel();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.DEBUG);
        try {
            connectionsConfig.additionalRegistration(environment);
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previousLevel);
        }

        assertThat(appender.list)
            .extracting(ILoggingEvent::getFormattedMessage)
            .anyMatch(message -> message.contains("eureka-1:8761"))
            .noneMatch(message -> message.contains("dummy-pw"));
    }

    @Test
    void givenEmptySpringListProperty_whenAdditionalRegistrationBeanIsCreated_thenNoRegistrations() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("apiml.service.additionalRegistration[0].discoveryServiceUrls", "");

        assertThat(connectionsConfig.additionalRegistration(environment)).isEmpty();
    }
}
