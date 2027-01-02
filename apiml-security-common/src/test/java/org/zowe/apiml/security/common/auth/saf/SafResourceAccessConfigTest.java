/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.security.common.auth.saf;

import lombok.RequiredArgsConstructor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;
import org.zowe.apiml.security.common.config.AuthConfigurationProperties;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class SafResourceAccessConfigTest {

    private static final RestTemplate restTemplate = mock(RestTemplate.class);
    private static final AuthConfigurationProperties authConfigurationProperties = mock(AuthConfigurationProperties.class);

    private static final SafResourceAccessVerifying ENDPOINT_PROVIDER = mock(SafResourceAccessVerifying.class);
    private static final SafResourceAccessVerifying NATIVE_PROVIDER = mock(SafResourceAccessVerifying.class);

    private SafResourceAccessVerifying getSafResourceAccessConfig(
        String provider, boolean endpointEnabled,
        boolean endpointAvailable, boolean nativeAvailable
    ) {
        SafResourceAccessConfig output = new SafResourceAccessConfigMock(endpointAvailable, nativeAvailable);
        ReflectionTestUtils.setField(output, "provider", provider);
        ReflectionTestUtils.setField(output, "endpointEnabled", endpointEnabled);
        return output.safResourceAccessVerifying(restTemplate, authConfigurationProperties);
    }

    private static void assertDeniesEverything(SafResourceAccessVerifying safResourceAccessVerifying) {
        assertNotNull(safResourceAccessVerifying);
        assertNotSame(ENDPOINT_PROVIDER, safResourceAccessVerifying);
        assertNotSame(NATIVE_PROVIDER, safResourceAccessVerifying);
        assertFalse(safResourceAccessVerifying.hasSafResourceAccess(
            new UsernamePasswordAuthenticationToken("USER", null), "ZOWE", "APIML.SERVICES", "READ"));
    }

    @Test
    void givenNoProviderAndAvailableEnabledEndpoint_whenCreate_thenReturnEndpointProvider() {
        assertSame(ENDPOINT_PROVIDER, getSafResourceAccessConfig("", true, true, false));
        assertSame(ENDPOINT_PROVIDER, getSafResourceAccessConfig(null, true, true, false));
    }

    @Test
    void givenNoProviderAndAvailableDisableEndpoint_whenCreate_thenDenyEverything() {
        assertDeniesEverything(getSafResourceAccessConfig("", false, true, false));
        assertDeniesEverything(getSafResourceAccessConfig(null, false, true, false));
    }

    @Test
    void givenNoProviderAndAvailableDisableEndpointAndNative_whenCreate_thenReturnNativeProvider() {
        assertSame(NATIVE_PROVIDER, getSafResourceAccessConfig("", false, true, true));
        assertSame(NATIVE_PROVIDER, getSafResourceAccessConfig(null, false, true, true));
    }

    @Test
    void givenNoProviderAndAvailableNative_whenCreate_thenReturnNativeProvider() {
        assertSame(NATIVE_PROVIDER, getSafResourceAccessConfig("", true, false, true));
        assertSame(NATIVE_PROVIDER, getSafResourceAccessConfig(null, false, false, true));
    }

    @Test
    void givenNoProviderAndNoAvailableProvider_whenCreate_thenDenyEverything() {
        assertDeniesEverything(getSafResourceAccessConfig("", false, false, false));
        assertDeniesEverything(getSafResourceAccessConfig(null, false, false, false));
    }

    @Test
    void givenEndpointProvider_whenCreate_thenReturnEndpointProvider() {
        assertSame(ENDPOINT_PROVIDER, getSafResourceAccessConfig("endpoint", true, true, true));
    }

    @Test
    void givenNativeProvider_whenCreate_thenReturnNativeProvider() {
        assertSame(NATIVE_PROVIDER, getSafResourceAccessConfig("NATIVE", true, true, true));
    }

    @Test
    void givenNativeProviderThatIsNotAvailable_whenCreate_thenThrowIllegalStateException() {
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> getSafResourceAccessConfig("native", true, true, false));
        assertTrue(e.getMessage().contains("requires z/OS"));
    }

    @Test
    void givenEndpointProviderAndDisabledEndpoint_whenCreate_thenReturnEndpointProvider() {
        assertSame(ENDPOINT_PROVIDER, getSafResourceAccessConfig("endpoint", false, true, true));
    }

    @ParameterizedTest
    @ValueSource(strings = {"unknown", "dummy"})
    void givenUnknownProvider_whenCreate_thenThrowIllegalArgumentException(String provider) {
        assertThrows(IllegalArgumentException.class, () -> getSafResourceAccessConfig(provider, true, true, true));
    }

    @RequiredArgsConstructor
    public static class SafResourceAccessConfigMock extends SafResourceAccessConfig {

        private final boolean endpointAvailable;
        private final boolean nativeAvailable;

        @Override
        protected SafResourceAccessVerifying createEndpoint(RestTemplate restTemplate, AuthConfigurationProperties authConfigurationProperties) {
            if (!endpointAvailable) return null;
            return ENDPOINT_PROVIDER;
        }

        @Override
        protected SafResourceAccessVerifying createNative() throws ClassNotFoundException {
            if (!nativeAvailable) throw new ClassNotFoundException();
            return NATIVE_PROVIDER;
        }

    }

}
