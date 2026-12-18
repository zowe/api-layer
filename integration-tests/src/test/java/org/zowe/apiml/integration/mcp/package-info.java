/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

/**
 * Integration tests of the MCP support of the API Mediation Layer: the mock MCP server
 * ({@code mcpmock}, {@code config/*&#47;api-defs/mock-services.yml}) called through the Gateway,
 * the per-tool SAF authorization, the aggregated MCP endpoint, the pins admin endpoint and the
 * API Catalog discovery.
 */
package org.zowe.apiml.integration.mcp;
