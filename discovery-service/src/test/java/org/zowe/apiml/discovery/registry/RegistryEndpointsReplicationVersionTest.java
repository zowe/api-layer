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
import org.zowe.apiml.registry.RegistrationKind;
import org.zowe.apiml.registry.RegistrySettings;
import org.zowe.apiml.registry.codec.RegistryCodec;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.ServiceInstance;
import org.zowe.apiml.registry.replication.PeerNode;
import org.zowe.apiml.registry.replication.PeerReplicator;
import org.zowe.apiml.registry.replication.ReplicationBatch;
import org.zowe.apiml.registry.replication.ReplicationItem;
import org.zowe.apiml.registry.replication.ReplicationTransport;
import org.zowe.apiml.registry.spi.RegistryCaller;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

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
    void heartbeatRepairsARegistrationLostAfterRetryExhaustion() {
        var origin = new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), () -> NOW);
        var offline = new AtomicBoolean();
        var peer = new PeerNode("peer", (url, changes) -> {
            if (offline.get()) {
                throw new ReplicationTransport.ReplicationTransportException("peer unavailable");
            }
            return codec.decodeReplicationResponse(
                endpoints.replicate(codec.encode(changes), RegistryCaller.UNIDENTIFIED).body());
        }, 0, 10, origin);
        origin.addListener(new PeerReplicator(List.of(peer), origin));
        var up = instance("gateway", 10010).toBuilder().lastDirtyTimestamp(NOW).build();
        origin.register(up, RegistrationKind.DYNAMIC);
        assertEquals(1, peer.flush());

        offline.set(true);
        var down = up.toBuilder().lastDirtyTimestamp(NOW + 1).status(InstanceStatus.DOWN).build();
        origin.register(down, RegistrationKind.DYNAMIC);
        assertEquals(0, peer.flush());
        assertTrue(peer.exhausted());

        offline.set(false);
        origin.renew(up.appName(), up.instanceId(), false);
        assertEquals(0, peer.flush());
        assertTrue(registry.version() < origin.version());
        assertEquals(1, peer.flush());
        assertEquals(InstanceStatus.DOWN, registry.instance(up.appName(), up.instanceId()).orElseThrow().status());
        assertEquals(origin.version(), registry.version());
        origin.renew(up.appName(), up.instanceId(), false);
        assertEquals(1, peer.flush());
        assertEquals(0, peer.pendingCount());
    }

    @Test
    void staleSenderAdoptsANewerPeerRegistrationWithoutEchoingIt() {
        var sender = new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), () -> NOW);
        var up = instance("gateway", 10010).toBuilder().lastDirtyTimestamp(NOW).build();
        sender.register(up, RegistrationKind.DYNAMIC);
        registry.register(up.toBuilder().status(InstanceStatus.DOWN).lastDirtyTimestamp(NOW + 1).build(),
            RegistrationKind.DYNAMIC);
        var peer = new PeerNode("peer", (url, changes) ->
            codec.decodeReplicationResponse(
                endpoints.replicate(codec.encode(changes), RegistryCaller.UNIDENTIFIED).body()), 0, 10, sender);
        sender.addListener(new PeerReplicator(List.of(peer), sender));

        sender.renew(up.appName(), up.instanceId(), false);
        peer.flush();

        assertEquals(InstanceStatus.DOWN, sender.instance(up.appName(), up.instanceId()).orElseThrow().status());
        assertEquals(0, peer.pendingCount());
    }

    @Test
    void matchingTimestampWithDifferentHealthRequestsRegistrationButOlderHeartbeatDoesNot() {
        var up = instance("gateway", 10010).toBuilder().lastDirtyTimestamp(NOW).build();
        registry.register(up, RegistrationKind.DYNAMIC);
        var down = up.toBuilder().status(InstanceStatus.DOWN).build();
        var result = endpoints.replicate(batch(ReplicationItem.heartbeat(down),
            ReplicationItem.heartbeat(down.toBuilder().lastDirtyTimestamp(NOW - 1).build())),
            RegistryCaller.UNIDENTIFIED);
        var response = codec.decodeReplicationResponse(result.body());
        assertEquals(404, response.items().get(0).statusCode());
        assertEquals(409, response.items().get(1).statusCode());
        assertEquals(NOW, response.items().get(1).responseEntity().lastDirtyTimestamp());
        assertEquals(InstanceStatus.UP, registry.instance(up.appName(), up.instanceId()).orElseThrow().status());
    }

    @Test
    @DisplayName("a replicated change stamped by the origin is adopted, not counted again")
    void adoptsTheOriginVersion() {
        ServiceInstance gateway = instance("gateway", 10010);

        RegistryEndpoints.Result result = endpoints.replicate(
            batch(ReplicationItem.register(gateway).withVersion(42L)), RegistryCaller.UNIDENTIFIED);

        assertEquals(200, result.status());
        assertTrue(registry.instance("GATEWAY", "localhost:gateway:10010").isPresent());
        assertEquals(42, registry.version(),
            "the peer must report the origin's version, not its own incremented counter");
    }

    @Test
    @DisplayName("a re-delivered batch does not advance the version past the origin's")
    void duplicateBatchDoesNotAdvanceTheVersion() {
        String payload = batch(ReplicationItem.register(instance("gateway", 10010)).withVersion(42L));

        endpoints.replicate(payload, RegistryCaller.UNIDENTIFIED);
        endpoints.replicate(payload, RegistryCaller.UNIDENTIFIED);

        assertEquals(42, registry.version());
    }

    @Test
    @DisplayName("a replicated change cannot move the peer's version backwards")
    void lateItemDoesNotRollTheVersionBack() {
        endpoints.replicate(batch(ReplicationItem.register(instance("gateway", 10010)).withVersion(42L)),
            RegistryCaller.UNIDENTIFIED);
        endpoints.replicate(batch(ReplicationItem.register(instance("catalog", 10011)).withVersion(40L)),
            RegistryCaller.UNIDENTIFIED);

        assertEquals(42, registry.version());
    }
}
