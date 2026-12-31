/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.discovery.registry;

import jakarta.annotation.Nullable;
import org.springframework.security.core.Authentication;
import org.zowe.apiml.registry.spi.RegistryCaller;

import java.security.cert.X509Certificate;

/**
 * Turns the authenticated request of the {@code /eureka} surface into the {@link RegistryCaller} the registry
 * authorises writes on.
 * <p>
 * A client-certificate caller carries its certificates as the authentication credentials (the gateway's X.509
 * authentication puts them there rather than in the principal), so the subject distinguished name is read from
 * the first certificate. Any other authenticated caller - the HTTP Basic user of the DISABLED certificate mode -
 * is identified by its authentication name.
 */
public final class RegistryCallers {

    private static final String ANONYMOUS = "anonymousUser";

    private RegistryCallers() {
    }

    public static RegistryCaller fromAuthentication(@Nullable Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return RegistryCaller.UNIDENTIFIED;
        }
        Object credentials = authentication.getCredentials();
        if (credentials instanceof X509Certificate[] certificates && certificates.length > 0) {
            X509Certificate certificate = certificates[0];
            return certificate == null
                ? RegistryCaller.UNIDENTIFIED
                : RegistryCaller.ofCertificate(certificate.getSubjectX500Principal().getName());
        }
        String name = authentication.getName();
        if (name == null || name.isBlank() || ANONYMOUS.equals(name)) {
            return RegistryCaller.UNIDENTIFIED;
        }
        return RegistryCaller.ofUser(name);
    }

}
