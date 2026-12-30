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
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AdditionalRegistrationConditionTest {

    private final AdditionalRegistrationCondition condition = new AdditionalRegistrationCondition();

    private ConditionContext contextWith(Environment environment) {
        ConditionContext context = mock(ConditionContext.class);
        when(context.getEnvironment()).thenReturn(environment);
        return context;
    }

    private StandardEnvironment environmentWithSystemVariables(Map<String, Object> systemEnvironment) {
        return new StandardEnvironment() {
            @Override
            public Map<String, Object> getSystemEnvironment() {
                return systemEnvironment;
            }
        };
    }

    private StandardEnvironment environmentWithProperties(Map<String, Object> properties) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("test", properties));
        return environment;
    }

    @Test
    void givenEnvironmentVariables_thenReturnTrue() {
        Map<String, Object> systemEnvironment = new HashMap<>();
        systemEnvironment.put("ZWE_configs_apiml_service_additionalRegistration_0_DISCOVERYSERVICEURLS", "https://localhost:123,https://localhostr:345");
        systemEnvironment.put("ZWE_configs_apiml_service_additionalRegistration_1_DISCOVERYSERVICEURLS", "https://localhost:555,https://localhostr:666");

        assertTrue(condition.matches(contextWith(environmentWithSystemVariables(systemEnvironment)), null));
    }

    @Test
    void givenEnvironmentVariablesWithBlankDiscoveryServiceUrls_thenReturnFalse() {
        Map<String, Object> systemEnvironment = new HashMap<>();
        systemEnvironment.put("ZWE_configs_apiml_service_additionalRegistration_0_DISCOVERYSERVICEURLS", "");

        assertFalse(condition.matches(contextWith(environmentWithSystemVariables(systemEnvironment)), null));
    }

    @Test
    void givenPropertyVariables_thenReturnTrue() {
        StandardEnvironment environment = environmentWithProperties(Map.of(
            "apiml.service.additionalRegistration[0].discoveryServiceUrls", "https://localhost:123,https://localhostr:345"));

        assertTrue(condition.matches(contextWith(environment), null));
    }

    @Test
    void givenSpringListPropertyInEnvironment_thenReturnTrue() {
        StandardEnvironment environment = environmentWithProperties(Map.of(
            "apiml.service.additionalRegistration[0].discoveryServiceUrls", "https://localhost:123,https://localhostr:345"));

        assertTrue(condition.matches(contextWith(environment), null));
    }

    @Test
    void givenSpringListWithBlankFirstEntryAndValidLaterEntry_thenReturnTrue() {
        StandardEnvironment environment = environmentWithProperties(Map.of(
            "apiml.service.additionalRegistration[0].discoveryServiceUrls", "",
            "apiml.service.additionalRegistration[1].discoveryServiceUrls", "https://localhost:123,https://localhostr:345"));

        assertTrue(condition.matches(contextWith(environment), null));
    }

    @Test
    void givenEmptyPropertyValue_thenReturnFalse() {
        StandardEnvironment environment = environmentWithProperties(Map.of(
            "apiml.service.additionalRegistration[0].discoveryServiceUrls", ""));

        assertFalse(condition.matches(contextWith(environment), null));
    }

    @Test
    void givenMissingConfiguration_thenReturnFalse() {
        assertFalse(condition.matches(contextWith(environmentWithSystemVariables(Collections.emptyMap())), null));
    }

}
