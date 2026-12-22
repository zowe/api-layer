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
 * Exception thrown when the API doc URL of a service is not an address the API Catalog may fetch from, because it
 * does not match the registered instance or its domain is not allowed.
 * <p>
 * It extends {@link ApiDocNotFoundException} so that existing handling of a missing API doc is unaffected; the
 * distinct type exists so that the cause can be reported to the user without parsing an exception message.
 */
public class ApiDocUrlNotRegisteredException extends ApiDocNotFoundException {

    private static final long serialVersionUID = 5680158080105867930L;

    public ApiDocUrlNotRegisteredException(String message) {
        super(message);
    }

    public ApiDocUrlNotRegisteredException(String message, Throwable cause) {
        super(message, cause);
    }

}
