/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.mcp;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Configuration of the MCP delegation token (decision G4 of #5108): the actor claim is off by
 * default, so every minted token is unchanged unless the switch is on.
 */
class McpDelegationPropertiesTest {

    @Test
    void givenNoConfiguration_whenDefaults_thenActorClaimIsOff() {
        assertFalse(McpDelegationProperties.defaults().isActorClaim());
    }

    @Test
    void givenSwitchOn_whenConstruct_thenActorClaimIsOn() {
        assertTrue(new McpDelegationProperties(true).isActorClaim());
    }

    @Test
    void givenSwitchOff_whenConstruct_thenActorClaimIsOff() {
        assertFalse(new McpDelegationProperties(false).isActorClaim());
    }

}
