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

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cloud.client.discovery.event.HeartbeatEvent;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.TestPropertySource;
import org.zowe.apiml.product.gateway.GatewayClient;
import org.zowe.apiml.product.gateway.GatewayInstanceInitializer;
import org.zowe.apiml.product.instance.ServiceAddress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * In the modulith, the Gateway runs in the same process, so its address comes only from the configuration
 * ({@code apiml.service.externalUrl}) and is not looked up in the Discovery Service.
 */
@AcceptanceTest
@TestPropertySource(properties = "apiml.service.externalUrl=https://dvipa.example.com:7554")
class GatewayClientAddressTest {

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private GatewayClient gatewayClient;

    /**
     * This test guards the {@code @ConditionalOnMissingBean(name = "modulithConfig")} conditions on the initializers.
     * The other tests would pass even if the initializers were registered again, because in the modulith the
     * Gateway's Eureka metadata also carries {@code apiml.service.externalUrl}.
     */
    @Test
    @SuppressWarnings("removal")
    void givenModulith_thenNoGatewayInstanceInitializerIsCreated() {
        assertTrue(applicationContext.getBeansOfType(GatewayInstanceInitializer.class).isEmpty());
    }

    /**
     * Verifies the resulting address only. It does not guard the conditions on the initializers by itself, see
     * {@link #givenModulith_thenNoGatewayInstanceInitializerIsCreated()}.
     */
    @Test
    void givenModulith_whenHeartbeat_thenGatewayClientKeepsExternalUrl() {
        applicationContext.publishEvent(new HeartbeatEvent(this, 1L));

        ServiceAddress address = gatewayClient.getGatewayConfigProperties();
        assertEquals("https", address.getScheme());
        assertEquals("dvipa.example.com:7554", address.getHostname());
    }

}
