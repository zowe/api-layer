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

import lombok.extern.slf4j.Slf4j;
import org.zowe.apiml.registry.RegistrationKind;
import org.zowe.apiml.registry.ServiceRegistry;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * One peer Discovery Service, with an outbound queue.
 * <p>
 * Changes are accumulated and flushed in batches rather than sent one at a time - that is what makes replication
 * affordable when a hundred services heartbeat every thirty seconds. Eureka achieved this with a bounded
 * acceptor/executor/traffic-shaper trio ({@code com.netflix.eureka.util.batcher}, 17 classes); a de-duplicating
 * queue with a size and interval trigger covers the same ground in one class, because APIML replicates between a
 * handful of nodes rather than across a Netflix-scale fleet.
 * <p>
 * Two behaviours are load-bearing and reproduce the current implementation:
 * <ul>
 *     <li><b>De-duplication.</b> Only the newest change per instance per action is kept. Without it a slow peer
 *         accumulates a queue of stale heartbeats it can never drain.</li>
 *     <li><b>Heartbeat reconciliation.</b> A 404 requests a missing or newer registration. A 409 carries
 *         the peer's more recent copy. This repairs a missed update after an outage in either direction.</li>
 * </ul>
 * Ordering: every queued change carries the sequence number it was created at, and a batch is sent in sequence
 * order. Replacing an entry (or re-queuing a failed batch) therefore never moves an older change after a newer
 * one for the same instance - which for a {@code Register}, {@code Cancel}, {@code Register} sequence of the same
 * id would otherwise deliver the cancel last and leave the instance absent on the peer.
 */
@Slf4j
public final class PeerNode {

    private final String peerUrl;
    private final ReplicationTransport transport;
    private final int maxRetries;
    private final int maxBatchSize;

    private final ServiceRegistry registry;

    /** A queued change together with the point in time it was created, used to order a batch. */
    private record Queued(ReplicationItem item, long sequence) {
    }

    private final Map<String, Queued> pending = new LinkedHashMap<>();
    private long nextSequence;

    private final AtomicInteger consecutiveFailures = new AtomicInteger();

    public PeerNode(
        String peerUrl,
        ReplicationTransport transport,
        int maxRetries,
        int maxBatchSize,
        ServiceRegistry registry
    ) {
        this.peerUrl = peerUrl;
        this.transport = transport;
        this.maxRetries = maxRetries;
        this.maxBatchSize = maxBatchSize;
        this.registry = registry;
    }

    public String peerUrl() {
        return peerUrl;
    }

    /**
     * Queue a change, superseding any earlier one for the same instance and action.
     * <p>
     * The superseded entry is removed and re-added so it moves to the tail: {@code LinkedHashMap.put} keeps the
     * original position of an existing key, which delivered {@code Register}, {@code Cancel}, {@code Register} as
     * {@code Register}, {@code Cancel}.
     */
    public synchronized void enqueue(ReplicationItem item) {
        pending.remove(item.dedupeKey());
        pending.put(item.dedupeKey(), new Queued(item, nextSequence++));
    }

    public synchronized int pendingCount() {
        return pending.size();
    }

    public int consecutiveFailures() {
        return consecutiveFailures.get();
    }

    /** Whether this peer has failed more times in a row than {@code maxRetries} allows. */
    public boolean exhausted() {
        return consecutiveFailures.get() > maxRetries;
    }

    /**
     * Send everything queued, up to {@link #maxBatchSize}.
     *
     * @return the number of items the peer accepted
     */
    public int flush() {
        List<Queued> batch;
        synchronized (this) {
            if (pending.isEmpty()) {
                return 0;
            }
            batch = new ArrayList<>(pending.values());
            batch.sort(Comparator.comparingLong(Queued::sequence));
            if (batch.size() > maxBatchSize) {
                batch = new ArrayList<>(batch.subList(0, maxBatchSize));
            }
            batch.forEach(queued -> pending.remove(queued.item().dedupeKey()));
        }

        try {
            List<ReplicationItem> sent = batch.stream().map(Queued::item).toList();
            ReplicationResponse response = transport.send(peerUrl, new ReplicationBatch(sent));
            if (response == null || response.items() == null || response.items().size() > sent.size()) {
                // A malformed response is a failed flush, not a crash: escaping here would drop the batch,
                // leave the failure uncounted so the peer never looks exhausted, and abort replication to every
                // peer after this one in PeerReplicator.flushAll().
                throw new IllegalStateException("malformed replication response from " + peerUrl);
            }
            int accepted = handle(batch, response);
            consecutiveFailures.set(0);
            return accepted;
        } catch (ReplicationTransport.ReplicationTransportException | RuntimeException e) {
            consecutiveFailures.incrementAndGet();
            // Re-queue so the change is not lost, but only while retries remain. Past that the peer is treated as
            // down and the queue is dropped rather than grown without bound - an unreachable peer must not turn
            // into a memory leak on a node that is otherwise healthy.
            if (!exhausted()) {
                requeue(batch);
            }
            return 0;
        }
    }

    private void requeue(List<Queued> batch) {
        synchronized (this) {
            for (Queued queued : batch) {
                // Kept at its original sequence: a newer change for the same key (queued while the batch was in
                // flight) wins, and for any other key the failed item is still sent before what came after it.
                pending.putIfAbsent(queued.item().dedupeKey(), queued);
            }
        }
    }

    private int handle(List<Queued> batch, ReplicationResponse response) {
        int accepted = 0;
        List<Queued> unanswered = new ArrayList<>();
        for (int i = 0; i < batch.size(); i++) {
            Queued queued = batch.get(i);
            if (i >= response.items().size() || response.items().get(i) == null) {
                // The peer answered fewer items than were sent; keep the rest queued rather than lose them.
                unanswered.add(queued);
                continue;
            }
            accepted += handle(batch.get(i).item(), response.items().get(i));
        }
        if (!unanswered.isEmpty()) {
            requeue(unanswered);
        }
        return accepted;
    }

    /** A newer peer copy can repair a missed registration after the client fails over to this node. */
    private void reconcile(ReplicationItem sent, ServiceInstance newer) {
        if (newer == null || !sent.appName().equalsIgnoreCase(newer.appName()) || !sent.id().equals(newer.instanceId())) {
            return;
        }
        try {
            registry.register(newer, RegistrationKind.RECONCILED);
        } catch (RuntimeException e) {
            // A local registration interceptor can reject this copy. Keep processing the rest of the batch.
            log.warn("Rejected heartbeat conflict response from {} for {}/{}: {}",
                peerUrl, sent.appName(), sent.id(), e.getMessage());
        }
    }

    /**
     * @return 1 when the peer accepted the item
     */
    private int handle(ReplicationItem sent, ReplicationResponse.Item verdict) {
        if (verdict.success()) {
            return 1;
        }
        if (sent.action() == ReplicationAction.HEARTBEAT && verdict.statusCode() == 409) {
            reconcile(sent, verdict.responseEntity());
            return 0;
        }
        if (verdict.notFound() && sent.action() != ReplicationAction.REGISTER) {
            // The peer has a missing or stale registration.
            registry.instance(sent.appName(), sent.id())
                .ifPresent(instance -> enqueue(ReplicationItem.register(instance).withVersion(registry.version())));
            return 0;
        }
        // Refused for this item only (for instance an allow-list rejection on a peer with a different policy).
        // The peer is reachable, so the failure counter is still reset; the change is dropped rather than
        // retried forever, and the reason is logged because nothing else reports a per-item refusal.
        log.warn("Peer {} refused replicated {} for {}/{} with status {}",
            peerUrl, sent.action(), sent.appName(), sent.id(), verdict.statusCode());
        return 0;
    }

}
