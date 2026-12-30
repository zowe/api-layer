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

import org.junit.jupiter.api.Test;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Value-object contracts of the replication protocol: the mixed-case action names, the defensive copies used to
 * hand a batch to a transport, the monitoring helpers, and the exception constructors.
 */
class ReplicationValueObjectsTest {

    private static ServiceInstance instance(InstanceStatus status, InstanceStatus overridden) {
        return ServiceInstance.builder()
            .instanceId("localhost:gateway:10010")
            .appName("GATEWAY")
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .status(status)
            .overriddenStatus(overridden)
            .lease(Lease.renewable(30, 90, 1_700_000_000_000L))
            .build();
    }

    @Test
    void replicationActionParsesTheMixedCaseWireNamesAndRejectsUnknownOnes() {
        assertNull(ReplicationAction.fromWire(null));
        assertEquals("Heartbeat", ReplicationAction.HEARTBEAT.wireName());
        assertEquals("Register", ReplicationAction.REGISTER.wireName());
        assertEquals("Cancel", ReplicationAction.CANCEL.wireName());
        assertEquals("StatusUpdate", ReplicationAction.STATUS_UPDATE.wireName());
        assertEquals("DeleteStatusOverride", ReplicationAction.DELETE_STATUS_OVERRIDE.wireName());

        for (ReplicationAction action : ReplicationAction.values()) {
            assertEquals(action, ReplicationAction.fromWire(action.wireName()));
            assertEquals(action, ReplicationAction.fromWire("  " + action.wireName().toLowerCase() + " "));
        }
        assertNull(ReplicationAction.fromWire("BOGUS"));

        assertTrue(ReplicationAction.REGISTER.carriesInstance());
        assertFalse(ReplicationAction.HEARTBEAT.carriesInstance());
        assertFalse(ReplicationAction.CANCEL.carriesInstance());
        assertFalse(ReplicationAction.STATUS_UPDATE.carriesInstance());
        assertFalse(ReplicationAction.DELETE_STATUS_OVERRIDE.carriesInstance());
    }

    @Test
    void replicationBatchDefensivelyCopiesItsItems() {
        List<ReplicationItem> source = new ArrayList<>();
        ReplicationBatch empty = new ReplicationBatch(source);
        source.add(ReplicationItem.register(instance(InstanceStatus.UP, InstanceStatus.UNKNOWN)));

        assertTrue(empty.isEmpty());
        assertEquals(0, empty.size(), "the constructor must copy the source list");

        ReplicationBatch one = new ReplicationBatch(List.of(ReplicationItem.cancel(instance(InstanceStatus.UP,
            InstanceStatus.UNKNOWN))));
        assertFalse(one.isEmpty());
        assertEquals(1, one.size());
        List<ReplicationItem> items = one.items();
        ReplicationItem heartbeat = ReplicationItem.heartbeat(instance(InstanceStatus.UP, InstanceStatus.UNKNOWN));
        assertThrows(UnsupportedOperationException.class, () -> items.add(heartbeat));
    }

    @Test
    void replicationItemBuildersCarryTheInstanceOnlyForRegistrations() {
        ServiceInstance withStatus = instance(InstanceStatus.UP, InstanceStatus.OUT_OF_SERVICE);
        ReplicationItem registered = ReplicationItem.register(withStatus);
        assertEquals(ReplicationAction.REGISTER, registered.action());
        assertEquals("GATEWAY", registered.appName());
        assertEquals("localhost:gateway:10010", registered.id());
        assertEquals("UP", registered.status());
        assertEquals("OUT_OF_SERVICE", registered.overriddenStatus());
        assertSame(withStatus, registered.instance());
        assertNull(registered.version());

        ReplicationItem heartbeat = ReplicationItem.heartbeat(withStatus);
        assertEquals(ReplicationAction.HEARTBEAT, heartbeat.action());
        assertNull(heartbeat.instance());
        assertNull(heartbeat.version());
        assertEquals("GATEWAY/localhost:gateway:10010/HEARTBEAT", heartbeat.dedupeKey());
        assertEquals(ReplicationAction.CANCEL, ReplicationItem.cancel(withStatus).action());
        assertEquals(ReplicationAction.STATUS_UPDATE, ReplicationItem.statusUpdate(withStatus).action());
        assertEquals(ReplicationAction.DELETE_STATUS_OVERRIDE,
            ReplicationItem.deleteStatusOverride(withStatus).action());

        ReplicationItem versioned = registered.withVersion(7L);
        assertEquals(7L, versioned.version());
        assertNull(registered.version(), "withVersion returns a copy");
        assertSame(registered.instance(), versioned.instance());

        ServiceInstance noStatus = instance(null, null);
        ReplicationItem statusless = ReplicationItem.register(noStatus);
        assertNull(statusless.status(), "a missing status stays null on the wire rather than NPEing");
        assertNull(statusless.overriddenStatus());
        assertNull(ReplicationItem.heartbeat(noStatus).status());
    }

    @Test
    void replicationResponseVerdictsAndReRegistrationPredicate() {
        assertFalse(new ReplicationResponse.Item(199, null).success());
        assertTrue(new ReplicationResponse.Item(200, null).success());
        assertTrue(new ReplicationResponse.Item(299, null).success());
        assertFalse(new ReplicationResponse.Item(300, null).success());
        assertFalse(new ReplicationResponse.Item(404, null).success());
        assertTrue(new ReplicationResponse.Item(404, null).notFound());
        assertFalse(new ReplicationResponse.Item(403, null).notFound());

        List<ReplicationResponse.Item> source = new ArrayList<>();
        source.add(new ReplicationResponse.Item(404, null));
        source.add(new ReplicationResponse.Item(200, null));
        ReplicationResponse response = new ReplicationResponse(source);
        source.clear();

        assertEquals(2, response.items().size(), "the constructor must copy the source list");
        assertTrue(response.requiresReRegistration(0));
        assertFalse(response.requiresReRegistration(1));
        assertFalse(response.requiresReRegistration(2), "an index the peer did not answer needs no promotion");
        assertFalse(new ReplicationResponse(List.of()).requiresReRegistration(0));
        List<ReplicationResponse.Item> responseItems = response.items();
        ReplicationResponse.Item extra = new ReplicationResponse.Item(200, null);
        assertThrows(UnsupportedOperationException.class, () -> responseItems.add(extra));
    }

    @Test
    void replicationTransportExceptionPreservesMessageAndCause() {
        Throwable cause = new IllegalStateException("connection refused");
        ReplicationTransport.ReplicationTransportException withCause =
            new ReplicationTransport.ReplicationTransportException("peer unreachable", cause);
        assertEquals("peer unreachable", withCause.getMessage());
        assertSame(cause, withCause.getCause());

        ReplicationTransport.ReplicationTransportException messageOnly =
            new ReplicationTransport.ReplicationTransportException("peer timed out");
        assertEquals("peer timed out", messageOnly.getMessage());
        assertNull(messageOnly.getCause());
    }
}
