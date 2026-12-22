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

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Configuration of the embedded policy engine of MCP requests (decision G5 of #5108): whether the
 * Gateway evaluates a policy ({@code apiml.mcp.policy.enabled}) and the path of the YAML policy
 * file read at startup ({@code apiml.mcp.policy.file}).
 * <p>
 * The policy is opt-in: with the switch off no policy file is read and no rule is evaluated.
 */
@Component
public class McpPolicyProperties {

    /**
     * Default of {@code apiml.mcp.policy.enabled}: the policy engine is off.
     */
    public static final boolean DEFAULT_ENABLED = false;

    private final boolean enabled;
    private final String file;

    public McpPolicyProperties(
        @Value("${apiml.mcp.policy.enabled:false}") boolean enabled,
        @Value("${apiml.mcp.policy.file:}") String file
    ) {
        this.enabled = enabled;
        this.file = StringUtils.trimToNull(file);
    }

    /**
     * @return configuration carrying every documented default
     */
    public static McpPolicyProperties defaults() {
        return new McpPolicyProperties(DEFAULT_ENABLED, null);
    }

    /**
     * @return {@code true} when the Gateway reads the policy file at startup and evaluates its
     *     rules for MCP requests
     */
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * @return path of the policy file, {@code null} when no file is configured
     */
    public String getFile() {
        return file;
    }

}
