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

import java.util.Objects;

/**
 * Target of an MCP request that is authorized against SAF: the kind of the target and its raw
 * name as the request carried it (a tool name, a resource URI or a prompt name).
 * <p>
 * The name is {@code null} when the request of an authorized method carries no usable name; the
 * authorizer denies such a request (fail closed).
 *
 * @param kind kind of the target (tool, resource or prompt)
 * @param name tool name, resource URI or prompt name, {@code null} when the request has none
 */
public record McpTarget(McpSafProfile.Kind kind, String name) {

    public McpTarget {
        Objects.requireNonNull(kind, "kind");
    }

}
