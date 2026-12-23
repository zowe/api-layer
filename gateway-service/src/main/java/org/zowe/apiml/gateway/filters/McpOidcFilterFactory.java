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

import lombok.Getter;
import lombok.Setter;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.gateway.mcp.McpAgentIdentity;
import org.zowe.apiml.gateway.mcp.McpProperties;
import org.zowe.apiml.gateway.mcp.McpUnauthorizedResponder;

import java.util.regex.Pattern;
import org.zowe.apiml.mcp.ConditionalOnMcpEnabled;

/**
 * For services acting as their own OAuth resource server. The gateway checks Bearer syntax
 * only. The service must validate the access token, its audience and the requested permissions.
 */
@ConditionalOnMcpEnabled
@Service
public class McpOidcFilterFactory extends AbstractGatewayFilterFactory<McpOidcFilterFactory.Config> {

    private static final Pattern BEARER = Pattern.compile("(?i)Bearer +[a-z0-9._~+/-]+=*");
    private final McpProperties mcpProperties;

    public McpOidcFilterFactory(McpProperties mcpProperties) {
        super(Config.class);
        this.mcpProperties = mcpProperties;
    }

    @Override
    public GatewayFilter apply(Config config) {
        return (exchange, chain) -> {
            var authorization = exchange.getRequest().getHeaders().getOrEmpty(HttpHeaders.AUTHORIZATION);
            if (authorization.size() != 1 || !BEARER.matcher(authorization.get(0)).matches()) {
                McpUnauthorizedResponder.recordRequestPath(exchange, config.getServiceId());
                return McpUnauthorizedResponder.writeUnauthorized(exchange, mcpProperties);
            }

            var request = AbstractAuthSchemeFactory.removeClientCredentials(exchange).mutate().headers(headers -> {
                headers.remove(ApimlConstants.HEADER_OIDC_TOKEN);
                headers.remove(McpAgentIdentity.HEADER);
                headers.set(HttpHeaders.AUTHORIZATION, authorization.get(0));
            }).build();
            return chain.filter(exchange.mutate().request(request).build());
        };
    }

    @Getter
    @Setter
    public static class Config {
        private String serviceId;
    }

}
