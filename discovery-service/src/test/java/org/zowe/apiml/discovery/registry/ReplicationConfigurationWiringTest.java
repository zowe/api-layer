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

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.zowe.apiml.registry.ServiceRegistry;
import org.zowe.apiml.registry.codec.RegistryCodec;
import org.zowe.apiml.registry.replication.PeerNode;
import org.zowe.apiml.registry.replication.PeerReplicator;
import org.zowe.apiml.registry.replication.ReplicationTransport;

import java.util.List;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The peer replication wiring itself: which peers are created, the transport built for them, and the flush task
 * that drains their queues.
 */
class ReplicationConfigurationWiringTest {

    private static ReplicationConfiguration configuration(String allPeersUrls) {
        ReplicationConfiguration config = new ReplicationConfiguration();
        ReflectionTestUtils.setField(config, "allPeersUrls", allPeersUrls);
        ReflectionTestUtils.setField(config, "serviceHostname", "discovery-service");
        ReflectionTestUtils.setField(config, "servicePort", 10011);
        ReflectionTestUtils.setField(config, "internalDiscoveryPort", null);
        ReflectionTestUtils.setField(config, "maxPeerRetries", 10);
        ReflectionTestUtils.setField(config, "maxBatchSize", 250);
        return config;
    }

    @Test
    @DisplayName("every configured peer other than this node becomes a peer node and the replicator is registered as a listener")
    void peerReplicatorIsBuiltForEachRemotePeer() {
        ServiceRegistry registry = mock(ServiceRegistry.class);
        ReplicationTransport transport = mock(ReplicationTransport.class);
        ReplicationConfiguration config = configuration(
            "https://discovery-service-2:10011/eureka,https://discovery-service:10011/eureka");

        PeerReplicator replicator = config.peerReplicator(registry, transport);

        List<String> urls = replicator.peers().stream().map(PeerNode::peerUrl).toList();
        assertEquals(List.of("https://discovery-service-2:10011/eureka"), urls,
            "this node must be dropped so it never replicates to itself");
        verify(registry).addListener(replicator);
    }

    @Test
    @DisplayName("no configured peers means a standalone node with an empty peer list")
    void standaloneNodeHasNoPeers() {
        ServiceRegistry registry = mock(ServiceRegistry.class);
        ReplicationTransport transport = mock(ReplicationTransport.class);
        ReplicationConfiguration config = configuration(" ");

        PeerReplicator replicator = config.peerReplicator(registry, transport);

        assertTrue(replicator.peers().isEmpty());
        verify(registry).addListener(replicator);
    }

    @Test
    @DisplayName("a blank or absent peer list yields no peer URLs, and empty tokens are skipped")
    void blankPeerListsYieldNoPeers() {
        assertTrue(configuration(null).peerUrls().isEmpty());
        assertTrue(configuration("   ").peerUrls().isEmpty());
        assertEquals(List.of("https://discovery-service-2:10011/eureka"),
            configuration(",https://discovery-service-2:10011/eureka,").peerUrls());
    }

    @Test
    @DisplayName("a URL whose port is not one of ours stays a peer even when the host matches, with or without the internal port")
    void sameHostDifferentPortIsAPeer() {
        ReplicationConfiguration withoutInternal = configuration("https://discovery-service:10021/eureka");
        assertEquals(List.of("https://discovery-service:10021/eureka"), withoutInternal.peerUrls());

        ReplicationConfiguration withInternal = configuration("https://discovery-service:10031/eureka");
        ReflectionTestUtils.setField(withInternal, "servicePort", 10010);
        ReflectionTestUtils.setField(withInternal, "internalDiscoveryPort", 10011);
        assertEquals(List.of("https://discovery-service:10031/eureka"), withInternal.peerUrls());
    }

    @Test
    @DisplayName("the replication transport is built from the configured verification, AT-TLS and credential settings")
    void replicationTransportIsBuilt() throws Exception {
        ReplicationConfiguration config = configuration("");
        ReflectionTestUtils.setField(config, "discoveryUserid", "eureka");
        ReflectionTestUtils.setField(config, "discoveryPassword", "secret");
        javax.net.ssl.SSLContext sslContext = javax.net.ssl.SSLContext.getDefault();

        Object transport = config.replicationTransport(sslContext, new RegistryCodec());

        org.junit.jupiter.api.Assertions.assertInstanceOf(HttpReplicationTransport.class, transport);
    }

    @Test
    @DisplayName("the flush task does nothing when no peers are configured")
    void flushTaskSkipsWhenThereAreNoPeers() {
        PeerReplicator replicator = mock(PeerReplicator.class);
        when(replicator.peers()).thenReturn(List.of());

        new ReplicationConfiguration.ReplicationFlushTask(replicator).flush();

        verify(replicator).peers();
        verify(replicator, never()).flushAll();
    }

    @Test
    @DisplayName("the flush task logs every exhausted peer after flushing")
    void flushTaskReportsExhaustedPeers() {
        PeerReplicator replicator = mock(PeerReplicator.class);
        PeerNode peer = mock(PeerNode.class);
        when(peer.peerUrl()).thenReturn("https://discovery-service-2:10011/eureka");
        when(peer.consecutiveFailures()).thenReturn(11);
        when(replicator.peers()).thenReturn(List.of(peer));
        when(replicator.flushAll()).thenReturn(new PeerReplicator.FlushResult(0, List.of(peer)));

        new ReplicationConfiguration.ReplicationFlushTask(replicator).flush();

        verify(replicator).flushAll();
        verify(peer).peerUrl();
        verify(peer).consecutiveFailures();
    }

    @Test
    @DisplayName("the flush task drains the queue without any peer being exhausted")
    void flushTaskHandlesAHealthyFlush() {
        PeerReplicator replicator = mock(PeerReplicator.class);
        PeerNode peer = mock(PeerNode.class);
        when(replicator.peers()).thenReturn(List.of(peer));
        when(replicator.flushAll()).thenReturn(new PeerReplicator.FlushResult(3, List.of()));

        new ReplicationConfiguration.ReplicationFlushTask(replicator).flush();

        verify(replicator).flushAll();
        verifyNoInteractions(peer);
    }

}
