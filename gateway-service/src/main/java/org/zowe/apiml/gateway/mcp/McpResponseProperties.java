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
 * Configuration of the MCP response inspection of the Gateway.
 */
@Component
public class McpResponseProperties {

    /**
     * Largest response body (in bytes) of a {@code tools/list} response that the Gateway buffers
     * to record the tools. Larger responses are relayed unchanged without inspection.
     */
    public static final int DEFAULT_MAX_RESPONSE_BODY_SIZE = 10485760;

    private final int maxResponseBodySize;

    public McpResponseProperties(
        @Value("${apiml.mcp.maxResponseBodySize:10485760}") int maxResponseBodySize
    ) {
        this.maxResponseBodySize = (maxResponseBodySize > 0)
            ? maxResponseBodySize
            : DEFAULT_MAX_RESPONSE_BODY_SIZE;
    }

    /**
     * @return largest response body in bytes the Gateway buffers to inspect a {@code tools/list} response
     */
    public int getMaxResponseBodySize() {
        return maxResponseBodySize;
    }

}
