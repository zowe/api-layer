/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.filters;

import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.gateway.mcp.McpProperties;
import org.zowe.apiml.gateway.mcp.McpUnauthorizedResponder;
import org.zowe.apiml.mcp.ConditionalOnMcpEnabled;

/**
 * Stop failed transformations before forwarding. Missing SAF mappings produce 403.
 * Authentication failures produce 401 with a Bearer challenge.
 */
@ConditionalOnMcpEnabled
@Service
public class McpAuthFailureFilterFactory extends AbstractGatewayFilterFactory<McpAuthFailureFilterFactory.Config> {

    public static final String MISSING_MAPPING = McpAuthFailureFilterFactory.class.getName() + ".missingMapping";

    private final McpProperties mcpProperties;

    public McpAuthFailureFilterFactory(McpProperties mcpProperties) {
        super(Config.class);
        this.mcpProperties = mcpProperties;
    }

    @Override
    public GatewayFilter apply(Config config) {
        return (exchange, chain) -> {
            // Only ZAAS can supply the OIDC fallback after the credential filter strips client values.
            if (Boolean.TRUE.equals(exchange.getAttribute(MISSING_MAPPING))
                || exchange.getRequest().getHeaders().getFirst(ApimlConstants.HEADER_OIDC_TOKEN) != null) {
                exchange.getResponse().setStatusCode(HttpStatus.FORBIDDEN);
                return exchange.getResponse().setComplete();
            }
            if (exchange.getResponse().getHeaders().getFirst(ApimlConstants.AUTH_FAIL_HEADER) != null) {
                return McpUnauthorizedResponder.writeUnauthorized(exchange, mcpProperties);
            }
            return chain.filter(exchange);
        };
    }

    public static class Config {
    }

}
