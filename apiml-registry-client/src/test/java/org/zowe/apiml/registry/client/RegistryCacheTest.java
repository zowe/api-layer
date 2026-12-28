/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.registry.client;

import org.junit.jupiter.api.Test;
import org.zowe.apiml.registry.model.ActionType;
import org.zowe.apiml.registry.model.Application;
import org.zowe.apiml.registry.model.Applications;
import org.zowe.apiml.registry.model.DataCenterInfo;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.PortInfo;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The client-side registry view: initial state, replacement, delta folding (add, modify, delete, new application
 * and hash-code consistency branches) and the read helpers the Gateway uses.
 */
class RegistryCacheTest {

    private static ServiceInstance instance(String app, String id, InstanceStatus status, ActionType action) {
        return instance(app, id, status, InstanceStatus.UNKNOWN, action);
    }

    private static ServiceInstance instance(String app, String id, InstanceStatus status,
                                            InstanceStatus overridden, ActionType action) {
        return ServiceInstance.builder()
            .instanceId(id)
            .appName(app)
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(new PortInfo(10010, true))
            .status(status)
            .overriddenStatus(overridden)
            .actionType(action)
            .dataCenterInfo(DataCenterInfo.MY_OWN)
            .build();
    }

    private static Applications snapshot(List<Application> apps, long version) {
        return new Applications(apps, version, Applications.computeHashCode(apps));
    }

    @Test
    void newCacheStartsEmptyAtVersionZero() {
        RegistryCache cache = new RegistryCache();

        assertTrue(cache.applications().applications().isEmpty());
        assertEquals(0L, cache.applications().version());
        assertEquals("", cache.applications().appsHashCode());
        assertTrue(cache.serviceIds().isEmpty());
        assertEquals(0, cache.size());
        assertTrue(cache.upInstances("anything").isEmpty());
        assertTrue(cache.instances("anything").isEmpty());
    }

    @Test
    void replaceMakesTheViewVisibleThroughTheReadHelpers() {
        RegistryCache cache = new RegistryCache();
        List<Application> apps = List.of(
            new Application("APP1", List.of(
                instance("APP1", "a1", InstanceStatus.UP, ActionType.ADDED),
                instance("APP1", "a2", InstanceStatus.DOWN, ActionType.ADDED))),
            new Application("ApiCatalog", List.of(
                instance("ApiCatalog", "c1", InstanceStatus.UP, ActionType.ADDED))));
        Applications snapshot = snapshot(apps, 3L);
        cache.replace(snapshot);

        assertEquals(snapshot, cache.applications());
        assertEquals(List.of("app1", "apicatalog"), cache.serviceIds());
        assertEquals(3, cache.size());
        assertEquals(2, cache.instances("app1").size());
        assertTrue(cache.instances("missing").isEmpty());
        assertTrue(cache.application(null).isEmpty());
        assertTrue(cache.application("missing").isEmpty());
        Application app = cache.application("APP1").orElseThrow();
        assertEquals("APP1", app.name());
        assertEquals(2, app.instances().size());
        assertEquals(1, cache.upInstances("APP1").size());
    }

    @Test
    void upInstancesHonoursStatusOverrides() {
        RegistryCache cache = new RegistryCache();
        List<Application> apps = List.of(new Application("APP", List.of(
            instance("APP", "up", InstanceStatus.UP, InstanceStatus.UNKNOWN, ActionType.ADDED),
            instance("APP", "down", InstanceStatus.DOWN, InstanceStatus.UNKNOWN, ActionType.ADDED),
            instance("APP", "down-with-up-override", InstanceStatus.DOWN, InstanceStatus.UP, ActionType.ADDED),
            instance("APP", "up-out-of-service", InstanceStatus.UP, InstanceStatus.OUT_OF_SERVICE,
                ActionType.ADDED),
            instance("APP", "starting", InstanceStatus.STARTING, InstanceStatus.UNKNOWN, ActionType.ADDED)
        )));
        cache.replace(snapshot(apps, 1L));

        List<String> routable = cache.upInstances("APP").stream().map(ServiceInstance::instanceId).toList();
        assertEquals(List.of("up", "down-with-up-override"), routable);
    }

    @Test
    void serviceIdsAreLowerCasedAndDeduplicated() {
        RegistryCache cache = new RegistryCache();
        cache.replace(new Applications(List.of(
            new Application("ApiCatalog", List.of(instance("ApiCatalog", "c1", InstanceStatus.UP, ActionType.ADDED))),
            new Application("apicatalog", List.of(instance("apicatalog", "c2", InstanceStatus.UP, ActionType.ADDED)))
        ), 1L, "UP_2_"));

        assertEquals(List.of("apicatalog"), cache.serviceIds());
        assertEquals(2, cache.size());
        assertEquals(1, cache.instances("APICATALOG").size(), "lookup is case-insensitive");
    }

    @Test
    void applyDeltaAddsModifiesDeletesAndPrunesEmptyApplications() {
        RegistryCache cache = new RegistryCache();
        List<Application> base = List.of(
            new Application("APP1", List.of(
                instance("APP1", "a1", InstanceStatus.UP, ActionType.ADDED))),
            new Application("APP2", List.of(
                instance("APP2", "b1", InstanceStatus.UP, ActionType.ADDED))));
        cache.replace(snapshot(base, 2L));

        Application app1Delta = new Application("APP1", List.of(
            instance("APP1", "a1", InstanceStatus.DOWN, ActionType.MODIFIED),
            instance("APP1", "a2", InstanceStatus.UP, ActionType.ADDED)));
        Application app2Delta = new Application("APP2", List.of(
            instance("APP2", "b1", InstanceStatus.DOWN, ActionType.DELETED)));
        Application app3Delta = new Application("APP3", List.of(
            instance("APP3", "c1", InstanceStatus.UP, ActionType.ADDED)));

        List<Application> expectedMerged = List.of(
            new Application("APP1", List.of(
                instance("APP1", "a1", InstanceStatus.DOWN, ActionType.MODIFIED),
                instance("APP1", "a2", InstanceStatus.UP, ActionType.ADDED))),
            new Application("APP3", List.of(
                instance("APP3", "c1", InstanceStatus.UP, ActionType.ADDED))));
        Applications delta = new Applications(
            List.of(app1Delta, app2Delta, app3Delta), 7L, Applications.computeHashCode(expectedMerged));

        assertTrue(cache.applyDelta(delta));

        assertEquals(7L, cache.applications().version());
        assertEquals(List.of("APP1", "APP3"), cache.applications().applications().stream()
            .map(Application::name).toList(),
            "an application whose last instance was deleted disappears from the view");
        List<ServiceInstance> app1 = cache.instances("app1");
        assertEquals(2, app1.size());
        assertEquals(InstanceStatus.DOWN, app1.get(0).status());
        assertEquals("a2", app1.get(1).instanceId());
        assertEquals(1, cache.upInstances("app1").size());
        assertEquals(0, cache.upInstances("app2").size());
        assertEquals(1, cache.upInstances("app3").size());
        assertEquals(3, cache.size());
    }

    @Test
    void applyDeltaWithoutADeclaredHashIsAccepted() {
        RegistryCache nullHashCache = new RegistryCache();
        nullHashCache.replace(snapshot(List.of(
            new Application("APP", List.of(instance("APP", "a1", InstanceStatus.UP, ActionType.ADDED)))), 1L));
        Applications nullHashDelta = new Applications(List.of(
            new Application("APP", List.of(instance("APP", "a2", InstanceStatus.UP, ActionType.ADDED)))), 5L, null);

        assertTrue(nullHashCache.applyDelta(nullHashDelta),
            "a delta with no declared hash cannot disagree with the view and is applied");
        assertEquals(5L, nullHashCache.applications().version());
        assertNull(nullHashCache.applications().appsHashCode());
        assertEquals(2, nullHashCache.instances("APP").size(), "the existing instance is kept and the new one added");

        RegistryCache emptyHashCache = new RegistryCache();
        emptyHashCache.replace(snapshot(List.of(
            new Application("APP", List.of(instance("APP", "a1", InstanceStatus.UP, ActionType.ADDED)))), 1L));
        Applications emptyHashDelta = new Applications(List.of(
            new Application("APP", List.of(instance("APP", "a1", InstanceStatus.UP, ActionType.MODIFIED)))), 6L, "");

        assertTrue(emptyHashCache.applyDelta(emptyHashDelta));
        assertEquals("", emptyHashCache.applications().appsHashCode());
        assertEquals(6L, emptyHashCache.applications().version());
    }

    @Test
    void applyDeltaKeepsInstancesOfApplicationsNotInTheDelta() {
        RegistryCache cache = new RegistryCache();
        cache.replace(snapshot(List.of(
            new Application("KEEP", List.of(instance("KEEP", "k1", InstanceStatus.UP, ActionType.ADDED))),
            new Application("CHANGE", List.of(instance("CHANGE", "ch1", InstanceStatus.UP, ActionType.ADDED)))
        ), 1L));

        Applications delta = new Applications(List.of(
            new Application("CHANGE", List.of(
                instance("CHANGE", "ch2", InstanceStatus.UP, ActionType.ADDED)))), 2L, null);

        assertTrue(cache.applyDelta(delta));
        assertEquals(List.of("CHANGE", "KEEP"), cache.applications().applications().stream()
            .map(Application::name).toList());
        assertEquals(1, cache.instances("KEEP").size());
        assertEquals(2, cache.instances("CHANGE").size());
        assertFalse(cache.applications().applications().isEmpty());
    }
}
