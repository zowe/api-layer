/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.registry.model;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Value-object contracts of the registry model: wire-name translation, defensive copies, the equality and
 * toString used in logs and maps, null handling on the builder, and the lease expiry boundary.
 */
class ModelValueObjectsTest {

    private static final long T0 = 1_700_000_000_000L;

    private static ServiceInstance minimal(String id) {
        return ServiceInstance.builder()
            .instanceId(id)
            .appName("APP")
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .build();
    }

    // -----------------------------------------------------------------------------------------------------
    // DataCenterInfo / PortInfo
    // -----------------------------------------------------------------------------------------------------

    @Test
    void dataCenterInfoMapsKnownWireNamesAndFallsBackToMyOwn() {
        assertEquals(DataCenterInfo.MY_OWN, DataCenterInfo.fromWire(null));
        assertEquals(new DataCenterInfo(DataCenterInfo.Name.MY_OWN), DataCenterInfo.fromWire("MyOwn"));
        assertEquals(new DataCenterInfo(DataCenterInfo.Name.AMAZON), DataCenterInfo.fromWire(" amazon "));
        assertEquals(new DataCenterInfo(DataCenterInfo.Name.NETFLIX), DataCenterInfo.fromWire("NETFLIX"));
        assertEquals(DataCenterInfo.MY_OWN, DataCenterInfo.fromWire("SomethingElse"),
            "an unknown data centre must not fail a registration; it degrades to the only one APIML uses");

        assertEquals("MyOwn", DataCenterInfo.Name.MY_OWN.wireName());
        assertEquals("Amazon", DataCenterInfo.Name.AMAZON.wireName());
        assertEquals("Netflix", DataCenterInfo.Name.NETFLIX.wireName());
        assertEquals(DataCenterInfo.fromWire("Amazon").hashCode(), new DataCenterInfo(DataCenterInfo.Name.AMAZON).hashCode());
        assertTrue(new DataCenterInfo(DataCenterInfo.Name.AMAZON).toString().contains("AMAZON"));
    }

    @Test
    void portInfoFactoriesProduceTheExpectedFlags() {
        assertEquals(new PortInfo(10010, true), PortInfo.unsecure(10010, true));
        assertEquals(new PortInfo(10010, false), PortInfo.unsecure(10010, false));
        assertEquals(new PortInfo(PortInfo.DEFAULT_PORT, false), PortInfo.disabledDefault(PortInfo.DEFAULT_PORT));
        assertEquals(new PortInfo(PortInfo.DEFAULT_SECURE_PORT, false),
            PortInfo.disabledDefault(PortInfo.DEFAULT_SECURE_PORT));
        assertEquals(PortInfo.unsecure(10010, true).hashCode(), new PortInfo(10010, true).hashCode());
        assertTrue(PortInfo.unsecure(10010, true).toString().contains("10010"));
    }

    // -----------------------------------------------------------------------------------------------------
    // Application / Applications
    // -----------------------------------------------------------------------------------------------------

    @Test
    void applicationCopiesTheInstanceListAndReportsItsSize() {
        List<ServiceInstance> source = new ArrayList<>();
        source.add(minimal("a:1"));
        source.add(minimal("a:2"));

        Application application = new Application("APP", source);
        source.clear();

        assertEquals(2, application.size(), "the constructor must copy the caller's list");
        assertEquals(2, application.instances().size());
        List<ServiceInstance> instances = application.instances();
        ServiceInstance extra = minimal("a:3");
        assertThrows(UnsupportedOperationException.class, () -> instances.add(extra));
        assertEquals("Application[APP x2]", application.toString());
    }

    @Test
    void applicationsHashCodeHandlesUnknownStatusesAndToStringReportsTheCount() {
        ServiceInstance unknownStatus = ServiceInstance.builder()
            .instanceId("a:1")
            .appName("APP")
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .status(null)
            .build();
        ServiceInstance up = minimal("a:2");

        List<Application> apps = List.of(new Application("APP", List.of(unknownStatus, up)));
        Applications applications = new Applications(apps, 3L, "UNKNOWN_1_UP_1_");

        assertFalse(applications.empty());
        assertEquals(1, applications.applications().size());
        assertEquals("UNKNOWN_1_UP_1_", Applications.computeHashCode(apps),
            "a missing status counts as UNKNOWN, matching what the serialized instance reports");
        assertEquals("Applications[1 apps, hash=UNKNOWN_1_UP_1_]", applications.toString());
    }

    @Test
    void applicationsEmptyReflectsTheListAndConstructorCopiesIt() {
        List<Application> source = new ArrayList<>();
        Applications empty = new Applications(source, null, "");
        source.add(new Application("APP", List.of(minimal("a:1"))));

        assertTrue(empty.empty());
        assertTrue(empty.applications().isEmpty(), "the constructor must copy the caller's list");
        assertEquals("", Applications.computeHashCode(List.of()));
        assertFalse(new Applications(List.of(new Application("APP", List.of(minimal("a:1")))), 1L, "").empty());
    }

    // -----------------------------------------------------------------------------------------------------
    // Enums
    // -----------------------------------------------------------------------------------------------------

    @Test
    void actionTypeWireParsingIsLenientAndUnknownBecomesNull() {
        assertNull(ActionType.fromWire(null));
        assertEquals(ActionType.ADDED, ActionType.fromWire("added"));
        assertEquals(ActionType.MODIFIED, ActionType.fromWire("  modified "));
        assertEquals(ActionType.DELETED, ActionType.fromWire("DELETED"));
        assertNull(ActionType.fromWire("REMOVED"),
            "an action from a newer peer must be skipped rather than failing the response");
    }

    // -----------------------------------------------------------------------------------------------------
    // Lease
    // -----------------------------------------------------------------------------------------------------

    @Test
    void leaseExpiryHonoursTheEvictionTimestampAndRenewalUpdatesOnlyTheRenewalTime() {
        Lease lease = Lease.renewable(30, 90, T0);
        assertFalse(lease.expired(T0));
        assertFalse(lease.expired(T0 + 180_000L), "expiry is a strict greater-than at the doubled duration");
        assertTrue(lease.expired(T0 + 180_001L));

        Lease evicted = lease.evictedAt(T0 + 1_000L);
        assertEquals(T0 + 1_000L, evicted.evictionTimestamp());
        assertTrue(evicted.expired(T0 + 1_000L), "an explicit eviction timestamp expires the lease immediately");
        assertEquals(lease.durationSecs(), evicted.durationSecs());
        assertEquals(lease.renewalIntervalSecs(), evicted.renewalIntervalSecs());

        Lease explicitEviction = Lease.builder().evictionTimestamp(T0).lastRenewalTimestamp(T0).build();
        assertTrue(explicitEviction.expired(T0));

        Lease renewed = lease.renewedAt(T0 + 30_000L);
        assertEquals(T0 + 30_000L, renewed.lastRenewalTimestamp());
        assertEquals(T0, renewed.registrationTimestamp());
        assertEquals(90, renewed.durationSecs());
        assertEquals(30, renewed.renewalIntervalSecs());

        Lease permanent = Lease.permanent(T0);
        assertFalse(permanent.expired(Long.MAX_VALUE, 0L));
    }

    // -----------------------------------------------------------------------------------------------------
    // ServiceInstance
    // -----------------------------------------------------------------------------------------------------

    @Test
    void serviceIdDerivesFromAppNameAndHandlesNull() {
        assertEquals("app", minimal("a:1").serviceId());
        assertEquals("apicatalog", ServiceInstance.builder().instanceId("a:2").appName("ApiCatalog").build().serviceId());
        assertNull(ServiceInstance.builder().instanceId("a:3").appNameFromWire(null).build().serviceId());
    }

    @Test
    void equalityAndHashCodeUseTheInstanceIdOnly() {
        ServiceInstance first = minimal("a:1");
        ServiceInstance sameIdOtherHost = minimal("a:1").toBuilder().hostName("other").build();
        ServiceInstance otherId = minimal("a:2");

        assertEquals(first, first);
        assertEquals(first, sameIdOtherHost, "instance id is the registry key");
        assertEquals(first.hashCode(), sameIdOtherHost.hashCode());
        assertNotEquals(first, otherId);
        assertNotEquals(null, first);
        assertNotEquals("a:1", first);
        assertNotEquals(first.hashCode(), otherId.hashCode());
        assertEquals("ServiceInstance[a:1 UP]", first.toString());
    }

    @Test
    void builderHandlesNullNamesAndNullMetadata() {
        ServiceInstance instance = ServiceInstance.builder()
            .instanceId("a:1")
            .appName(null)
            .appGroupName(null)
            .metadata(null)
            .build();

        assertNull(instance.appName());
        assertNull(instance.appGroupName());
        assertTrue(instance.metadata().isEmpty());
        Map<String, String> metadata = instance.metadata();
        assertThrows(UnsupportedOperationException.class, () -> metadata.put("k", "v"));

        ServiceInstance withGroup = minimal("a:2").toBuilder().appGroupName("zowe group").build();
        assertEquals("ZOWE GROUP", withGroup.appGroupName());
    }

    @Test
    void metadataIsCopiedSortedAndImmutable() {
        Map<String, String> source = new LinkedHashMap<>();
        source.put("z.last", "2");
        source.put("a.first", "1");

        ServiceInstance instance = ServiceInstance.builder()
            .instanceId("a:1")
            .appName("APP")
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .metadata(source)
            .build();
        source.clear();

        assertEquals(List.of("a.first", "z.last"), new ArrayList<>(instance.metadata().keySet()),
            "metadata is stored in sorted order so the wire output is stable");
        assertEquals("1", instance.metadata().get("a.first"));
        Map<String, String> metadata = instance.metadata();
        assertThrows(UnsupportedOperationException.class, () -> metadata.put("k", "v"));
    }

    @Test
    void toBuilderRoundTripsEveryField() {
        ServiceInstance original = ServiceInstance.builder()
            .instanceId("localhost:gateway:10010")
            .appName("gateway")
            .appGroupName("zowe_group")
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .sid("sid-1")
            .port(10010, true)
            .securePort(10011, true)
            .homePageUrl("https://localhost:10010/")
            .statusPageUrl("https://localhost:10010/status")
            .healthCheckUrl("https://localhost:10010/health")
            .secureHealthCheckUrl("https://localhost:10011/health")
            .vipAddress("gateway")
            .secureVipAddress("secure-gateway")
            .countryId(7)
            .dataCenterInfo(new DataCenterInfo(DataCenterInfo.Name.MY_OWN))
            .status(InstanceStatus.OUT_OF_SERVICE)
            .overriddenStatus(InstanceStatus.DOWN)
            .lease(Lease.renewable(30, 90, T0))
            .coordinatingDiscoveryServer(true)
            .metadata(Map.of("b", "2", "a", "1"))
            .lastUpdatedTimestamp(T0 + 10)
            .lastDirtyTimestamp(T0 + 20)
            .actionType(ActionType.MODIFIED)
            .asgName("asg-1")
            .build();

        ServiceInstance copy = original.toBuilder().build();

        assertEquals(original.instanceId(), copy.instanceId());
        assertEquals(original.appName(), copy.appName());
        assertEquals("ZOWE_GROUP", copy.appGroupName());
        assertEquals(original.hostName(), copy.hostName());
        assertEquals(original.ipAddr(), copy.ipAddr());
        assertEquals(original.sid(), copy.sid());
        assertEquals(original.port(), copy.port());
        assertEquals(original.securePort(), copy.securePort());
        assertEquals(original.homePageUrl(), copy.homePageUrl());
        assertEquals(original.statusPageUrl(), copy.statusPageUrl());
        assertEquals(original.healthCheckUrl(), copy.healthCheckUrl());
        assertEquals(original.secureHealthCheckUrl(), copy.secureHealthCheckUrl());
        assertEquals(original.vipAddress(), copy.vipAddress());
        assertEquals(original.secureVipAddress(), copy.secureVipAddress());
        assertEquals(original.countryId(), copy.countryId());
        assertEquals(original.dataCenterInfo(), copy.dataCenterInfo());
        assertEquals(original.status(), copy.status());
        assertEquals(original.overriddenStatus(), copy.overriddenStatus());
        assertEquals(original.lease().durationSecs(), copy.lease().durationSecs());
        assertEquals(original.coordinatingDiscoveryServer(), copy.coordinatingDiscoveryServer());
        assertEquals(original.metadata(), copy.metadata());
        assertEquals(original.lastUpdatedTimestamp(), copy.lastUpdatedTimestamp());
        assertEquals(original.lastDirtyTimestamp(), copy.lastDirtyTimestamp());
        assertEquals(original.actionType(), copy.actionType());
        assertEquals(original.asgName(), copy.asgName());
    }

    @Test
    void effectiveStatusPrefersANonNullOverrideThatIsNotUnknown() {
        assertEquals(InstanceStatus.UP, minimal("a:1").effectiveStatus());
        assertEquals(InstanceStatus.DOWN, minimal("a:2").toBuilder().status(InstanceStatus.DOWN).build().effectiveStatus());
        assertEquals(InstanceStatus.UP, minimal("a:3").toBuilder()
            .status(InstanceStatus.DOWN).overriddenStatus(InstanceStatus.UP).build().effectiveStatus());
        assertEquals(InstanceStatus.OUT_OF_SERVICE, minimal("a:4").toBuilder()
            .status(InstanceStatus.UP).overriddenStatus(InstanceStatus.OUT_OF_SERVICE).build().effectiveStatus());
        assertEquals(InstanceStatus.DOWN, minimal("a:5").toBuilder()
            .status(InstanceStatus.DOWN).overriddenStatus(InstanceStatus.UNKNOWN).build().effectiveStatus());
        assertEquals(InstanceStatus.DOWN, minimal("a:6").toBuilder()
            .status(InstanceStatus.DOWN).overriddenStatus(null).build().effectiveStatus());
    }
}
