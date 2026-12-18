/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.mcp;

import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpDiscoveryWebClientsTest {

    private static final String KEYSTORE = "../keystore/service/service.keystore.p12";
    private static final String TRUSTSTORE = "../keystore/service/service.truststore.p12";

    private static McpDiscoveryProperties properties(String keystore, String keyAlias) {
        return new McpDiscoveryProperties(
            true, McpDiscoveryProperties.DEFAULT_REFRESH_INTERVAL,
            keystore, "PKCS12", "password", keyAlias,
            TRUSTSTORE, "PKCS12", "password", true, false
        );
    }

    @Test
    void givenTechnicalUserCertificate_whenBuildClients_thenLoginClientPresentsItAndClientsAreReused() {
        McpDiscoveryWebClients clients = new McpDiscoveryWebClients(
            properties(KEYSTORE, "localhost"));

        WebClient loginClient = clients.loginClient();
        WebClient discoveryClient = clients.discoveryClient();

        assertNotNull(loginClient);
        assertNotNull(discoveryClient);
        assertSame(loginClient, clients.loginClient());
        assertSame(discoveryClient, clients.discoveryClient());
    }

    @Test
    void givenEnabledWithoutKeyAlias_whenBuildLoginClient_thenFails() {
        McpDiscoveryWebClients clients = new McpDiscoveryWebClients(
            properties(KEYSTORE, ""));

        IllegalStateException exception = assertThrows(IllegalStateException.class, clients::loginClient);

        assertTrue(exception.getMessage().contains("certificate.keyAlias"), exception.getMessage());
    }

    @Test
    void givenEnabledWithoutKeystore_whenBuildLoginClient_thenFails() {
        McpDiscoveryWebClients clients = new McpDiscoveryWebClients(
            properties("", "localhost"));

        IllegalStateException exception = assertThrows(IllegalStateException.class, clients::loginClient);

        assertTrue(exception.getMessage().contains("certificate.keystore"), exception.getMessage());
    }

}
