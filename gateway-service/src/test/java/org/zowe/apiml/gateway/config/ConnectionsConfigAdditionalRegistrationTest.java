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

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.mock.env.MockEnvironment;
import org.zowe.apiml.config.AdditionalRegistration;
import org.zowe.apiml.config.AdditionalRegistrationCondition;

import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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
    void givenSpringListProperty_whenConditionAndBeanRun_thenBothDetectTheRegistrations() {
        MockEnvironment environment = yamlListEnvironment();
        ConditionContext context = mock(ConditionContext.class);
        when(context.getEnvironment()).thenReturn(environment);

        assertThat(new AdditionalRegistrationCondition().matches(context, null)).isTrue();
        assertThat(connectionsConfig.additionalRegistration(environment)).isNotEmpty();
    }

    @Test
    void givenEmptySpringListProperty_whenAdditionalRegistrationBeanIsCreated_thenNoRegistrations() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("apiml.service.additionalRegistration[0].discoveryServiceUrls", "");

        assertThat(connectionsConfig.additionalRegistration(environment)).isEmpty();
    }
}
