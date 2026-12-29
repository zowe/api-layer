/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.registry.policy;

import org.junit.jupiter.api.Test;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every branch of the Eureka status-resolution rule chain, including the cells of the status matrix the registry
 * tests above do not reach, and the routability helper the Gateway asks about.
 */
class StatusOverridePolicyTest {

    private final StatusOverridePolicy policy = new StatusOverridePolicy();

    private static ServiceInstance instance(InstanceStatus status) {
        return ServiceInstance.builder()
            .instanceId("id")
            .appName("APP")
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .status(status)
            .build();
    }

    @Test
    void nullClaimedStatusIsUnknown() {
        assertEquals(InstanceStatus.UNKNOWN,
            policy.resolve(instance(null), null, false, Map.of()));
        assertEquals(InstanceStatus.UNKNOWN,
            policy.resolve(instance(null), instance(InstanceStatus.UP), false,
                Map.of("id", InstanceStatus.OUT_OF_SERVICE)),
            "a missing claim is not harmful news and must be treated as UNKNOWN, not forced into an override");
    }

    @Test
    void badNewsIsBelievedEvenOverAnOperatorOverride() {
        Map<String, InstanceStatus> overrides = Map.of("id", InstanceStatus.OUT_OF_SERVICE);

        for (InstanceStatus claimed : new InstanceStatus[]{InstanceStatus.DOWN, InstanceStatus.STARTING,
            InstanceStatus.UNKNOWN}) {
            assertEquals(claimed, policy.resolve(instance(claimed), instance(InstanceStatus.UP), false, overrides));
            assertEquals(claimed, policy.resolve(instance(claimed), instance(InstanceStatus.OUT_OF_SERVICE), true,
                overrides));
        }
    }

    @Test
    void overrideWinsOverBothHealthyClaimsAndExistingStatus() {
        Map<String, InstanceStatus> overrides = Map.of("id", InstanceStatus.OUT_OF_SERVICE);

        assertEquals(InstanceStatus.OUT_OF_SERVICE,
            policy.resolve(instance(InstanceStatus.UP), null, false, overrides));
        assertEquals(InstanceStatus.OUT_OF_SERVICE,
            policy.resolve(instance(InstanceStatus.OUT_OF_SERVICE), instance(InstanceStatus.UP), false, overrides));
        assertEquals(InstanceStatus.UP,
            policy.resolve(instance(InstanceStatus.OUT_OF_SERVICE), null, true,
                Map.of("id", InstanceStatus.UP)),
            "setting an override to the same status it replaces is still an override");
        assertEquals(InstanceStatus.UP,
            policy.resolve(instance(InstanceStatus.UP), null, false,
                Map.of("other", InstanceStatus.OUT_OF_SERVICE)),
            "an override for another instance must not apply");
    }

    @Test
    void existingHealthyStatusBeatsAFreshHealthyClaim() {
        assertEquals(InstanceStatus.UP,
            policy.resolve(instance(InstanceStatus.OUT_OF_SERVICE), instance(InstanceStatus.UP), false, Map.of()));
        assertEquals(InstanceStatus.OUT_OF_SERVICE,
            policy.resolve(instance(InstanceStatus.UP), instance(InstanceStatus.OUT_OF_SERVICE), false, Map.of()));
        assertEquals(InstanceStatus.UP,
            policy.resolve(instance(InstanceStatus.UP), instance(InstanceStatus.UP), false, Map.of()));
        assertEquals(InstanceStatus.OUT_OF_SERVICE,
            policy.resolve(instance(InstanceStatus.OUT_OF_SERVICE), instance(InstanceStatus.OUT_OF_SERVICE), false,
                Map.of()));
    }

    @Test
    void existingUnhealthyStatusDoesNotBeatAFreshClaim() {
        assertEquals(InstanceStatus.UP,
            policy.resolve(instance(InstanceStatus.UP), instance(InstanceStatus.DOWN), false, Map.of()));
        assertEquals(InstanceStatus.OUT_OF_SERVICE,
            policy.resolve(instance(InstanceStatus.OUT_OF_SERVICE), instance(InstanceStatus.STARTING), false,
                Map.of()));
        assertEquals(InstanceStatus.OUT_OF_SERVICE,
            policy.resolve(instance(InstanceStatus.OUT_OF_SERVICE), instance(InstanceStatus.UNKNOWN), false,
                Map.of()));
    }

    @Test
    void replicatedRegistrationIgnoresTheLocallyHeldCopy() {
        assertEquals(InstanceStatus.UP,
            policy.resolve(instance(InstanceStatus.UP), instance(InstanceStatus.OUT_OF_SERVICE), true, Map.of()));
        assertEquals(InstanceStatus.OUT_OF_SERVICE,
            policy.resolve(instance(InstanceStatus.OUT_OF_SERVICE), instance(InstanceStatus.UP), true, Map.of()));
    }

    @Test
    void routableRequiresTheEffectiveStatusToBeUp() {
        assertFalse(policy.routable(null));

        assertTrue(policy.routable(instance(InstanceStatus.UP)));
        assertFalse(policy.routable(instance(InstanceStatus.DOWN)));
        assertFalse(policy.routable(instance(InstanceStatus.OUT_OF_SERVICE)));
        assertFalse(policy.routable(instance(InstanceStatus.STARTING)));

        assertFalse(policy.routable(instance(InstanceStatus.DOWN).toBuilder()
            .overriddenStatus(InstanceStatus.UP).build()),
            "an UP override must not mask a subsequent DOWN report");
        assertFalse(policy.routable(instance(InstanceStatus.UP).toBuilder()
            .overriddenStatus(InstanceStatus.OUT_OF_SERVICE).build()),
            "an operator override out of service makes an UP instance unroutable");
        assertTrue(policy.routable(instance(InstanceStatus.UP).toBuilder()
            .overriddenStatus(InstanceStatus.UNKNOWN).build()),
            "UNKNOWN is 'no override', so the reported status decides");
        assertTrue(policy.routable(instance(InstanceStatus.UP).toBuilder()
            .overriddenStatus(null).build()),
            "a null override is treated as no override, so the reported status decides");
    }
}
