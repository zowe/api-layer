/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.acceptance;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.zowe.apiml.apicatalog.config.ExternalGatewayAddress;
import org.zowe.apiml.apicatalog.swagger.api.AbstractApiDocService;
import org.zowe.apiml.product.gateway.GatewayClient;
import org.zowe.apiml.product.instance.ServiceAddress;
import org.zowe.apiml.product.routing.transform.TransformService;

import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * In the modulith, {@link GatewayClient} can hold the address of the Gateway instance (e.g. LPAR). The API Catalog
 * builds the URLs for the clients with the external URL (e.g. DVIPA) and does not change {@link GatewayClient}.
 */
@AcceptanceTest
@TestPropertySource(properties = "apiml.service.externalUrl=https://dvipa.example.com:7554")
class CatalogExternalGatewayAddressTest {

    private static final ServiceAddress INSTANCE_ADDRESS = ServiceAddress.builder()
        .scheme("https")
        .hostname("lpar1.example.com:7554")
        .build();

    @Autowired
    private GatewayClient gatewayClient;

    @Autowired
    private ExternalGatewayAddress externalGatewayAddress;

    @Autowired
    private Function<String, AbstractApiDocService<?, ?>> beanApiDocFactory;

    @Autowired
    private TransformService transformService;

    private ServiceAddress originalAddress;

    @BeforeEach
    void setInstanceAddress() {
        originalAddress = gatewayClient.getGatewayConfigProperties();
        gatewayClient.setGatewayConfigProperties(INSTANCE_ADDRESS);
    }

    @AfterEach
    void restoreAddress() {
        gatewayClient.setGatewayConfigProperties(originalAddress);
    }

    private static void assertExternalAddress(GatewayClient client) {
        ServiceAddress address = client.getGatewayConfigProperties();
        assertEquals("https", address.getScheme());
        assertEquals("dvipa.example.com:7554", address.getHostname());
    }

    @Test
    void givenInstanceAddressInGatewayClient_thenCatalogUsesExternalAddress() {
        ServiceAddress address = externalGatewayAddress.get();

        assertEquals("https", address.getScheme());
        assertEquals("dvipa.example.com:7554", address.getHostname());
    }

    @Test
    void givenInstanceAddressInGatewayClient_thenApiDocTransformationUsesExternalAddress() {
        AbstractApiDocService<?, ?> apiDocService = beanApiDocFactory.apply("{\"openapi\": \"3.0.0\"}");

        assertExternalAddress((GatewayClient) ReflectionTestUtils.getField(apiDocService, "gatewayClient"));
    }

    @Test
    void givenInstanceAddressInGatewayClient_thenHomePageTransformationUsesExternalAddress() {
        assertExternalAddress((GatewayClient) ReflectionTestUtils.getField(transformService, "gatewayClient"));
    }

    @Test
    void givenCatalog_thenGatewayClientIsNotChanged() {
        externalGatewayAddress.get();

        assertEquals(INSTANCE_ADDRESS, gatewayClient.getGatewayConfigProperties());
    }

}
