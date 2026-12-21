/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.integration.ha;

import io.restassured.RestAssured;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.util.TestWithStartedInstances;
import org.zowe.apiml.util.categories.HATest;
import org.zowe.apiml.util.config.RandomPorts;
import org.zowe.apiml.util.requests.ha.HADiscoveryRequests;
import org.zowe.apiml.util.service.VirtualService;

import java.net.URISyntaxException;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.zowe.apiml.util.SecurityUtils.getConfiguredSslConfig;

/**
 * Verifies that the Discovery service embedded in every API ML node is federated with its
 * peers: a service registered on one node is visible on every other node, and its deregistration is
 * replicated as well.
 * <p>
 * <p>
 * The virtual service used by the tests registers only at the first Discovery node (the configured
 * {@code discoveryServiceConfiguration.host}); the other nodes can learn about it only through the
 * Eureka peer replication.
 */
@HATest
class HaRegistrationTest implements TestWithStartedInstances {

    private static final int REPLICATION_TIMEOUT_SECONDS = 60;

    private static final String VISIBILITY_SERVICE_ID = "haregvisibility";
    private static final String DEREGISTRATION_SERVICE_ID = "haregderegistration";

    private final HADiscoveryRequests haDiscoveryRequests = new HADiscoveryRequests();

    @BeforeEach
    void setUp() {
        RestAssured.config = RestAssured.config().sslConfig(getConfiguredSslConfig());
    }

    @Test
    void givenInstanceRegisteredOnOneNode_thenItIsVisibleOnEveryDiscoveryNode() throws Exception {
        assumeTrue(haDiscoveryRequests.existing() > 1, "Test expected more than one API ML node");

        try (VirtualService service = startVirtualService(VISIBILITY_SERVICE_ID)) {
            await()
                .atMost(REPLICATION_TIMEOUT_SECONDS, SECONDS)
                .until(() -> registeredOnEveryNode(VISIBILITY_SERVICE_ID));
        }
    }

    @Test
    void givenInstanceUnregisteredOnOneNode_thenItDisappearsFromEveryDiscoveryNode() throws Exception {
        assumeTrue(haDiscoveryRequests.existing() > 1, "Test expected more than one API ML node");

        try (VirtualService service = startVirtualService(DEREGISTRATION_SERVICE_ID)) {
            await()
                .atMost(REPLICATION_TIMEOUT_SECONDS, SECONDS)
                .until(() -> registeredOnEveryNode(DEREGISTRATION_SERVICE_ID));

            service.unregister();

            await()
                .atMost(REPLICATION_TIMEOUT_SECONDS, SECONDS)
                .ignoreExceptions()
                .untilAsserted(() -> assertAbsentFromEveryRegistry(DEREGISTRATION_SERVICE_ID));
        }
    }

    private VirtualService startVirtualService(String serviceId) throws Exception {
        List<Integer> ports = RandomPorts.generateUniquePorts(1);
        VirtualService service = new VirtualService(serviceId, ports.get(0));
        String hostname = System.getProperty("test.hostname");
        if (hostname != null) {
            service.hostname(hostname);
        }
        service.start();
        return service;
    }

    private boolean registeredOnEveryNode(String serviceId) {
        return IntStream.range(0, haDiscoveryRequests.existing())
            .allMatch(node -> haDiscoveryRequests.up(node)
                && haDiscoveryRequests.getAmountOfRegisteredInstancesForService(node, serviceId.toUpperCase()) == 1);
    }

    private void assertAbsentFromEveryRegistry(String serviceId) throws URISyntaxException {
        for (var node : haDiscoveryRequests.discoveryServices) {
            List<Map<String, Object>> applications = node.getJsonEurekaApps().read("$.applications.application");
            for (var application : applications) {
                String name = (String) application.get("name");
                assertNotNull(name);
                assertFalse(serviceId.equalsIgnoreCase(name), serviceId + " is still registered");
            }
        }
    }
}
