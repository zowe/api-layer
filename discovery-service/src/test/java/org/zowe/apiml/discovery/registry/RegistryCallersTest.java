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

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.zowe.apiml.registry.spi.RegistryCaller;

import java.security.cert.X509Certificate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * R-2: how the authenticated request of the registry API becomes the caller identity the ownership policy uses.
 */
class RegistryCallersTest {

    @Test
    @DisplayName("a client-certificate caller is identified by the certificate subject")
    void certificateSubjectIsThePrincipal() {
        X509Certificate certificate = mock(X509Certificate.class);
        when(certificate.getSubjectX500Principal())
            .thenReturn(new javax.security.auth.x500.X500Principal("CN=gateway,OU=api,O=Zowe"));
        Authentication authentication = new UsernamePasswordAuthenticationToken(
            "ignored-when-a-certificate-is-present", new X509Certificate[] {certificate}, java.util.List.of());

        RegistryCaller caller = RegistryCallers.fromAuthentication(authentication);

        assertEquals("CN=gateway,OU=api,O=Zowe", caller.principal());
        assertNull(caller.userName());
    }

    @Test
    @DisplayName("a basic-auth caller is identified by its user name (DISABLED certificate mode)")
    void basicAuthUserIsThePrincipal() {
        Authentication authentication = new UsernamePasswordAuthenticationToken(
            "discoveryuser", "secret", java.util.List.of());

        RegistryCaller caller = RegistryCallers.fromAuthentication(authentication);

        assertEquals("discoveryuser", caller.principal());
        assertNull(caller.certificateSubject());
    }

    @Test
    @DisplayName("a missing, anonymous or unauthenticated caller is unidentified")
    void unidentifiedCallers() {
        assertEquals(RegistryCaller.UNIDENTIFIED, RegistryCallers.fromAuthentication(null));
        assertEquals(RegistryCaller.UNIDENTIFIED, RegistryCallers.fromAuthentication(
            new UsernamePasswordAuthenticationToken("anonymousUser", "x", java.util.List.of())));
        assertEquals(RegistryCaller.UNIDENTIFIED, RegistryCallers.fromAuthentication(
            new UsernamePasswordAuthenticationToken("user", "password")));
        assertEquals(RegistryCaller.UNIDENTIFIED, RegistryCallers.fromAuthentication(
            new UsernamePasswordAuthenticationToken("", new X509Certificate[0], java.util.List.of())));
    }

}
