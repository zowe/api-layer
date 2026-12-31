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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.registry.InMemoryServiceRegistry;
import org.zowe.apiml.registry.RegistrationKind;
import org.zowe.apiml.registry.RegistrySettings;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Batching, retry and loop prevention for peer replication, driven through a stub transport.
 * <p>
 * No socket and no TLS handshake here on purpose: the logic that decides <em>what</em> to send, when to give up
 * and when to promote a heartbeat into a registration is where the HA bugs live, and it is worth testing without
 * a live peer. The transport implementation itself is the Spring layer's problem.
 */
class PeerReplicationTest {

    private static final long NOW = 1_700_000_000_000L;

    /** Records what it was asked to send and answers with whatever the test queued up. */
    private static final class StubTransport implements ReplicationTransport {

        private final List<ReplicationBatch> sent = new ArrayList<>();
        private final List<Object> answers = new ArrayList<>();

        void willRespond(ReplicationResponse response) {
            answers.add(response);
        }

        void willFail() {
            answers.add(new ReplicationTransportException("peer unreachable"));
        }

        /** A peer that answers with something the client cannot parse. */
        void willExplode() {
            answers.add(new IllegalStateException("malformed peer response"));
        }

        @Override
        public ReplicationResponse send(String peerUrl, ReplicationBatch batch)
            throws ReplicationTransportException {

            sent.add(batch);
            Object answer = answers.isEmpty() ? null : answers.remove(0);
            if (answer instanceof ReplicationTransportException failure) {
                throw failure;
            }
            if (answer instanceof RuntimeException malformed) {
                throw malformed;
            }
            if (answer instanceof ReplicationResponse response) {
                return response;
            }
            // Default: accept everything.
            List<ReplicationResponse.Item> items = new ArrayList<>();
            batch.items().forEach(item -> items.add(new ReplicationResponse.Item(200, null)));
            return new ReplicationResponse(items);
        }
    }

    private long now;
    private StubTransport transport;
    private InMemoryServiceRegistry registry;
    private PeerNode peer;
    private PeerReplicator replicator;

    @BeforeEach
    void setUp() {
        now = NOW;
        transport = new StubTransport();
        registry = new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), () -> now);
        peer = new PeerNode("https://peer:10011/eureka/", transport, 3, 250, registry);
        replicator = new PeerReplicator(List.of(peer), registry);
        registry.addListener(replicator);
    }

    private ServiceInstance instance(String service, int port) {
        return ServiceInstance.builder()
            .instanceId("localhost:" + service + ":" + port)
            .appName(service.toUpperCase())
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(port, true)
            .vipAddress(service)
            .status(InstanceStatus.UP)
            .lease(Lease.renewable(30, 90, now))
            .build();
    }

    // -----------------------------------------------------------------------------------------------------
    // Loop prevention
    // -----------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("a local registration is replicated")
    void replicatesLocalChanges() {
        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
        assertEquals(1, peer.pendingCount());

        peer.flush();
        assertEquals(1, transport.sent.size());
        assertEquals(ReplicationAction.REGISTER, transport.sent.get(0).items().get(0).action());
    }

    @Test
    @DisplayName("a replicated item is stamped with the origin version after the change")
    void stampsReplicatedItemsWithTheOriginVersion() {
        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
        assertEquals(2, registry.version());

        peer.flush();
        assertEquals(2L, transport.sent.get(0).items().get(0).version());
    }

    @Test
    @DisplayName("a re-registration the queue de-duplicates still converges the version with the peer")
    void deduplicatedReRegistrationCarriesTheFinalVersion() {
        InMemoryServiceRegistry peerRegistry = new InMemoryServiceRegistry(
            RegistrySettings.defaults(), List.of(), () -> now);
        ServiceInstance starting = instance("gateway", 10010).toBuilder()
            .status(InstanceStatus.STARTING).build();

        registry.register(starting, RegistrationKind.DYNAMIC);
        registry.register(starting.toBuilder().status(InstanceStatus.UP).build(), RegistrationKind.DYNAMIC);
        assertEquals(3, registry.version(), "both local registrations advanced the origin's counter");

        peer.flush();
        ReplicationBatch batch = transport.sent.get(transport.sent.size() - 1);
        assertEquals(1, batch.items().size(), "the STARTING item is superseded by the UP one");
        ReplicationItem item = batch.items().get(0);
        assertEquals(3L, item.version(), "the item carries the origin's latest version, not the superseded one");

        // What the receiving peer's replication endpoint does: apply the copy, then adopt the stamped version.
        peerRegistry.register(item.instance(), RegistrationKind.REPLICATED);
        peerRegistry.adoptVersion(item.version());

        assertEquals(registry.version(), peerRegistry.version(),
            "both nodes report the same version for the same converged registry");
        assertEquals(InstanceStatus.UP,
            peerRegistry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow().status());
    }

    @Test
    @DisplayName("a change that arrived from a peer is never sent back - otherwise two nodes loop forever")
    void doesNotReplicateChangesThatCameFromAPeer() {
        registry.register(instance("gateway", 10010), RegistrationKind.REPLICATED);
        assertEquals(0, peer.pendingCount());

        registry.renew("GATEWAY", "localhost:gateway:10010", true);
        assertEquals(0, peer.pendingCount());

        registry.overrideStatus("GATEWAY", "localhost:gateway:10010", InstanceStatus.OUT_OF_SERVICE, true);
        assertEquals(0, peer.pendingCount());

        registry.cancel("GATEWAY", "localhost:gateway:10010", true);
        assertEquals(0, peer.pendingCount());
    }

    @Test
    @DisplayName("an eviction is NOT replicated - each node expires on its own view of the heartbeats")
    void doesNotReplicateEvictions() {
        InMemoryServiceRegistry evicting = new InMemoryServiceRegistry(
            RegistrySettings.defaults().withSelfPreservation(false), List.of(), () -> now);
        PeerNode evictingPeer = new PeerNode("https://peer:10011/eureka/", transport, 3, 250, evicting);
        evicting.addListener(new PeerReplicator(List.of(evictingPeer), evicting));

        evicting.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
        evicting.openForTraffic(1);
        evictingPeer.flush();
        transport.sent.clear();

        now += 10 * 60 * 1000;
        assertEquals(1, evicting.evict(0));

        assertEquals(0, evictingPeer.pendingCount(),
            "replicating an eviction lets a degraded replication link cancel a live instance on the peer");
    }

    @Test
    @DisplayName("an explicit cancel is still replicated")
    void replicatesExplicitCancels() {
        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
        peer.flush();
        transport.sent.clear();

        registry.cancel("GATEWAY", "localhost:gateway:10010", false);
        peer.flush();

        assertEquals(ReplicationAction.CANCEL, transport.sent.get(0).items().get(0).action());
    }

    @Test
    void localYamlTakesOwnershipEvenWhenAPeerRegisteredFirst() {
        var local = instance("catalog", 10014);
        registry.register(local.toBuilder().hostName("peer").lastDirtyTimestamp(NOW).build(),
            RegistrationKind.REPLICATED);
        registry.openForTraffic(0);
        assertEquals(1, registry.expectedClientsSendingRenews());

        registry.register(local, RegistrationKind.STATIC);

        var stored = registry.instance(local.appName(), local.instanceId()).orElseThrow();
        assertTrue(stored.lease().permanent());
        assertEquals(local.hostName(), stored.hostName());
        assertEquals(0, registry.expectedClientsSendingRenews());
        assertEquals(0, peer.pendingCount());
    }

    @Test
    void yamlDefinitionsStayLocalAndKeepTheirPermanentLease() {
        var local = instance("catalog", 10014);
        registry.openForTraffic(0);
        registry.register(local, RegistrationKind.STATIC);
        registry.register(local.toBuilder().hostName("peer").lastDirtyTimestamp(NOW).build(),
            RegistrationKind.REPLICATED);

        var stored = registry.instance(local.appName(), local.instanceId()).orElseThrow();
        assertTrue(stored.lease().permanent());
        assertEquals(local.hostName(), stored.hostName());
        assertEquals(0, registry.expectedClientsSendingRenews());
        registry.updateMetadata(local.appName(), local.instanceId(), Map.of("description", "updated"));
        registry.cancel(local.appName(), local.instanceId(), false);
        assertEquals(0, peer.pendingCount());

        registry.register(instance("gateway", 10010), RegistrationKind.CORE);
        assertEquals(1, peer.flush());
        assertEquals(ReplicationAction.REGISTER, transport.sent.get(0).items().get(0).action());
    }

    @Test
    @DisplayName("a replicated cancel cannot remove this node's own static or self registration")
    void replicatedCancelDoesNotRemoveStaticOrSelf() {
        registry.register(instance("gateway", 10010), RegistrationKind.STATIC);
        registry.register(instance("discovery", 10011), RegistrationKind.SELF);

        assertTrue(registry.cancel("GATEWAY", "localhost:gateway:10010", true));
        assertTrue(registry.cancel("DISCOVERY", "localhost:discovery:10011", true));

        assertTrue(registry.instance("GATEWAY", "localhost:gateway:10010").isPresent());
        assertTrue(registry.instance("DISCOVERY", "localhost:discovery:10011").isPresent());

        // A client cancel is acknowledged and ignored too; the owner of the definition removes it.
        assertTrue(registry.cancel("GATEWAY", "localhost:gateway:10010", false));
        assertTrue(registry.instance("GATEWAY", "localhost:gateway:10010").isPresent());
        assertTrue(registry.removeOwned("GATEWAY", "localhost:gateway:10010"));
        assertTrue(registry.instance("GATEWAY", "localhost:gateway:10010").isEmpty());
    }

    @Test
    @DisplayName("a replicated static registration gets an ordinary renewable lease, so a dead owner's statics expire")
    void replicatedStaticRegistrationIsHeldOnAnOrdinaryLease() {
        InMemoryServiceRegistry peerRegistry = new InMemoryServiceRegistry(
            RegistrySettings.defaults(), List.of(), () -> now);
        ServiceInstance gateway = instance("gateway", 10010).toBuilder()
            .lease(Lease.permanent(now))
            .build();
        peerRegistry.openForTraffic(1);

        peerRegistry.register(gateway, RegistrationKind.REPLICATED);

        ServiceInstance stored = peerRegistry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow();
        assertEquals(Lease.Kind.RENEWABLE, stored.lease().kind());
        assertEquals(RegistrySettings.DEFAULT_LEASE_DURATION_SECS, stored.lease().durationSecs());
        assertEquals(RegistrySettings.DEFAULT_RENEWAL_INTERVAL_SECS, stored.lease().renewalIntervalSecs());
        assertEquals(2, peerRegistry.expectedClientsSendingRenews(),
            "the peer counts the replicated copy as a client that renews - the owner's replicated heartbeats");

        long afterLease = now + 2L * RegistrySettings.DEFAULT_LEASE_DURATION_SECS * 1000L + 1000L;
        assertTrue(stored.lease().expired(afterLease),
            "with the owner gone the copy has to expire; a permanent-or-50-day lease would stay UP for weeks");
        assertFalse(gateway.lease().expired(afterLease));

        // While the owner is alive its replicated heartbeats keep the copy from expiring.
        assertTrue(peerRegistry.renew("GATEWAY", "localhost:gateway:10010", true));
        ServiceInstance renewed = peerRegistry.instance("GATEWAY", "localhost:gateway:10010").orElseThrow();
        assertFalse(renewed.lease().expired(now + 60_000L));
    }

    @Test
    @DisplayName("clearing an override replicates a DeleteStatusOverride, not a new override")
    void replicatesStatusOverrideClearAsDelete() {
        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
        registry.overrideStatus("GATEWAY", "localhost:gateway:10010", InstanceStatus.OUT_OF_SERVICE, false);
        peer.flush();
        transport.sent.clear();

        registry.clearStatusOverride("GATEWAY", "localhost:gateway:10010", InstanceStatus.UP, false);
        peer.flush();

        assertEquals(ReplicationAction.DELETE_STATUS_OVERRIDE, transport.sent.get(0).items().get(0).action(),
            "sending StatusUpdate here pins the restored status as a permanent override on the peer");
    }

    @Test
    @DisplayName("a metadata update is replicated as a full registration so the peer gets the new values")
    void replicatesMetadataUpdates() {
        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
        peer.flush();
        transport.sent.clear();

        registry.updateMetadata("GATEWAY", "localhost:gateway:10010",
            Map.of("apiml.externalUrl", "https://example.org"));
        peer.flush();

        ReplicationItem item = transport.sent.get(0).items().get(0);
        assertEquals(ReplicationAction.REGISTER, item.action());
        assertEquals("https://example.org", item.instance().metadata().get("apiml.externalUrl"));
    }

    @Test
    @DisplayName("Register, Cancel, Register for the same instance reaches the peer in creation order")
    void queueKeepsCreationOrderForTheSameInstance() {
        ServiceInstance gateway = instance("gateway", 10010);
        peer.enqueue(ReplicationItem.register(gateway));
        peer.enqueue(ReplicationItem.cancel(gateway));
        peer.enqueue(ReplicationItem.register(gateway));
        peer.flush();

        ReplicationBatch sent = transport.sent.get(0);
        assertEquals(List.of(ReplicationAction.CANCEL, ReplicationAction.REGISTER),
            sent.items().stream().map(ReplicationItem::action).toList(),
            "the newer registration must be last, otherwise the peer ends up with the instance cancelled");
    }

    @Test
    @DisplayName("a failed older change is re-queued ahead of a newer one queued while the flush was in flight")
    void requeueKeepsOrderBeforeNewerChanges() {
        ServiceInstance gateway = instance("gateway", 10010);
        peer.enqueue(ReplicationItem.register(gateway));
        transport.willFail();
        assertEquals(0, peer.flush());

        peer.enqueue(ReplicationItem.cancel(gateway));
        peer.flush();

        ReplicationBatch sent = transport.sent.get(transport.sent.size() - 1);
        assertEquals(List.of(ReplicationAction.REGISTER, ReplicationAction.CANCEL),
            sent.items().stream().map(ReplicationItem::action).toList());
    }

    @Test
    @DisplayName("a newer change for the same key supersedes the re-queued older one")
    void newerChangeDropsTheRequeuedOlderOne() {
        ServiceInstance gateway = instance("gateway", 10010);
        peer.enqueue(ReplicationItem.register(gateway));
        transport.willFail();
        peer.flush();

        peer.enqueue(ReplicationItem.register(gateway.toBuilder().status(InstanceStatus.OUT_OF_SERVICE).build()));
        peer.flush();

        ReplicationBatch sent = transport.sent.get(transport.sent.size() - 1);
        assertEquals(1, sent.items().size());
        assertEquals(InstanceStatus.OUT_OF_SERVICE.name(), sent.items().get(0).status());
    }

    @Test
    @DisplayName("a per-item refusal drops that item only, does not retry it, and does not mark the peer down")
    void refusedItemIsDroppedWithoutRetry() {
        ServiceInstance gateway = instance("gateway", 10010);
        ServiceInstance catalog = instance("catalog", 10011);
        peer.enqueue(ReplicationItem.register(gateway));
        peer.enqueue(ReplicationItem.register(catalog));
        transport.willRespond(new ReplicationResponse(List.of(
            new ReplicationResponse.Item(409, null),
            new ReplicationResponse.Item(200, null))));

        assertEquals(1, peer.flush());
        assertEquals(0, peer.pendingCount(), "a per-item refusal is not retried");
        assertEquals(0, peer.consecutiveFailures());
    }

    // -----------------------------------------------------------------------------------------------------
    // Batching
    // -----------------------------------------------------------------------------------------------------

    @Nested
    class Batching {

        @Test
        @DisplayName("repeated heartbeats collapse - a slow peer must not accumulate a queue it cannot drain")
        void deduplicatesRepeatedChanges() {
            registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
            peer.flush();

            for (int i = 0; i < 50; i++) {
                registry.renew("GATEWAY", "localhost:gateway:10010", false);
            }
            assertEquals(1, peer.pendingCount(), "50 heartbeats for one instance are one pending change");
        }

        @Test
        void sendsEveryQueuedInstanceInOneBatch() {
            for (int i = 0; i < 5; i++) {
                registry.register(instance("service" + i, 10100 + i), RegistrationKind.DYNAMIC);
            }
            assertEquals(5, peer.pendingCount());

            peer.flush();
            assertEquals(1, transport.sent.size(), "one round trip, not five");
            assertEquals(5, transport.sent.get(0).size());
        }

        @Test
        void respectsTheMaximumBatchSize() {
            PeerNode small = new PeerNode("https://peer:10011/eureka/", transport, 3, 2, registry);
            for (int i = 0; i < 5; i++) {
                small.enqueue(ReplicationItem.register(instance("service" + i, 10100 + i)));
            }

            small.flush();
            assertEquals(2, transport.sent.get(0).size());
            assertEquals(3, small.pendingCount(), "the remainder waits for the next flush");
        }

        @Test
        void flushingAnEmptyQueueSendsNothing() {
            assertEquals(0, peer.flush());
            assertTrue(transport.sent.isEmpty());
        }
    }

    // -----------------------------------------------------------------------------------------------------
    // Failure handling
    // -----------------------------------------------------------------------------------------------------

    @Nested
    class Failures {

        @Test
        void requeuesAfterATransportFailureSoTheChangeIsNotLost() {
            registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
            transport.willFail();

            assertEquals(0, peer.flush());
            assertEquals(1, peer.pendingCount(), "the change must survive a failed attempt");
            assertEquals(1, peer.consecutiveFailures());

            assertEquals(1, peer.flush(), "the retry succeeds");
            assertEquals(0, peer.pendingCount());
            assertEquals(0, peer.consecutiveFailures(), "a success clears the failure count");
        }

        @Test
        @DisplayName("past the retry budget the queue is dropped, so an unreachable peer is not a memory leak")
        void stopsRequeueingOnceTheRetryBudgetIsSpent() {
            registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);

            for (int attempt = 0; attempt < 5; attempt++) {
                transport.willFail();
                peer.flush();
            }

            assertTrue(peer.exhausted());
            assertEquals(0, peer.pendingCount(),
                "an unreachable peer must not grow an unbounded backlog on a node that is otherwise healthy");
        }

        @Test
        void aMalformedResponseCountsAsAFailureAndKeepsTheBatch() {
            registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
            transport.willExplode();

            assertEquals(0, peer.flush());
            assertEquals(1, peer.consecutiveFailures());
            assertEquals(1, peer.pendingCount(), "the batch must be re-queued, not dropped");

            assertEquals(1, peer.flush(), "the retry succeeds");
            assertEquals(0, peer.consecutiveFailures());
            assertEquals(0, peer.pendingCount());
        }

        @Test
        void oneDeadPeerDoesNotStopTheOthers() {
            StubTransport deadTransport = new StubTransport();
            PeerNode dead = new PeerNode("https://dead:10011/eureka/", deadTransport, 0, 250, registry);
            PeerReplicator two = new PeerReplicator(List.of(peer, dead), registry);
            registry.addListener(two);

            registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
            deadTransport.willFail();
            deadTransport.willFail();

            PeerReplicator.FlushResult result = two.flushAll();
            assertTrue(result.accepted() >= 1, "the healthy peer was still served");
            assertTrue(result.anyExhausted());
            assertEquals("https://dead:10011/eureka/", result.exhausted().get(0).peerUrl());
        }
    }

    // -----------------------------------------------------------------------------------------------------
    // The 404 path
    // -----------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("a 404 on a replicated heartbeat is promoted to a full registration")
    void promotesAHeartbeatThePeerDoesNotRecogniseIntoARegistration() {
        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
        peer.flush();
        transport.sent.clear();

        registry.renew("GATEWAY", "localhost:gateway:10010", false);
        // The peer has never seen this instance - it restarted with an empty registry, or a partition healed.
        transport.willRespond(new ReplicationResponse(List.of(new ReplicationResponse.Item(404, null))));

        peer.flush();
        assertEquals(1, peer.pendingCount(),
            "the 404 must leave a follow-up queued, or the instance stays missing from that peer");

        peer.flush();
        ReplicationBatch followUp = transport.sent.get(transport.sent.size() - 1);
        assertEquals(ReplicationAction.REGISTER, followUp.items().get(0).action());
        assertNotNull(followUp.items().get(0).instance(),
            "the follow-up has to carry the instance body, which is the whole point");
    }

    @Test
    void delayedConflictCannotRecreateACancelledInstance() {
        var gateway = instance("gateway", 10010);
        registry.register(gateway, RegistrationKind.DYNAMIC);
        peer.flush();
        registry.renew(gateway.appName(), gateway.instanceId(), false);
        registry.cancel(gateway.appName(), gateway.instanceId(), false);
        transport.willRespond(new ReplicationResponse(List.of(
            new ReplicationResponse.Item(409, gateway.toBuilder().lastDirtyTimestamp(NOW).build()),
            new ReplicationResponse.Item(200, null))));

        assertEquals(1, peer.flush());
        assertTrue(registry.instance(gateway.appName(), gateway.instanceId()).isEmpty());
        assertEquals(0, registry.size());
    }

    @Test
    void doesNotRePromoteARegistrationThatWasItselfRejected() {
        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
        transport.willRespond(new ReplicationResponse(List.of(new ReplicationResponse.Item(404, null))));

        peer.flush();
        assertEquals(0, peer.pendingCount(),
            "a rejected Register must not loop; promoting it again would send the same thing forever");
    }

    @Test
    void doesNotPromoteWhenTheInstanceHasSinceGoneAway() {
        registry.register(instance("gateway", 10010), RegistrationKind.DYNAMIC);
        peer.flush();
        registry.renew("GATEWAY", "localhost:gateway:10010", false);
        registry.cancel("GATEWAY", "localhost:gateway:10010", false);

        // Cancel supersedes the heartbeat in the queue, and the instance is gone, so there is nothing to promote.
        transport.willRespond(new ReplicationResponse(List.of(
            new ReplicationResponse.Item(404, null), new ReplicationResponse.Item(404, null))));
        peer.flush();

        assertFalse(peer.pendingCount() > 0 && registry.instance("GATEWAY", "localhost:gateway:10010").isPresent());
    }

}
