/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.search;

import java.util.List;

/**
 * A service that answers a search, and the operations of its API that answered it.
 *
 * @param serviceId  the service, as it is registered
 * @param title      the title the service registered, which is what the user sees
 * @param operations the operations that matched, empty where the service itself did
 */
public record SearchResult(String serviceId, String title, List<Operation> operations) {

    /**
     * An operation of an API that answered a search.
     *
     * @param path    the path, as the document declares it
     * @param method  the HTTP method
     * @param summary what the document says the operation does, taken from its summary or its description
     */
    public record Operation(String path, String method, String summary) {
    }
}
