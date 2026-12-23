/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.client.api;

import lombok.Builder;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.stereotype.Component;
import org.zowe.apiml.eurekaservice.client.ApiMediationClient;
import org.zowe.apiml.registry.client.RegistryCache;
import org.zowe.apiml.registry.model.Applications;

import static io.netty.handler.codec.http.HttpHeaders.Values.APPLICATION_JSON;

/**
 * The {@code /application/eurekaversion} actuator endpoint, served from this client's cached registry view.
 * <p>
 * Reports the cached snapshot's monotonic {@code Applications.version()}, which matches the value the Discovery
 * Service and every other APIML instance report. It is not the count of UP instances parsed out of
 * {@code Applications.appsHashCode()}.
 * <p>
 * {@code -1} is the pre-snapshot/unavailable sentinel returned when there is no registry client, no cached
 * applications snapshot, or no version yet. {@code RegistryCache} starts with a version of {@code 0} before its
 * first fetch, which is treated the same way.
 */
@Component
@RequiredArgsConstructor
@Endpoint(id = "eurekaversion")
@Slf4j
public class ClientEurekaRegistryVersionEndpoint {

    private static final long NOT_READY = -1L;

    private final ApiMediationClient apiMediationClient;

    @ReadOperation(produces = APPLICATION_JSON)
    public VersionDto status() {
        long version = NOT_READY;
        var registryClient = apiMediationClient.getRegistryClient();
        if (registryClient != null) {
            RegistryCache cache = registryClient.cache();
            Applications applications = cache == null ? null : cache.applications();
            Long registryVersion = applications == null ? null : applications.version();
            if (registryVersion != null && registryVersion > 0) {
                version = registryVersion;
                log.debug("New registry version: {}", version);
            } else {
                log.debug("Registry version is not available yet");
            }
        }
        return VersionDto.builder().version(version).build();
    }

    @Builder
    @Value
    static class VersionDto {

        private Long version;

    }

}
