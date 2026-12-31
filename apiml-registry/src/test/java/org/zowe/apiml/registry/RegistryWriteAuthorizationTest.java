/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.registry;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.ServiceInstance;
import org.zowe.apiml.registry.spi.RegistrationInterceptor;
import org.zowe.apiml.registry.spi.RegistryCaller;
import org.zowe.apiml.registry.spi.RegistryOperation;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * R-2 (A4): the registry calls the interceptors' {@code authorize} hook on every client write, with the caller
 * the web layer extracted, and only on client writes. A refusal is applied before anything changes, so a
 * refused write leaves the registry exactly as it was.
 */
class RegistryWriteAuthorizationTest {

    private static final long NOW = 1_700_000_000_000L;
    private static final String APP = "SERVICE";
    private static final String ID = "localhost:service:10010";
    private static final RegistryCaller CALLER = new RegistryCaller("CN=service,O=Zowe", null);

    private record Call(RegistryOperation operation, String appName, String instanceId, RegistryCaller caller) {
    }

    private final List<Call> calls = new ArrayList<>();
    private final List<RegistryCaller> replicationCalls = new ArrayList<>();
    private boolean refuse;
    private InMemoryServiceRegistry registry;

    @BeforeEach
    void setUp() {
        calls.clear();
        replicationCalls.clear();
        refuse = false;
        RegistrationInterceptor interceptor = new RegistrationInterceptor() {
            @Override
            public ServiceInstance intercept(ServiceInstance instance) {
                return instance;
            }

            @Override
            public void authorize(RegistryOperation operation, String appName, String instanceId,
                                  RegistryCaller caller) {
                calls.add(new Call(operation, appName, instanceId, caller));
                if (refuse) {
                    throw new RegistryAccessDeniedException(caller.principal(), appName.toLowerCase());
                }
            }

            @Override
            public void authorizeReplication(RegistryCaller caller) {
                replicationCalls.add(caller);
                if (refuse) {
                    throw new RegistryReplicationDeniedException(caller.principal());
                }
            }
        };
        registry = new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(interceptor), () -> NOW);
        registry.register(instance(), RegistrationKind.DYNAMIC, CALLER);
        calls.clear();
    }

    private static ServiceInstance instance() {
        return ServiceInstance.builder()
            .instanceId(ID)
            .appName(APP)
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(10010, true)
            .vipAddress("service")
            .status(InstanceStatus.UP)
            .lease(Lease.renewable(30, 90, NOW))
            .metadata(Map.of("apiml.service.title", "Service"))
            .build();
    }

    private ServiceInstance other() {
        return instance().toBuilder().instanceId("localhost:other:10011").appName("OTHER").build();
    }

    @Test
    @DisplayName("every client write runs the authorization hook with the caller and the targeted service")
    void clientWritesAreAuthorized() {
        registry.register(instance().toBuilder().hostName("localhost").build(), RegistrationKind.DYNAMIC, CALLER);
        registry.renew(APP, ID, false, CALLER);
        registry.overrideStatus(APP, ID, InstanceStatus.OUT_OF_SERVICE, null, false, CALLER);
        registry.clearStatusOverride(APP, ID, InstanceStatus.UP, false, CALLER);
        registry.updateMetadata(APP, ID, Map.of("apiml.service.title", "New"), CALLER);
        registry.cancel(APP, ID, false, CALLER);

        assertEquals(List.of(
            new Call(RegistryOperation.REGISTER, APP, ID, CALLER),
            new Call(RegistryOperation.RENEW, APP, ID, CALLER),
            new Call(RegistryOperation.OVERRIDE_STATUS, APP, ID, CALLER),
            new Call(RegistryOperation.CLEAR_STATUS_OVERRIDE, APP, ID, CALLER),
            new Call(RegistryOperation.UPDATE_METADATA, APP, ID, CALLER),
            new Call(RegistryOperation.CANCEL, APP, ID, CALLER)
        ), calls);
        assertEquals(List.of(), replicationCalls, "a client write is not a replication batch");
    }

    @Test
    @DisplayName("a replication batch is authorized once through the replication hook with the caller")
    void replicationBatchIsAuthorizedAsAWhole() {
        registry.authorizeReplication(CALLER);

        assertEquals(List.of(CALLER), replicationCalls);
        assertEquals(List.of(), calls, "a batch is not a per-service write");
    }

    @Test
    @DisplayName("a refused replication batch throws the replication denial and changes nothing")
    void refusedReplicationBatchChangesNothing() {
        refuse = true;
        long version = registry.version();

        RegistryReplicationDeniedException refused = assertThrows(RegistryReplicationDeniedException.class,
            () -> registry.authorizeReplication(CALLER));

        assertEquals(CALLER.certificateSubject(), refused.principal());
        assertEquals(List.of(CALLER), replicationCalls);
        assertEquals(version, registry.version());
    }

    @Test
    @DisplayName("a caller-less replication authorization is an unidentified caller, not a bypass")
    void callerLessReplicationAuthorizationIsUnidentified() {
        registry.authorizeReplication(null);

        assertEquals(List.of(RegistryCaller.UNIDENTIFIED), replicationCalls);
    }

    @Test
    @DisplayName("internal and peer writes are not passed through the ownership hook")
    void internalAndPeerWritesAreNotAuthorized() {
        registry.register(other(), RegistrationKind.STATIC);
        registry.register(other(), RegistrationKind.CORE);
        registry.register(other(), RegistrationKind.SELF);
        registry.register(other(), RegistrationKind.REPLICATED);
        registry.renew(APP, ID, true);
        registry.overrideStatus(APP, ID, InstanceStatus.OUT_OF_SERVICE, null, true);
        registry.clearStatusOverride(APP, ID, InstanceStatus.UP, true);
        registry.cancel(APP, ID, true);
        registry.removeOwned(APP, ID);

        assertEquals(List.of(), calls, "no client write was made");
        assertEquals(List.of(), replicationCalls, "no replication batch was authorized");
    }

    @Test
    @DisplayName("a refused client write leaves the registry untouched")
    void refusalDoesNotChangeTheRegistry() {
        refuse = true;
        long version = registry.version();
        ServiceInstance stored = registry.instance(APP, ID).orElseThrow();

        assertThrows(RegistryAccessDeniedException.class,
            () -> registry.register(other(), RegistrationKind.DYNAMIC, CALLER));
        assertThrows(RegistryAccessDeniedException.class, () -> registry.renew(APP, ID, false, CALLER));
        assertThrows(RegistryAccessDeniedException.class,
            () -> registry.overrideStatus(APP, ID, InstanceStatus.OUT_OF_SERVICE, null, false, CALLER));
        assertThrows(RegistryAccessDeniedException.class,
            () -> registry.clearStatusOverride(APP, ID, InstanceStatus.UP, false, CALLER));
        assertThrows(RegistryAccessDeniedException.class,
            () -> registry.updateMetadata(APP, ID, Map.of("apiml.service.title", "Evil"), CALLER));
        assertThrows(RegistryAccessDeniedException.class, () -> registry.cancel(APP, ID, false, CALLER));

        assertTrue(registry.instance("OTHER", "localhost:other:10011").isEmpty());
        ServiceInstance after = registry.instance(APP, ID).orElseThrow();
        assertEquals(stored, after);
        assertEquals(InstanceStatus.UP, after.status());
        assertEquals("Service", after.metadata().get("apiml.service.title"));
        assertEquals(version, registry.version(), "no change was recorded");
    }

    @Test
    @DisplayName("the caller-less overloads are a client write without an identity, not a bypass")
    void callerLessOverloadsAreAuthorizedAsUnidentified() {
        registry.updateMetadata(APP, ID, Map.of("apiml.service.title", "New"));

        assertFalse(calls.isEmpty());
        assertEquals(new Call(RegistryOperation.UPDATE_METADATA, APP, ID, RegistryCaller.UNIDENTIFIED), calls.get(0));
    }

}
