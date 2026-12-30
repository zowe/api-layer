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
 * Thrown when a write would grow the registry beyond a configured limit.
 * <p>
 * The limits ({@code apiml.registry.maxInstancesPerApp} and {@code apiml.registry.maxMetadataEntries}) exist so
 * that a single caller cannot grow the in-memory registry without bound: every instance and every metadata entry
 * stays in the heap for as long as the instance is registered or its change is in the delta window. The write is
 * refused before anything is stored, and the adapters answer 400 - the caller sent more than this registry holds,
 * retrying the same payload cannot succeed, and the message names the limit that stopped it.
 */
public class RegistryCapacityExceededException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public RegistryCapacityExceededException(String message) {
        super(message);
    }

    public RegistryCapacityExceededException(String message, Throwable cause) {
        super(message, cause);
    }

}
