/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.mcp;

import java.time.Duration;

/**
 * Caps and timeouts of the MCP tool discovery of the API Catalog.
 */
public final class McpDiscoveryLimits {

    /**
     * Maximum number of {@code tools/list} pages fetched for one service.
     */
    public static final int MAX_PAGES = 20;

    /**
     * Maximum size of a response body read from the Gateway or an MCP server (10 MiB).
     */
    public static final int MAX_RESPONSE_BYTES = 10 * 1024 * 1024;

    /**
     * Timeout for establishing a connection to the Gateway.
     */
    public static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);

    /**
     * Timeout for reading a response of the Gateway or an MCP server.
     */
    public static final Duration READ_TIMEOUT = Duration.ofSeconds(30);

    private McpDiscoveryLimits() {
        throw new IllegalStateException("Utility class");
    }

}
