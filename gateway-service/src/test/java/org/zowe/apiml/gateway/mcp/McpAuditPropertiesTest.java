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

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The configuration of the audit logging of the MCP tool call arguments (decision G3 of #5108):
 * the documented defaults, the list of redacted keys and the sanitized caps.
 */
class McpAuditPropertiesTest {

    @Test
    void givenNoConfiguration_whenDefaults_thenAuditIsOffWithTheDocumentedCaps() {
        McpAuditProperties properties = McpAuditProperties.defaults();

        assertFalse(properties.isEnabled());
        assertEquals(List.of("password", "passwd", "pwd", "secret", "token", "apikey", "authorization", "cookie",
            "credential", "credentials", "passphrase", "pin", "privatekey", "clientsecret"), properties.getRedactKeys());
        assertEquals(256, properties.getMaxValueLength());
        assertEquals(4096, properties.getMaxLength());
    }

    @Test
    void givenConfiguredRedactKeys_whenConstruct_thenKeysAreSplitAndTrimmed() {
        McpAuditProperties properties = new McpAuditProperties(true, " Secret , password ,, apikey ", 128, 2048);

        assertTrue(properties.isEnabled());
        assertEquals(List.of("Secret", "password", "apikey"), properties.getRedactKeys());
        assertEquals(128, properties.getMaxValueLength());
        assertEquals(2048, properties.getMaxLength());
    }

    @Test
    void givenBlankRedactKeys_whenConstruct_thenDefaultKeysAreUsed() {
        McpAuditProperties properties = new McpAuditProperties(true, "   ", 256, 4096);

        assertEquals(McpAuditProperties.DEFAULT_REDACT_KEYS, String.join(",", properties.getRedactKeys()));
    }

    @Test
    void givenNonPositiveCaps_whenConstruct_thenDefaultsAreUsed() {
        McpAuditProperties properties = new McpAuditProperties(true, McpAuditProperties.DEFAULT_REDACT_KEYS, 0, -1);

        assertEquals(256, properties.getMaxValueLength());
        assertEquals(4096, properties.getMaxLength());
    }

}
