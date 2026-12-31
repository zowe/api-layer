/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.registry.replication;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.registry.InMemoryServiceRegistry;
import org.zowe.apiml.registry.RegistrationKind;
import org.zowe.apiml.registry.RegistrySettings;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Peer replication edge cases: malformed and short responses, null per-item verdicts, the permanent-heartbeat
 * trigger, the peers accessor, and the FlushResult predicate.
 */
class PeerReplicationEdgeCasesTest {

    private static final long NOW = 1_700_000_000_000L;

    private static final class ScriptedTransport implements ReplicationTransport {

        private final List<ReplicationBatch> sent = new ArrayList<>();
        private final List<Object> answers = new ArrayList<>();

        void respond(ReplicationResponse response) {
            answers.add(response);
        }

        void respondNull() {
            answers.add(null);
        }

        @Override
        public ReplicationResponse send(String peerUrl, ReplicationBatch batch)
            throws ReplicationTransportException {

            sent.add(batch);
            if (answers.isEmpty()) {
                List<ReplicationResponse.Item> accepted = new ArrayList<>();
                batch.items().forEach(item -> accepted.add(new ReplicationResponse.Item(200, null)));
                return new ReplicationResponse(accepted);
            }
            Object answer = answers.remove(0);
            if (answer == null) {
                return null;
            }
            if (answer instanceof ReplicationResponse response) {
                return response;
            }
            if (answer instanceof ReplicationTransportException failure) {
                throw failure;
            }
            throw (RuntimeException) answer;
        }
    }

    private ScriptedTransport transport;
    private InMemoryServiceRegistry registry;
    private PeerNode peer;

    @BeforeEach
    void setUp() {
        transport = new ScriptedTransport();
        registry = new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), () -> NOW);
        peer = new PeerNode("https://peer:10011/eureka/", transport, 3, 250, registry);
    }

    private ServiceInstance instance(String service, int port) {
        return ServiceInstance.builder()
            .instanceId("localhost:" + service + ":" + port)
            .appName(service.toUpperCase())
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(port, true)
            .status(InstanceStatus.UP)
            .lease(Lease.renewable(30, 90, NOW))
            .build();
    }

    @Test
    void nullResponseIsAMalformedFlushThatKeepsTheBatch() {
        peer.enqueue(ReplicationItem.register(instance("gateway", 10010)));
        transport.respondNull();

        assertEquals(0, peer.flush());
        assertEquals(1, peer.consecutiveFailures());
        assertEquals(1, peer.pendingCount(), "a null answer must not lose the queued change");

        assertEquals(1, peer.flush(), "the retry succeeds");
        assertEquals(0, peer.consecutiveFailures());
        assertEquals(0, peer.pendingCount());
    }

    @Test
    void responseContainingMoreItemsThanWereSentIsMalformed() {
        peer.enqueue(ReplicationItem.register(instance("gateway", 10010)));
        transport.respond(new ReplicationResponse(List.of(
            new ReplicationResponse.Item(200, null),
            new ReplicationResponse.Item(200, null))));

        assertEquals(0, peer.flush());
        assertEquals(1, peer.consecutiveFailures());
        assertEquals(1, peer.pendingCount());
        assertEquals(1, transport.sent.get(0).size());
    }

    @Test
    void peerAnsweringFewerItemsLeavesTheUnansweredOnesQueued() {
        ServiceInstance gateway = instance("gateway", 10010);
        ServiceInstance catalog = instance("catalog", 10014);
        peer.enqueue(ReplicationItem.register(gateway));
        peer.enqueue(ReplicationItem.register(catalog));
        transport.respond(new ReplicationResponse(List.of(new ReplicationResponse.Item(200, null))));

        assertEquals(1, peer.flush());
        assertEquals(1, peer.pendingCount(), "the second item was not answered and must be sent again");

        assertEquals(1, peer.flush());
        ReplicationBatch retry = transport.sent.get(1);
        assertEquals(1, retry.size());
        assertEquals("localhost:catalog:10014", retry.items().get(0).id());
        assertEquals(0, peer.pendingCount());
    }

    @Test
    void nullPerItemVerdictLeavesThatItemQueued() {
        ServiceInstance gateway = instance("gateway", 10010);
        ServiceInstance catalog = instance("catalog", 10014);
        peer.enqueue(ReplicationItem.register(gateway));
        peer.enqueue(ReplicationItem.register(catalog));
        List<ReplicationResponse.Item> verdicts = new ArrayList<>();
        verdicts.add(new ReplicationResponse.Item(200, null));
        verdicts.add(null);
        transport.respond(new ReplicationResponse(verdicts));

        assertEquals(1, peer.flush());
        assertEquals(1, peer.pendingCount());

        assertEquals(1, peer.flush());
        assertEquals(1, transport.sent.get(1).size());
        assertEquals("localhost:catalog:10014", transport.sent.get(1).items().get(0).id());
        assertEquals(0, peer.pendingCount());
    }

    @Test
    void peerReplicatorExposesItsPeersAndReplicatesPermanentHeartbeats() {
        List<PeerNode> source = new ArrayList<>();
        source.add(peer);
        PeerReplicator replicator = new PeerReplicator(source, registry);
        source.clear();
        registry.addListener(replicator);

        assertEquals(List.of(peer), replicator.peers(), "the constructor must copy the peer collection");
        List<PeerNode> peers = replicator.peers();
        assertThrows(UnsupportedOperationException.class, () -> peers.add(peer));

        // A core registration is not overridable by a client (R-1); its owner registers it in the state it is in.
        ServiceInstance gateway = instance("gateway", 10010).toBuilder()
            .status(InstanceStatus.OUT_OF_SERVICE)
            .build();
        registry.register(gateway, RegistrationKind.CORE);
        replicator.flushAll();
        transport.sent.clear();

        replicator.replicateHeartbeat(gateway);
        assertEquals(1, peer.pendingCount());
        assertEquals(1, replicator.flushAll().accepted());

        ReplicationItem item = transport.sent.get(0).items().get(0);
        assertEquals(ReplicationAction.HEARTBEAT, item.action());
        assertEquals("GATEWAY", item.appName());
        assertEquals("localhost:gateway:10010", item.id());
        assertEquals(registry.version(), item.version(), "the heartbeat carries the registry's current version");
        assertEquals(InstanceStatus.OUT_OF_SERVICE.name(), item.status());
        assertFalse(replicator.flushAll().anyExhausted());
    }

    @Test
    void flushResultReportsWhetherAnyPeerIsExhausted() {
        assertFalse(new PeerReplicator.FlushResult(2, List.of()).anyExhausted());
        assertTrue(new PeerReplicator.FlushResult(0, List.of(peer)).anyExhausted());
    }
}
