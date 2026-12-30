/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.discovery.registry.event;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.ServiceInstance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Spring event that makes a registration visible to the Gateway's route refresh and the Catalog's availability
 * tracking. Listeners that only care which service appeared ask {@link RegistryInstanceRegisteredEvent#getServiceId()}.
 */
class RegistryInstanceRegisteredEventTest {

    @Test
    @DisplayName("the service id is derived from the registered instance and the replicated flag is carried through")
    void exposesTheServiceAndTheReplicationFlag() {
        ServiceInstance instance = ServiceInstance.builder()
            .instanceId("localhost:gateway:10010")
            .appName("GATEWAY")
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(10010, true)
            .status(InstanceStatus.UP)
            .build();

        var event = new RegistryInstanceRegisteredEvent(this, instance, true);

        assertEquals("gateway", event.getServiceId());
        assertTrue(event.isReplication());
        assertEquals(this, event.getSource());
    }

    @Test
    @DisplayName("a null instance yields a null service id instead of a NullPointerException in listeners")
    void toleratesANullInstance() {
        var event = new RegistryInstanceRegisteredEvent(this, null, false);

        assertNull(event.getServiceId());
        assertFalse(event.isReplication());
    }

}
