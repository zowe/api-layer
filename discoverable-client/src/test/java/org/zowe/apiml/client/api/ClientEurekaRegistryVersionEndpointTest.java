/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.client.api;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.zowe.apiml.eurekaservice.client.ApiMediationClient;
import org.zowe.apiml.registry.client.RegistryCache;
import org.zowe.apiml.registry.client.RegistryClient;
import org.zowe.apiml.registry.model.Applications;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

@ExtendWith(MockitoExtension.class)
class ClientEurekaRegistryVersionEndpointTest {

    @Mock
    private ApiMediationClient apiMediationClient;

    private ClientEurekaRegistryVersionEndpoint clientEurekaRegistryVersionEndpoint;

    @BeforeEach
    public void setup() {
        clientEurekaRegistryVersionEndpoint = new ClientEurekaRegistryVersionEndpoint(apiMediationClient);
    }

    @ParameterizedTest(name = "When the cached registry version is {0} (hash code {1}) then /eurekaversion is {2}")
    @MethodSource("provideVersionTestData")
    void getCorrectVersionOnEurekaEvent(Long version, String hashcode, Long expectedVersion) {
        stubCache(new Applications(List.of(), version, hashcode));

        assertEquals(ClientEurekaRegistryVersionEndpoint.VersionDto.builder().version(expectedVersion).build(),
            clientEurekaRegistryVersionEndpoint.status());
    }

    static Stream<Arguments> provideVersionTestData() {
        return Stream.of(
            Arguments.of(7L, "DOWN_12_UP_3_", 7L),
            Arguments.of(42L, "DOWN_14_", 42L),
            Arguments.of(24L, "UP_1_", 24L),
            Arguments.of(0L, "UP_3_", -1L),
            Arguments.of(null, "UP_3_", -1L));
    }

    @Test
    @DisplayName("The hash code does not affect the reported version")
    void hashCodeIsIgnored() {
        stubCache(new Applications(List.of(), 11L, "UP_3_"));
        long withUpHash = clientEurekaRegistryVersionEndpoint.status().getVersion();

        stubCache(new Applications(List.of(), 11L, ""));
        long withEmptyHash = clientEurekaRegistryVersionEndpoint.status().getVersion();

        assertEquals(11L, withUpHash);
        assertEquals(withUpHash, withEmptyHash);
    }

    @Test
    @DisplayName("No registry client reports -1")
    void noRegistryClientReportsNotReady() {
        Mockito.when(apiMediationClient.getRegistryClient()).thenReturn(null);

        assertEquals(ClientEurekaRegistryVersionEndpoint.VersionDto.builder().version(-1L).build(),
            clientEurekaRegistryVersionEndpoint.status());
    }

    @Test
    @DisplayName("A missing applications snapshot reports -1")
    void nullApplicationsReportsNotReady() {
        var registryClient = Mockito.mock(RegistryClient.class);
        var cache = Mockito.mock(RegistryCache.class);
        Mockito.doReturn(cache).when(registryClient).cache();
        Mockito.doReturn(null).when(cache).applications();
        Mockito.when(apiMediationClient.getRegistryClient()).thenReturn(registryClient);

        assertEquals(ClientEurekaRegistryVersionEndpoint.VersionDto.builder().version(-1L).build(),
            clientEurekaRegistryVersionEndpoint.status());
    }

    private void stubCache(Applications applications) {
        var registryClient = Mockito.mock(RegistryClient.class);
        var cache = Mockito.mock(RegistryCache.class);
        Mockito.doReturn(cache).when(registryClient).cache();
        Mockito.doReturn(applications).when(cache).applications();
        Mockito.when(apiMediationClient.getRegistryClient()).thenReturn(registryClient);
    }

}
