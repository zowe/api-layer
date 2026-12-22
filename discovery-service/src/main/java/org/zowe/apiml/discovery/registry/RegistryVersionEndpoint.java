/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.discovery.registry;

import lombok.Builder;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.stereotype.Component;
import org.zowe.apiml.registry.ServiceRegistry;
import org.zowe.apiml.registry.model.Applications;

/**
 * The {@code /application/eurekaversion} actuator endpoint, served from the local registry.
 * <p>
 * Reports the registry's own monotonic {@code Applications.version()}, a logical clock that starts at 1 in
 * {@code InMemoryServiceRegistry}, advances on every local mutation, and adopts the version a peer stamps on a
 * replicated change, so nodes converge on the same value. It is not the count of UP instances and does not
 * depend on {@code Applications.appsHashCode()}.
 * <p>
 * The integration startup check compares this value <em>between</em> APIML instances to decide whether they have
 * converged, so every endpoint must report the same monotonic sequence. {@code -1} is the pre-snapshot/unavailable
 * sentinel: it is returned when the registry has no applications snapshot or no version yet, and the startup
 * checker treats it as "not ready".
 */
@Component
@Endpoint(id = "eurekaversion")
@RequiredArgsConstructor
@Slf4j
public class RegistryVersionEndpoint {

    private static final long NOT_READY = -1L;

    private final ServiceRegistry registry;

    @ReadOperation
    public VersionDto status() {
        Applications applications = registry.applications();
        Long version = applications == null ? null : applications.version();
        if (version == null || version <= 0) {
            // No snapshot or no version yet. -1 is what the startup checker treats as "not ready".
            log.debug("Registry has no version available yet");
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
