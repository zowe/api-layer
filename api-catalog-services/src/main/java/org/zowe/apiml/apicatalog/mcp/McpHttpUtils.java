/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.mcp;

import org.springframework.http.HttpStatus;

/**
 * Short, log-safe descriptions of HTTP failures and transport exceptions. No response body,
 * header value or credential ever appears in the returned text.
 */
final class McpHttpUtils {

    private McpHttpUtils() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * @param status HTTP status code
     * @return status code and its standard reason phrase, for example {@code HTTP 502 Bad Gateway}
     */
    static String statusReason(int status) {
        HttpStatus resolved = HttpStatus.resolve(status);
        return (resolved == null) ? ("HTTP " + status) : ("HTTP " + status + " " + resolved.getReasonPhrase());
    }

    /**
     * @param throwable failure thrown by the HTTP client
     * @return simple class name of the root cause without its message
     */
    static String shortThrowable(Throwable throwable) {
        Throwable cause = throwable;
        while ((cause.getCause() != null) && (cause.getCause() != cause)) {
            cause = cause.getCause();
        }
        return cause.getClass().getSimpleName();
    }

}
