/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.config;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.zowe.apiml.product.gateway.GatewayClient;
import org.zowe.apiml.product.gateway.GatewayNotAvailableException;
import org.zowe.apiml.product.instance.ServiceAddress;

import static org.junit.jupiter.api.Assertions.*;

class ExternalGatewayAddressTest {

    private static final ServiceAddress INSTANCE_ADDRESS = ServiceAddress.builder()
        .scheme("https")
        .hostname("lpar1.example.com:7554")
        .build();

    private final GatewayClient gatewayClient = new GatewayClient(INSTANCE_ADDRESS);

    @Nested
    class GivenExternalUrl {

        private final ExternalGatewayAddress underTest = new ExternalGatewayAddress(gatewayClient, "https://dvipa.example.com:443");

        @Test
        void thenHostAndPortAreFromExternalUrl() {
            ServiceAddress address = underTest.get();

            assertEquals("https", address.getScheme());
            assertEquals("dvipa.example.com:443", address.getHostname());
        }

        @Test
        void thenSchemeIsFromGatewayClient() {
            // with AT-TLS client enabled the scheme of GatewayClient is http
            gatewayClient.setGatewayConfigProperties(ServiceAddress.builder().scheme("http").hostname("lpar1.example.com:7554").build());

            ServiceAddress address = underTest.get();

            assertEquals("http", address.getScheme());
            assertEquals("dvipa.example.com:443", address.getHostname());
        }

        @Test
        void thenGatewayClientIsNotChanged() {
            underTest.get();

            assertSame(INSTANCE_ADDRESS, gatewayClient.getGatewayConfigProperties());
        }

        @Test
        void whenGatewayIsNotAvailable_thenThrowException() {
            gatewayClient.setGatewayConfigProperties(null);

            assertThrows(GatewayNotAvailableException.class, underTest::get);
        }

        @Test
        void whenExternalUrlHasNoPort_thenHostnameHasNoPort() {
            ServiceAddress address = new ExternalGatewayAddress(gatewayClient, "https://dvipa.example.com").get();

            assertEquals("dvipa.example.com", address.getHostname());
        }

    }

    @Nested
    class GivenNoValidExternalUrl {

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {" ", "invalidUrl", "https://bad host:443"})
        void thenGatewayClientAddressIsUsed(String externalUrl) {
            ServiceAddress address = new ExternalGatewayAddress(gatewayClient, externalUrl).get();

            assertSame(INSTANCE_ADDRESS, address);
        }

    }

    @Nested
    class GatewayClientForClients {

        private final ExternalGatewayAddress underTest = new ExternalGatewayAddress(gatewayClient, "https://dvipa.example.com:443");

        @Test
        void thenReturnsTheExternalAddress() {
            ServiceAddress address = underTest.getGatewayClientForClients().getGatewayConfigProperties();

            assertEquals("https", address.getScheme());
            assertEquals("dvipa.example.com:443", address.getHostname());
        }

        @Test
        void thenIsInitializedFollowsGatewayClient() {
            assertTrue(underTest.getGatewayClientForClients().isInitialized());

            gatewayClient.setGatewayConfigProperties(null);

            assertFalse(underTest.getGatewayClientForClients().isInitialized());
        }

    }

}
