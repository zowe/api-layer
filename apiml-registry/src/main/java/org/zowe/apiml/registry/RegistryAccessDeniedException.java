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
 * Thrown when the authenticated caller is not allowed to write the registration of the service it targeted.
 * <p>
 * The write is refused before the registry state is touched. The adapters map this to a 403 whose body names
 * the policy message, so a caller learns it was refused on ownership and nothing about the stored instances.
 */
public class RegistryAccessDeniedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String principal;
    private final String serviceId;

    public RegistryAccessDeniedException(String principal, String serviceId) {
        super("The caller is not mapped to service '" + serviceId + "' in the registry ownership policy");
        this.principal = principal;
        this.serviceId = serviceId;
    }

    /** The calling principal as shown to the caller, already stripped of control characters. */
    public String principal() {
        return principal;
    }

    /** The serviceId whose registration the caller tried to write, stripped of control characters. */
    public String serviceId() {
        return serviceId;
    }

}
