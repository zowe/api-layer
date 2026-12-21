/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.exceptions;

/**
 * Exception thrown when a service answers the request for its API doc with a status other than 200.
 * <p>
 * It extends {@link ApiDocNotFoundException} so that existing handling of a missing API doc is unaffected; the
 * distinct type carries the status code so that it can be reported to the user without parsing an exception message.
 */
public class ApiDocErrorStatusException extends ApiDocNotFoundException {

    private static final long serialVersionUID = 1225932474545394375L;

    private final int status;

    public ApiDocErrorStatusException(String message, int status) {
        super(message);
        this.status = status;
    }

    public int getStatus() {
        return status;
    }

}
