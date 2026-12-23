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

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.registry.client.RegistryClient;
import org.zowe.apiml.registry.client.RegistryTransport;
import org.zowe.apiml.registry.model.Applications;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The endpoint the integration startup check reads on every instance.
 * <p>
 * Every service used to answer this from {@code apiml-common}; the Gateway, ZAAS and the API Catalog stopped
 * answering it when the endpoint moved to the Discovery Service, and the startup check then reported them as
 * never coming up - which gated every integration test job.
 * <p>
 * The endpoint reports the cached snapshot's monotonic {@code Applications.version()}, matching the Discovery
 * Service's own endpoint. It no longer parses a count of UP instances out of {@code Applications.appsHashCode()}.
 */
class RegistryClientVersionEndpointTest {

    private static RegistryClientVersionEndpoint endpointFor(Long version, String appsHashCode) {
        RegistryClient client = new RegistryClient(new NoTransport());
        client.cache().replace(new Applications(List.of(), version, appsHashCode));
        return new RegistryClientVersionEndpoint(client);
    }

    @Test
    @DisplayName("The version is Applications.version(), not the count in the hash code")
    void thenTheRegistryVersionIsReported() {
        assertEquals(7L, endpointFor(7L, "UP_3_").status().getVersion());
        assertEquals(42L, endpointFor(42L, "DOWN_0_").status().getVersion());
    }

    @Test
    @DisplayName("The hash code does not affect the reported version")
    void thenTheHashCodeIsIgnored() {
        long withUpHash = endpointFor(9L, "UP_24_").status().getVersion();
        long withEmptyHash = endpointFor(9L, "").status().getVersion();
        long withDownHash = endpointFor(9L, "DOWN_12_UP_3_").status().getVersion();

        assertEquals(9L, withUpHash);
        assertEquals(withUpHash, withEmptyHash);
        assertEquals(withUpHash, withDownHash);
    }

    @Test
    @DisplayName("The version follows the cache across replacements")
    void thenTheVersionFollowsTheCache() {
        RegistryClient client = new RegistryClient(new NoTransport());
        RegistryClientVersionEndpoint endpoint = new RegistryClientVersionEndpoint(client);

        client.cache().replace(new Applications(List.of(), 5L, "UP_1_"));
        long first = endpoint.status().getVersion();

        client.cache().replace(new Applications(List.of(), 6L, "UP_1_"));
        long second = endpoint.status().getVersion();

        assertEquals(5L, first);
        assertEquals(6L, second);
    }

    @Test
    @DisplayName("A pre-snapshot cache reports -1, as before the first registry fetch")
    void thenTheInitialCacheReportsNotReady() {
        assertEquals(-1L, new RegistryClientVersionEndpoint(new RegistryClient(new NoTransport()))
            .status().getVersion());
    }

    @Test
    @DisplayName("A missing applications snapshot reports -1 rather than failing the request")
    void thenNullApplicationsReportsNotReady() {
        RegistryClient client = new RegistryClient(new NoTransport());
        client.cache().replace(null);

        assertEquals(-1L, new RegistryClientVersionEndpoint(client).status().getVersion());
    }

    @Test
    @DisplayName("A snapshot without a version reports -1")
    void thenNullVersionReportsNotReady() {
        assertEquals(-1L, endpointFor(null, "UP_3_").status().getVersion());
    }

    @Test
    @DisplayName("A pre-snapshot version of 0 reports -1")
    void thenZeroVersionReportsNotReady() {
        assertEquals(-1L, endpointFor(0L, "UP_3_").status().getVersion());
    }

    private static class NoTransport implements RegistryTransport {

        @Override
        public Applications fetchApplications() {
            return new Applications(List.of(), 0L, "");
        }

        @Override
        public Applications fetchDelta() {
            return null;
        }

        @Override
        public void register(ServiceInstance instance) {
            // nothing to do
        }

        @Override
        public boolean renew(String appName, String instanceId) {
            return true;
        }

        @Override
        public void cancel(String appName, String instanceId) {
            // nothing to do
        }

        @Override
        public void updateStatus(String appName, String instanceId, InstanceStatus status) {
            // nothing to do
        }

    }

}
