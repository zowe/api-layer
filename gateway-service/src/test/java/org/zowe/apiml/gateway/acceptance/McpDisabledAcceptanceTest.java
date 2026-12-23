/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.acceptance;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.TestPropertySource;
import org.zowe.apiml.gateway.McpDisabledAssertions;
import org.zowe.apiml.gateway.acceptance.common.AcceptanceTestWithMockServices;
import org.zowe.apiml.gateway.acceptance.common.MicroservicesAcceptanceTest;

@MicroservicesAcceptanceTest
@TestPropertySource(properties = {"apiml.security.oidc.issuer=https://idp.example.com"})
class McpDisabledAcceptanceTest extends AcceptanceTestWithMockServices {

    @Test
    void discoveryAndMcpFiltersAreAbsent(@Autowired ApplicationContext context) {
        McpDisabledAssertions.assertMcpBeansAbsent(context);
    }

    @Test
    void markedServicesCannotFallBackToOrdinaryRouting() {
        McpDisabledAssertions.assertMarkedServicesRejected(basePath, this::mockService);
    }

    @Test
    void ordinaryBypassRetainsClientHeaders() {
        McpDisabledAssertions.assertOrdinaryBypass(basePath, mockService("ordinary"));
    }
}
