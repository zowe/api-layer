/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.registry.spi;

import org.zowe.apiml.registry.model.ServiceInstance;

/**
 * A hook applied to every instance on its way into the registry.
 * <p>
 * This is the seam that APIML's registry customisations plug into. In the Eureka-based implementation they were
 * subclass overrides of {@code register}, which is why {@code ApimlInstanceRegistry} needed reflection into
 * Eureka's private state to work at all. As an interceptor chain, service-id prefix rewriting, metadata
 * translation, conformance warnings and the domain allow-list are all just ordinary implementations.
 */
public interface RegistrationInterceptor {

    /**
     * Inspect or transform an instance before it is stored.
     *
     * @param instance the incoming instance
     * @return the instance to store; return the argument unchanged to pass it through
     * @throws org.zowe.apiml.registry.RegistrationRejectedException to refuse the registration outright
     */
    ServiceInstance intercept(ServiceInstance instance);

    /**
     * Decide whether the authenticated caller may perform a client write on an instance of {@code appName}.
     * <p>
     * Called for client-facing writes only - a {@link org.zowe.apiml.registry.RegistrationKind#DYNAMIC}
     * registration, and the renew, cancel, status and metadata endpoints. Peer replication, the static-definition
     * reload and the node's own registrations carry no caller and are not subject to it.
     *
     * @param operation  which endpoint is being called
     * @param appName    the application name the write targets, as given in the path
     * @param instanceId the instance id the write targets (the incoming registration's id for a register)
     * @param caller     who is calling; never null
     * @throws RuntimeException to refuse the write - the registry applies nothing
     */
    default void authorize(RegistryOperation operation, String appName, String instanceId, RegistryCaller caller) {
        // No per-caller policy by default.
    }

    /**
     * Decide whether the authenticated caller may submit a peer-replication batch.
     * <p>
     * A replication batch is not a per-service client write: it applies registrations, cancellations and status
     * overrides for any service with the peer semantics and therefore bypasses {@link #authorize}. When the
     * ownership policy is enforcing, only a principal explicitly configured as a peer may submit one. Called
     * once per batch, before any item is applied.
     *
     * @param caller who is calling; never null
     * @throws RuntimeException to refuse the whole batch - the registry applies nothing
     */
    default void authorizeReplication(RegistryCaller caller) {
        // No per-caller policy by default.
    }

    /** Lower runs first. */
    default int order() {
        return 0;
    }

}
