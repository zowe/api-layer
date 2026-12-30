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

import static org.junit.jupiter.api.Assertions.assertEquals;

class McpResponsePropertiesTest {

    @Test
    void givenDefaultSize_whenBuilt_thenTenMegabytesAreUsed() {
        McpResponseProperties properties =
            new McpResponseProperties(McpResponseProperties.DEFAULT_MAX_RESPONSE_BODY_SIZE);

        assertEquals(10485760, properties.getMaxResponseBodySize());
    }

    @Test
    void givenPositiveSize_whenBuilt_thenItIsUsed() {
        assertEquals(2048, new McpResponseProperties(2048).getMaxResponseBodySize());
    }

    @Test
    void givenNonPositiveSize_whenBuilt_thenDefaultIsUsed() {
        assertEquals(McpResponseProperties.DEFAULT_MAX_RESPONSE_BODY_SIZE,
            new McpResponseProperties(0).getMaxResponseBodySize());
        assertEquals(McpResponseProperties.DEFAULT_MAX_RESPONSE_BODY_SIZE,
            new McpResponseProperties(-1).getMaxResponseBodySize());
    }

}
