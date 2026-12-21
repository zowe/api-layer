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

import lombok.RequiredArgsConstructor;
import org.springframework.boot.health.contributor.Health;
import org.springframework.cloud.client.discovery.health.DiscoveryHealthIndicator;
import org.springframework.stereotype.Component;
import org.zowe.apiml.registry.ServiceRegistry;
import org.zowe.apiml.registry.model.Application;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Registry-backed replacement for Spring Cloud Netflix's {@code EurekaHealthIndicator}.
 * <p>
 * The modulith no longer has a Eureka client, and Spring Cloud's built-in discovery health indicator reports
 * UNKNOWN because nothing publishes its registration event there. This contributor is therefore part of the
 * {@code discoveryComposite} component directly, under the {@code eureka} name the API ML health contract has
 * always exposed, and reads the locally injected registry rather than a Eureka client.
 */
@Component("eurekaHealthIndicator")
@RequiredArgsConstructor
public class RegistryEurekaHealthIndicator implements DiscoveryHealthIndicator {

    private final ServiceRegistry registry;

    @Override
    public String getName() {
        return "eureka";
    }

    @Override
    public Health health() {
        Map<String, Object> applications = new LinkedHashMap<>();
        for (Application application : registry.applications().applications()) {
            String serviceId = application.name().toLowerCase(Locale.ROOT);
            long upInstances = application.instances().stream()
                .filter(instance -> instance.effectiveStatus() == InstanceStatus.UP)
                .count();
            applications.merge(serviceId, upInstances, (first, second) -> (Long) first + (Long) second);
        }

        return Health.up().withDetail("applications", applications).build();
    }

}
