/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.registry.client.spring;

import lombok.Builder;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.zowe.apiml.registry.client.RegistryClient;
import org.zowe.apiml.registry.client.RegistryCache;
import org.zowe.apiml.registry.model.Applications;

/**
 * The {@code /application/eurekaversion} actuator endpoint, served from this service's registry view.
 * <p>
 * Every service used to have one of these: the endpoint lived in {@code apiml-common}, which they all depend on,
 * and read the version out of its own Eureka client's applications hash code. When it moved to the Discovery
 * Service, the Gateway, ZAAS and the API Catalog were left without it.
 * <p>
 * Nothing failed to compile and nothing failed a unit test, but the integration startup check reads this endpoint
 * on <em>every</em> instance to decide whether they have converged, so the instances that no longer answered it
 * were reported as never coming up:
 * <pre>
 *   Eurekaversion endpoint is not accessible on localhost:gateway:10010
 *   Eurekaversion endpoint is not accessible on localhost:zaas:10023
 *   Eurekaversion endpoint is not accessible on localhost:apicatalog:10014
 * </pre>
 * The startup check gates every integration test job, so the whole suite failed on it.
 * <p>
 * Reports the cached registry snapshot's monotonic {@code Applications.version()}, not the count of UP instances
 * parsed out of {@code Applications.appsHashCode()}. The check compares the value <em>between</em> instances, so
 * every service has to report the same monotonic sequence - see {@code discovery-service}'s
 * {@code RegistryVersionEndpoint}, which reports the local registry's version.
 * <p>
 * {@code -1} is the pre-snapshot/unavailable sentinel returned when the cache has no applications snapshot or no
 * version yet. {@code RegistryCache} starts with a version of {@code 0} before its first fetch, which is treated
 * the same way. The startup checker treats {@code -1} as "not ready".
 * <p>
 * Declared as a bean by {@link RegistryClientAutoConfiguration} rather than as a component, and only when
 * actuator is on the classpath. A service that serves this endpoint from its own registry - the Discovery
 * Service, the Caching Service, the discoverable client - must not also depend on this module: two endpoints
 * with the same id stop the application from starting.
 */
@Endpoint(id = "eurekaversion")
@RequiredArgsConstructor
@Slf4j
public class RegistryClientVersionEndpoint {

    private static final long NOT_READY = -1L;

    private final RegistryClient client;

    @ReadOperation
    public VersionDto status() {
        RegistryCache cache = client.cache();
        Applications applications = cache == null ? null : cache.applications();
        Long version = applications == null ? null : applications.version();
        if (version == null || version <= 0) {
            // No snapshot or no version in this service's view yet. -1 is what the startup checker treats as
            // "not ready".
            log.debug("No registry version available yet");
            return VersionDto.builder().version(NOT_READY).build();
        }
        return VersionDto.builder().version(version).build();
    }

    @Builder
    @Value
    public static class VersionDto {

        Long version;

    }

}
