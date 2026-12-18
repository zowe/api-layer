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

import org.zowe.apiml.message.core.MessageService;

/**
 * Helpers of the tests of the components that depend on the embedded policy engine: the switch
 * {@code apiml.mcp.policy.enabled} is off unless a test turns the engine on.
 */
public final class McpPolicyTestSupport {

    private McpPolicyTestSupport() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * @param messageService message service of the Gateway
     * @return enforcement of the policy engine switched off
     */
    public static McpPolicyEnforcement disabled(MessageService messageService) {
        return new McpPolicyEnforcement(new McpPolicyEngine(McpPolicyProperties.defaults(), messageService),
            messageService, new McpAuditLog(McpAuditProperties.defaults()));
    }

}
