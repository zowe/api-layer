/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.zowe.apiml.handler.FailedAuthenticationWebHandler;
import org.zowe.apiml.handler.LocalTokenProvider;
import org.zowe.apiml.security.common.verify.CertificateValidator;
import org.zowe.apiml.util.HttpUtils;
import org.zowe.apiml.zaas.security.config.CompoundAuthProvider;
import org.zowe.apiml.zaas.security.login.x509.X509AuthenticationProvider;
import org.zowe.apiml.zaas.security.query.TokenAuthenticationProvider;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * The registry basic authentication fallback of {@link WebSecurityConfig} authenticates only the explicitly
 * configured discovery credentials. There is no built-in default and an unset or empty value fails closed.
 */
class WebSecurityConfigDiscoveryAuthTest {

    private WebSecurityConfig config;

    @BeforeEach
    void setUp() {
        config = new WebSecurityConfig(
            mock(CompoundAuthProvider.class),
            mock(X509AuthenticationProvider.class),
            mock(LocalTokenProvider.class),
            Set.of(),
            mock(CertificateValidator.class),
            mock(FailedAuthenticationWebHandler.class),
            mock(TokenAuthenticationProvider.class),
            mock(HttpUtils.class)
        );
    }

    private boolean authenticate(String principal, String password) {
        return Boolean.TRUE.equals(
            ReflectionTestUtils.invokeMethod(config, "isValidAuthentication", principal, password));
    }

    @Test
    void givenNoConfiguredCredentials_whenAuthenticating_thenRefused() {
        assertFalse(authenticate("eureka", "password"), "no built-in eureka/password default may authenticate");
        assertFalse(authenticate("", ""));
    }

    @Test
    void givenConfiguredCredentials_whenAuthenticating_thenAccepted() {
        ReflectionTestUtils.setField(config, "discoveryUserid", "user");
        ReflectionTestUtils.setField(config, "discoveryPassword", "apiml-secret".toCharArray());

        assertTrue(authenticate("user", "apiml-secret"));
        assertFalse(authenticate("user", "wrong"));
        assertFalse(authenticate("other", "apiml-secret"));
    }

    @Test
    void givenAnEmptyPassword_whenAuthenticating_thenRefused() {
        ReflectionTestUtils.setField(config, "discoveryUserid", "user");
        ReflectionTestUtils.setField(config, "discoveryPassword", new char[0]);

        assertFalse(authenticate("user", ""), "an empty configured password must not authenticate");
    }

    @Test
    void givenABlankUserid_whenAuthenticating_thenRefused() {
        ReflectionTestUtils.setField(config, "discoveryUserid", " ");
        ReflectionTestUtils.setField(config, "discoveryPassword", "apiml-secret".toCharArray());

        assertFalse(authenticate(" ", "apiml-secret"));
    }

}
