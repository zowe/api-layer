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

import java.util.Collection;
import java.util.List;

/**
 * Thrown when a post-registration metadata update would set or change a security-relevant metadata key.
 * <p>
 * Only the key names are carried - never the supplied values, which a client could have chosen to contain
 * anything.
 */
public class RestrictedMetadataException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final List<String> keys;

    public RestrictedMetadataException(Collection<String> keys) {
        super("A metadata update may not set or change: " + String.join(", ", keys));
        this.keys = List.copyOf(keys);
    }

    public List<String> keys() {
        return keys;
    }

}
