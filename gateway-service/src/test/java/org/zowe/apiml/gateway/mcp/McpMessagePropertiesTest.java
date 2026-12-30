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

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpMessagePropertiesTest {

    private static final Set<String> SPEC_2025_11_25_CLIENT_METHODS = Set.of(
        "initialize", "ping", "tools/list", "tools/call",
        "resources/list", "resources/read", "resources/templates/list",
        "resources/subscribe", "resources/unsubscribe",
        "prompts/list", "prompts/get",
        "completion/complete", "logging/setLevel",
        "tasks/get", "tasks/list", "tasks/result", "tasks/cancel",
        "notifications/initialized", "notifications/cancelled", "notifications/progress",
        "notifications/roots/list_changed", "notifications/tasks/status"
    );

    @Test
    void givenNoAllowedMethodsProperty_whenBuilt_thenSpecDefaultsAreAllowed() {
        McpMessageProperties properties =
            new McpMessageProperties(McpMessageProperties.DEFAULT_MAX_REQUEST_BODY_SIZE, "");

        assertEquals(22, McpMessageProperties.DEFAULT_ALLOWED_METHODS.size());
        assertEquals(SPEC_2025_11_25_CLIENT_METHODS, properties.getAllowedMethods());
        assertEquals(1048576, properties.getMaxRequestBodySize());
        assertTrue(properties.getAllowedMethods().containsAll(SPEC_2025_11_25_CLIENT_METHODS));
        for (String method : SPEC_2025_11_25_CLIENT_METHODS) {
            assertTrue(properties.isAllowed(method), method);
        }
    }

    @Test
    void givenServerOnlyMethods_whenBuilt_thenTheyAreNotAllowedByDefault() {
        McpMessageProperties properties = new McpMessageProperties(1048576, "");

        for (String serverMethod : Set.of(
            "sampling/createMessage", "roots/list", "elicitation/create",
            "notifications/message", "notifications/resources/updated",
            "notifications/tools/list_changed", "notifications/prompts/list_changed"
        )) {
            assertFalse(properties.isAllowed(serverMethod), serverMethod);
        }
    }

    @Test
    void givenCustomList_whenBuilt_thenOnlyListedMethodsAreAllowed() {
        McpMessageProperties properties = new McpMessageProperties(2048, " tools/list , ,tools/call ");

        Set<String> allowedMethods = properties.getAllowedMethods();
        assertEquals(Set.of("tools/list", "tools/call"), allowedMethods);
        assertEquals(2048, properties.getMaxRequestBodySize());
        assertTrue(properties.isAllowed("tools/list"));
        assertFalse(properties.isAllowed("initialize"));
        assertFalse(properties.isAllowed(null));
        assertThrows(UnsupportedOperationException.class, () -> allowedMethods.add("ping"));
    }

}
