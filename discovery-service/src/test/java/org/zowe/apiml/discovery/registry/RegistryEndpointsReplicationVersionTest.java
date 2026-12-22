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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.registry.InMemoryServiceRegistry;
import org.zowe.apiml.registry.RegistrySettings;
import org.zowe.apiml.registry.codec.RegistryCodec;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.ServiceInstance;
import org.zowe.apiml.registry.replication.ReplicationBatch;
import org.zowe.apiml.registry.replication.ReplicationItem;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The replicated write path: a peer's change is applied without counting it locally, and the origin's version
 * stamped on the item is adopted so both nodes report the same version for a converged registry.
 */
class RegistryEndpointsReplicationVersionTest {

    private static final long NOW = 1_700_000_000_000L;

    private InMemoryServiceRegistry registry;
    private RegistryCodec codec;
    private RegistryEndpoints endpoints;

    @BeforeEach
    void setUp() {
        registry = new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), () -> NOW);
        codec = new RegistryCodec();
        endpoints = new RegistryEndpoints(registry, codec);
    }

    private ServiceInstance instance(String service, int port) {
        return ServiceInstance.builder()
            .instanceId("localhost:" + service + ":" + port)
            .appName(service.toUpperCase(java.util.Locale.ROOT))
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(port, true)
            .vipAddress(service)
            .status(InstanceStatus.UP)
            .lease(Lease.renewable(30, 90, NOW))
            .build();
    }

    private String batch(ReplicationItem... items) {
        return codec.encode(new ReplicationBatch(List.of(items)));
    }

    @Test
    @DisplayName("a replicated change stamped by the origin is adopted, not counted again")
    void adoptsTheOriginVersion() {
        ServiceInstance gateway = instance("gateway", 10010);

        RegistryEndpoints.Result result = endpoints.replicate(
            batch(ReplicationItem.register(gateway).withVersion(42L)));

        assertEquals(200, result.status());
        assertTrue(registry.instance("GATEWAY", "localhost:gateway:10010").isPresent());
        assertEquals(42, registry.version(),
            "the peer must report the origin's version, not its own incremented counter");
    }

    @Test
    @DisplayName("a re-delivered batch does not advance the version past the origin's")
    void duplicateBatchDoesNotAdvanceTheVersion() {
        String payload = batch(ReplicationItem.register(instance("gateway", 10010)).withVersion(42L));

        endpoints.replicate(payload);
        endpoints.replicate(payload);

        assertEquals(42, registry.version());
    }

    @Test
    @DisplayName("a replicated change cannot move the peer's version backwards")
    void lateItemDoesNotRollTheVersionBack() {
        endpoints.replicate(batch(ReplicationItem.register(instance("gateway", 10010)).withVersion(42L)));
        endpoints.replicate(batch(ReplicationItem.register(instance("catalog", 10011)).withVersion(40L)));

        assertEquals(42, registry.version());
    }
}
