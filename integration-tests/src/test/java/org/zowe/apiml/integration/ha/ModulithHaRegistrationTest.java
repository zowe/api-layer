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

import java.util.List;
import java.util.stream.IntStream;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.zowe.apiml.util.SecurityUtils.getConfiguredSslConfig;

/**
 * Verifies that the Discovery service embedded in every API ML modulith node is federated with its
 * peers: a service registered on one node is visible on every other node, and its deregistration is
 * replicated as well.
 * <p>
 * In the multi-service deployment this replication was covered by EurekaReplicationTest. Every node of
 * the modulith runs its own Discovery service, so the same guarantee has to be verified for the
 * modulith.
 * <p>
 * The virtual service used by the tests registers only at the first Discovery node (the configured
 * {@code discoveryServiceConfiguration.host}); the other nodes can learn about it only through the
 * Eureka peer replication.
 */
@HATest
class ModulithHaRegistrationTest implements TestWithStartedInstances {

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
                .until(() -> notRegisteredOnAnyNode(DEREGISTRATION_SERVICE_ID));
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

    /**
     * The discovery helper reports zero instances when the node cannot be reached. Requiring the node to be
     * UP as well makes sure that "gone" means "reachable and absent" rather than "unreachable".
     */
    private boolean notRegisteredOnAnyNode(String serviceId) {
        return IntStream.range(0, haDiscoveryRequests.existing())
            .allMatch(node -> haDiscoveryRequests.up(node)
                && haDiscoveryRequests.getAmountOfRegisteredInstancesForService(node, serviceId.toUpperCase()) == 0);
    }
}
