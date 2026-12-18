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

/**
 * Failure of the MCP tool discovery. The message is a short reason safe to show in the Catalog API
 * response (HTTP status, JSON-RPC error code or a fixed description); it never carries a response
 * body, a token or a stack trace.
 */
public class McpDiscoveryException extends RuntimeException {

    public McpDiscoveryException(String reason) {
        super(reason);
    }

    public McpDiscoveryException(String reason, Throwable cause) {
        super(reason, cause);
    }

}
