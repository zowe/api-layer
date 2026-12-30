/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.config;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.zowe.apiml.product.instance.ServiceAddress;
import org.zowe.apiml.registry.RegistryView;
import org.zowe.apiml.registry.ServiceRegistry;
import org.zowe.apiml.registry.client.RegistryCache;
import org.zowe.apiml.registry.client.RegistryClient;

import java.net.URISyntaxException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RegistryConfigTest {

    @Nested
    class GatewayServiceAddress {

        @Nested
        class WithExternalUrl {

            @Test
            void whenExternalUrlIsDefined_thenTransformIt() throws URISyntaxException {
                ServiceAddress serviceAddress = new RegistryConfig().gatewayServiceAddress("https://host:123/path", false, false, false, null, 0);
                assertEquals("https", serviceAddress.getScheme());
                assertEquals("host:123", serviceAddress.getHostname());
            }

            @Test
            void whenClientAttlsIsEnabled_thenTheExternalUrlSchemeBecomesHttp() throws URISyntaxException {
                ServiceAddress serviceAddress = new RegistryConfig().gatewayServiceAddress("https://host:123/path", false, true, true, null, 0);
                assertEquals("http", serviceAddress.getScheme());
                assertEquals("host:123", serviceAddress.getHostname());
            }

        }

        @Nested
        class WithoutExternalUrl {

            @Test
            void whenClientAttls_thenTransformIt() throws URISyntaxException {
                ServiceAddress serviceAddress = new RegistryConfig().gatewayServiceAddress(null, true, true, false, "hostname", 10010);
                assertEquals("http", serviceAddress.getScheme());
                assertEquals("hostname:10010", serviceAddress.getHostname());
            }

            @Test
            void whenOnlyServerAttls_thenTransformIt() throws URISyntaxException {
                ServiceAddress serviceAddress = new RegistryConfig().gatewayServiceAddress(null, true, false, false, "hostname", 10010);
                assertEquals("https", serviceAddress.getScheme());
                assertEquals("hostname:10010", serviceAddress.getHostname());
            }

            @Test
            void whenSsl_thenTransformIt() throws URISyntaxException {
                ServiceAddress serviceAddress = new RegistryConfig().gatewayServiceAddress(null, false, false, true, "localhost", 10010);
                assertEquals("https", serviceAddress.getScheme());
                assertEquals("localhost:10010", serviceAddress.getHostname());
            }

            @Test
            void whenNoTtls_thenTransformIt() throws URISyntaxException {
                ServiceAddress serviceAddress = new RegistryConfig().gatewayServiceAddress(null, false, false, false, "localhost", 80);
                assertEquals("http", serviceAddress.getScheme());
                assertEquals("localhost:80", serviceAddress.getHostname());
            }

        }

    }

    @Nested
    class RegistryViewChoice {

        @Test
        @SuppressWarnings("unchecked")
        void whenTheRegistryRunsInThisJvm_thenTheRegistryItselfIsTheView() {
            ServiceRegistry local = mock(ServiceRegistry.class);
            ObjectProvider<ServiceRegistry> localRegistry = mock(ObjectProvider.class);
            when(localRegistry.getIfAvailable()).thenReturn(local);
            ObjectProvider<RegistryClient> client = mock(ObjectProvider.class);

            RegistryView view = new RegistryConfig().registryView(localRegistry, client);

            assertSame(local, view);
            verifyNoInteractions(client);
        }

        @Test
        @SuppressWarnings("unchecked")
        void whenStandalone_thenTheRegistryClientsCachedViewIsUsed() {
            RegistryCache cache = mock(RegistryCache.class);
            RegistryClient clientBean = mock(RegistryClient.class);
            when(clientBean.cache()).thenReturn(cache);
            ObjectProvider<ServiceRegistry> localRegistry = mock(ObjectProvider.class);
            when(localRegistry.getIfAvailable()).thenReturn(null);
            ObjectProvider<RegistryClient> client = mock(ObjectProvider.class);
            when(client.getObject()).thenReturn(clientBean);

            RegistryView view = new RegistryConfig().registryView(localRegistry, client);

            assertSame(cache, view);
            verify(client).getObject();
        }

    }

}
