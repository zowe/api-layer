/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.zosmock;

/**
 * Failure of a mocked platform service. A successful call is represented by {@code null}, the same way
 * the z/OS Java security classes return {@code null} on success.
 *
 * @param errno  the z/OS UNIX errno
 * @param errno2 the reason code
 */
public record Outcome(Errno errno, int errno2) {

    static Outcome of(Errno errno) {
        return new Outcome(errno, 0);
    }

    static Outcome of(Errno errno, int errno2) {
        return new Outcome(errno, errno2);
    }

}
