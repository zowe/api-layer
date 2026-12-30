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

import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.ServiceInstance;

/**
 * Something changed in the registry.
 * <p>
 * These mirror the Spring Cloud server events the existing code listens for - registration drives metadata
 * translation and defaults, and registry-available is what triggers static-definition loading - so the listeners
 * in discovery-service can be ported without changing their logic. Kept as plain types rather than Spring
 * {@code ApplicationEvent}s so the core stays framework-free; the Spring adapter republishes them.
 */
public sealed interface RegistryEvent {

    /** Whether the event was caused by a peer's replication rather than by a local client or operator. */
    default boolean fromPeer() {
        return false;
    }

    /** The registration kind describes ownership even when the change came from another node. */
    sealed interface InstanceEvent extends RegistryEvent {

        RegistrationKind kind();
    }

    record InstanceRegistered(ServiceInstance instance, RegistrationKind kind, boolean fromPeer)
        implements InstanceEvent {
    }

    record InstanceCancelled(String appName, String instanceId, boolean fromPeer, boolean expired, RegistrationKind kind)
        implements InstanceEvent {
    }

    record InstanceRenewed(String appName, String instanceId, boolean fromPeer, RegistrationKind kind)
        implements InstanceEvent {
    }

    record StatusChanged(String appName, String instanceId, InstanceStatus status,
                         boolean fromPeer, RegistrationKind kind)
        implements InstanceEvent {
    }

    /**
     * An operator status override was removed and the instance reverted to its own reported status.
     * <p>
     * Distinct from {@link StatusChanged} on purpose: a peer replicating a status change sends an override,
     * while a peer replicating a clear must remove the override it holds. Folding both into one event left the
     * "restored" status pinned as a permanent override on every peer, masking later genuine health reports.
     */
    record StatusOverrideCleared(String appName, String instanceId, InstanceStatus status,
                                 boolean fromPeer, RegistrationKind kind)
        implements InstanceEvent {
    }

    /** Metadata of a registered instance was updated. Peers need the full registration to apply it. */
    record MetadataChanged(String appName, String instanceId, boolean fromPeer, RegistrationKind kind)
        implements InstanceEvent {
    }

    /** Published once the registry is ready to serve and accept registrations. */
    record RegistryAvailable() implements RegistryEvent {
    }

}
