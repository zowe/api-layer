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
import org.zowe.apiml.gateway.mcp.McpSafProfile.Kind;
import org.zowe.apiml.security.common.auth.saf.SafResourceAccessDummy;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises the authorizer against the dummy SAF provider loaded from the test
 * {@code mock-saf.yml}.
 */
class McpAuthorizerDummyProviderTest {

    private final McpAuthorizer authorizer;

    McpAuthorizerDummyProviderTest() throws Exception {
        authorizer = new McpAuthorizer(new SafResourceAccessDummy(), "ZOWE", "APIML.");
    }

    @Test
    void givenUserListedForTool_whenAuthorized_thenAllowed() {
        assertTrue(authorizer.isAllowed("mcpservice", Kind.TOOL, "weather", "USER1"));
    }

    @Test
    void givenUserListedForSecondTool_whenAuthorized_thenAllowed() {
        assertTrue(authorizer.isAllowed("mcpservice", Kind.TOOL, "reports", "USER2"));
    }

    @Test
    void givenUserNotListedForTool_whenAuthorized_thenDenied() {
        assertFalse(authorizer.isAllowed("mcpservice", Kind.TOOL, "weather", "USER2"));
    }

    @Test
    void givenUnknownTool_whenAuthorized_thenDenied() {
        assertFalse(authorizer.isAllowed("mcpservice", Kind.TOOL, "unknown", "USER1"));
    }

    @Test
    void givenUnknownService_whenAuthorized_thenDenied() {
        assertFalse(authorizer.isAllowed("otherservice", Kind.TOOL, "weather", "USER1"));
    }

    @Test
    void givenReservedKindSegmentAsToolName_whenAuthorized_thenNotSpecialCased() {
        assertFalse(authorizer.isAllowed("mcpservice", Kind.TOOL, "resource", "USER1"));
    }

}
