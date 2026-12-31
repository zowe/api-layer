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

/**
 * Thrown when the caller of a peer-replication batch is not a configured registry peer and the ownership policy
 * is enforcing (R-2).
 * <p>
 * A replication batch applies registrations, cancellations and status overrides with the peer semantics - it
 * skips the per-service ownership check because a peer is trusted to relay changes for every service. That trust
 * is why the endpoint itself is restricted to configured peers in {@code enforce} mode: the batch is refused
 * before any item of it is applied, so the registry is unchanged.
 */
public class RegistryReplicationDeniedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String principal;

    public RegistryReplicationDeniedException(String principal) {
        super("The caller is not a configured registry peer and may not submit a replication batch");
        this.principal = principal;
    }

    /** The calling principal as shown to the caller, already stripped of control characters. */
    public String principal() {
        return principal;
    }

}
