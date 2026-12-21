/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;
import org.zowe.apiml.registry.ServiceRegistry;
import org.zowe.apiml.registry.model.Application;
import org.zowe.apiml.registry.model.Applications;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RegistryEurekaHealthIndicatorTest {

    @Mock
    private ServiceRegistry registry;

    @Test
    void whenHealthRequested_thenApplicationsAreLowerCasedAndOnlyUpInstancesCounted() {
        Applications applications = new Applications(List.of(
            new Application("GATEWAY", List.of(
                instance("gateway:1", InstanceStatus.UP),
                instance("gateway:2", InstanceStatus.DOWN)
            )),
            new Application("DISCOVERY", List.of(
                instance("discovery:1", InstanceStatus.UP)
            ))
        ), 1L, "UP_2_DOWN_1_");
        when(registry.applications()).thenReturn(applications);

        RegistryEurekaHealthIndicator indicator = new RegistryEurekaHealthIndicator(registry);
        Health health = indicator.health();

        assertEquals("eureka", indicator.getName());
        assertEquals(Status.UP, health.getStatus());
        assertEquals(
            Map.of("gateway", 1L, "discovery", 1L),
            health.getDetails().get("applications")
        );
    }

    private static ServiceInstance instance(String instanceId, InstanceStatus status) {
        return ServiceInstance.builder()
            .instanceId(instanceId)
            .appName("gateway")
            .status(status)
            .build();
    }

}
