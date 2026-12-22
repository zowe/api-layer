/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.functional.gateway;

import io.restassured.RestAssured;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import org.apache.catalina.LifecycleException;
import org.json.JSONException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.zowe.apiml.util.TestWithStartedInstances;
import org.zowe.apiml.util.categories.GatewayTest;
import org.zowe.apiml.util.categories.TestsNotMeantForZowe;
import org.zowe.apiml.util.config.RandomPorts;
import org.zowe.apiml.util.service.VirtualService;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static io.restassured.RestAssured.given;
import static org.apache.http.HttpStatus.SC_NOT_FOUND;
import static org.apache.http.HttpStatus.SC_OK;
import static org.apache.http.HttpStatus.SC_SERVICE_UNAVAILABLE;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.in;
import static org.hamcrest.Matchers.is;
import static org.zowe.apiml.util.SecurityUtils.COOKIE_NAME;
import static org.zowe.apiml.util.SecurityUtils.gatewayToken;
import static org.zowe.apiml.util.SecurityUtils.getConfiguredSslConfig;

/**
 * Black-box routing tests for instance grouping (zowe/api-layer#4405).
 *
 * <p>Instances of one service register a group in their metadata ({@value #GROUP_METADATA}). A client selects the group
 * with the query parameter {@value #GROUP_PARAM}. The gateway must then route only to the instances of that group.
 * Requests without the parameter keep today's behaviour and are balanced across every instance.
 *
 * <p>Each instance is a {@link VirtualService}. Its {@code /application/instance} servlet answers
 * {@code "<METHOD> <instanceId>"}, which identifies the instance that served the request.
 *
 * <p>The metadata key and the query parameter are taken from the reference implementation (branch
 * {@code hermes/gh4405}, PR #4682). Until the feature lands, the group-selection scenarios fail and the controls pass.
 */
@TestsNotMeantForZowe
@GatewayTest
class InstanceGroupRoutingTest implements TestWithStartedInstances {

    static final String GROUP_METADATA = "apiml.instance.group";
    static final String GROUP_PARAM = "apiml-group";
    private static final String LB_TYPE_METADATA = "apiml.lb.type";

    private static final String DEPT_A = "dept-a";
    private static final String DEPT_B = "dept-b";

    private static final int TIMEOUT = 30;
    private static final int REQUESTS = 12;
    private static final String INSTANCE_PATH = "/application/instance";

    @BeforeAll
    static void setUpSsl() {
        RestAssured.config = RestAssured.config().sslConfig(getConfiguredSslConfig());
    }

    private static VirtualService virtualService(String serviceId, int port, String group) {
        var service = new VirtualService(serviceId, port);
        var hostname = System.getProperty("test.hostname");
        if (hostname != null) {
            service.hostname(hostname);
        }
        if (group != null) {
            service.addMetadata(GROUP_METADATA, group);
        }
        return service;
    }

    private static void closeQuietly(List<VirtualService> services) {
        for (VirtualService service : services) {
            try {
                service.close();
            } catch (Exception e) {
                // continue with the next one
            }
        }
    }

    private static String instanceUrl(VirtualService service) {
        return service.getGatewayUrls().get(0) + INSTANCE_PATH;
    }

    private static Response call(VirtualService service, String group, String instanceId, String jwt) {
        RequestSpecification request = given();
        if (group != null) {
            request = request.queryParam(GROUP_PARAM, group);
        }
        if (instanceId != null) {
            request = request.header("X-InstanceId", instanceId);
        }
        if (jwt != null) {
            request = request.cookie(COOKIE_NAME, jwt);
        }
        return request.when().get(instanceUrl(service)).andReturn();
    }

    /**
     * Sends {@link #REQUESTS} requests and returns the instance ID that served each of them (in order).
     */
    private static List<String> servedBy(VirtualService service, String group, String jwt) {
        List<String> served = new ArrayList<>();
        for (int i = 0; i < REQUESTS; i++) {
            Response response = call(service, group, null, jwt);
            assertThat("Unexpected status, body: " + response.asString(), response.getStatusCode(), is(SC_OK));
            served.add(instanceIdFromBody(response.asString()));
        }
        return served;
    }

    private static String instanceIdFromBody(String body) {
        int space = body.indexOf(' ');
        return space < 0 ? body : body.substring(space + 1).trim();
    }

    /**
     * Four instances of one service: two in {@code dept-a}, one in {@code dept-b}, one without a group. No sticky
     * session, so the gateway balances requests across the candidate instances.
     */
    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    class GivenInstancesInTwoGroupsAndOneUngrouped {

        private static final String SERVICE_ID = "testgroupservice1";

        private final List<VirtualService> services = new ArrayList<>();
        private VirtualService a1;
        private VirtualService a2;
        private VirtualService b1;
        private VirtualService ungrouped;

        @BeforeAll
        void startInstances() throws LifecycleException, IOException, JSONException {
            List<Integer> ports = RandomPorts.generateUniquePorts(4);
            a1 = virtualService(SERVICE_ID, ports.get(0), DEPT_A);
            a2 = virtualService(SERVICE_ID, ports.get(1), DEPT_A);
            b1 = virtualService(SERVICE_ID, ports.get(2), DEPT_B);
            ungrouped = virtualService(SERVICE_ID, ports.get(3), null);
            services.addAll(List.of(a1, a2, b1, ungrouped));

            for (VirtualService service : services) {
                service.start();
            }
            for (VirtualService service : services) {
                service.waitForGatewayRegistration(TIMEOUT);
            }
        }

        @AfterAll
        void stopInstances() {
            closeQuietly(services);
        }

        @Test
        void whenNoGroupParameter_thenRequestsAreBalancedAcrossAllInstances() {
            Set<String> served = new LinkedHashSet<>(servedBy(a1, null, null));

            assertThat("Without " + GROUP_PARAM + " every instance has to stay reachable, served by " + served,
                served, containsInAnyOrder(a1.getInstanceId(), a2.getInstanceId(), b1.getInstanceId(), ungrouped.getInstanceId()));
        }

        @Test
        void whenEmptyGroupParameter_thenTreatedAsNoGroup() {
            Set<String> served = new LinkedHashSet<>(servedBy(a1, "", null));

            assertThat("An empty " + GROUP_PARAM + " has to behave like no parameter, served by " + served,
                served, hasSize(4));
        }

        @Test
        void whenGroupA_thenOnlyGroupAInstancesServeAndBothAreUsed() {
            List<String> served = servedBy(a1, DEPT_A, null);

            assertThat("Requests for " + DEPT_A + " were served by " + served,
                served, everyItem(is(in(List.of(a1.getInstanceId(), a2.getInstanceId())))));
            assertThat("Load balancing inside the group has to use both " + DEPT_A + " instances, served by " + served,
                new LinkedHashSet<>(served), hasSize(2));
        }

        @Test
        void whenGroupB_thenOnlyGroupBInstanceServes() {
            List<String> served = servedBy(a1, DEPT_B, null);

            assertThat("Requests for " + DEPT_B + " were served by " + served,
                served, everyItem(is(b1.getInstanceId())));
        }

        @Test
        void whenUnknownGroup_thenServiceUnavailable() {
            Response response = call(a1, "no-such-group", null, null);

            assertThat("A group without instances must not fall back to other instances, body: " + response.asString(),
                response.getStatusCode(), is(SC_SERVICE_UNAVAILABLE));
        }

        @Test
        void whenGroupAndInstanceIdInsideGroup_thenThatInstanceServes() {
            Response response = call(a1, DEPT_A, a2.getInstanceId(), null);

            assertThat(response.getStatusCode(), is(SC_OK));
            assertThat(instanceIdFromBody(response.asString()), is(a2.getInstanceId()));
        }

        @Test
        void whenGroupAndInstanceIdOutsideGroup_thenNotFound() {
            Response response = call(a1, DEPT_A, b1.getInstanceId(), null);

            assertThat("X-InstanceId of a " + DEPT_B + " instance must not be reachable through " + DEPT_A
                    + ", body: " + response.asString(),
                response.getStatusCode(), is(SC_NOT_FOUND));
        }
    }

    /**
     * Sticky session (load balancing type {@code authentication}) combined with groups: one user keeps one instance per
     * group. Two instances in {@code dept-a}, one in {@code dept-b}.
     */
    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    class GivenStickySessionAndGroups {

        private static final String SERVICE_ID = "testgroupservice2";

        private final List<VirtualService> services = new ArrayList<>();
        private VirtualService a1;
        private VirtualService a2;
        private VirtualService b1;

        @BeforeAll
        void startInstances() throws LifecycleException, IOException, JSONException {
            List<Integer> ports = RandomPorts.generateUniquePorts(3);
            a1 = virtualService(SERVICE_ID, ports.get(0), DEPT_A);
            a2 = virtualService(SERVICE_ID, ports.get(1), DEPT_A);
            b1 = virtualService(SERVICE_ID, ports.get(2), DEPT_B);
            services.addAll(List.of(a1, a2, b1));

            for (VirtualService service : services) {
                service.addMetadata(LB_TYPE_METADATA, "authentication");
                service.start();
            }
            for (VirtualService service : services) {
                service.waitForGatewayRegistration(TIMEOUT);
            }
        }

        @AfterAll
        void stopInstances() {
            closeQuietly(services);
        }

        @Test
        void whenSameUserCallsBothGroups_thenEachGroupKeepsItsOwnStickyInstance() {
            String jwt = gatewayToken();

            List<String> servedA = servedBy(a1, DEPT_A, jwt);
            List<String> servedB = servedBy(a1, DEPT_B, jwt);

            assertThat("Sticky session within " + DEPT_A + " was not kept, served by " + servedA,
                new LinkedHashSet<>(servedA), hasSize(1));
            assertThat("Requests for " + DEPT_A + " were served by " + servedA,
                servedA, everyItem(is(in(List.of(a1.getInstanceId(), a2.getInstanceId())))));
            assertThat("Requests for " + DEPT_B + " must not reuse the " + DEPT_A + " sticky instance, served by " + servedB,
                servedB, everyItem(is(b1.getInstanceId())));
        }
    }

}
