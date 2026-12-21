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

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * RFC 9728 OAuth 2.0 Protected Resource Metadata of an MCP-enabled service.
 */
public record ProtectedResourceMetadata(
    @JsonProperty("resource") String resource,
    @JsonProperty("authorization_servers") List<String> authorizationServers,
    @JsonProperty("bearer_methods_supported") List<String> bearerMethodsSupported,
    @JsonProperty("resource_name") String resourceName
) {
}
