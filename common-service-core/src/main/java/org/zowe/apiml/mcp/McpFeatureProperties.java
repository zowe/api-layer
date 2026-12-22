/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.mcp;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Deployment-wide opt-in, independent of the per-service apiml.mcp.enabled marker. */
@ConfigurationProperties(McpFeatureProperties.PREFIX)
public record McpFeatureProperties(boolean enabled) {
    public static final String PREFIX = "apiml.features.mcp";
}
