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

/**
 * A client-facing write on the registry. Each corresponds to an {@code /eureka} endpoint a client can call:
 * registration, heartbeat, cancellation, the two status override endpoints and the metadata update.
 */
public enum RegistryOperation {
    REGISTER,
    RENEW,
    CANCEL,
    OVERRIDE_STATUS,
    CLEAR_STATUS_OVERRIDE,
    UPDATE_METADATA
}
