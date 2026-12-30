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
 * The authenticated caller of a registry write, as established by the web layer.
 * <p>
 * The registry itself knows nothing about certificates or HTTP sessions: the adapters extract who is calling and
 * hand the identity in with the write. There are exactly two shapes, matching the two ways the registry API
 * authenticates a client - a trusted client certificate (its subject distinguished name) and, when certificate
 * verification is disabled, HTTP Basic authentication (the user name). Only one of the two is set on a caller.
 *
 * @param certificateSubject subject distinguished name of the authenticated client certificate, or null
 * @param userName           name of the authenticated basic-auth user, or null
 */
public record RegistryCaller(String certificateSubject, String userName) {

    /** A write that did not arrive with an authenticated identity (internal callers, peer replication). */
    public static final RegistryCaller UNIDENTIFIED = new RegistryCaller(null, null);

    public static RegistryCaller ofCertificate(String subject) {
        return subject == null || subject.isBlank() ? UNIDENTIFIED : new RegistryCaller(subject, null);
    }

    public static RegistryCaller ofUser(String userName) {
        return userName == null || userName.isBlank() ? UNIDENTIFIED : new RegistryCaller(null, userName);
    }

    /**
     * The identity an ownership mapping is keyed on: the certificate subject when the caller authenticated with
     * one, otherwise the basic-auth user name. Null when the caller is not identified.
     */
    public String principal() {
        if (certificateSubject != null && !certificateSubject.isBlank()) {
            return certificateSubject;
        }
        if (userName != null && !userName.isBlank()) {
            return userName;
        }
        return null;
    }

    public boolean identified() {
        return principal() != null;
    }

}
