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

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Configuration of the per-target SAF authorization of MCP requests. Disabled by default;
 * when disabled the Gateway never calls the SAF provider for an MCP request.
 */
@Component
public class McpAuthorizationProperties {

    /**
     * Default of the authorization switch: disabled.
     */
    public static final boolean DEFAULT_ENABLED = false;

    private final boolean enabled;

    public McpAuthorizationProperties(
        @Value("${apiml.mcp.authorization.enabled:false}") boolean enabled
    ) {
        this.enabled = enabled;
    }

    /**
     * @return {@code true} when MCP targets are authorized against SAF before they are
     *     forwarded
     */
    public boolean isEnabled() {
        return enabled;
    }

}
