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
import org.zowe.apiml.mcp.ConditionalOnMcpEnabled;

/**
 * Configuration shared by the MCP OAuth 2.0 Protected Resource Metadata (RFC 9728) endpoint
 * and the fail-closed authentication handling of MCP-enabled services.
 */
@ConditionalOnMcpEnabled
@Component
public class McpProperties {

    /**
     * Path prefix of the RFC 9728 Protected Resource Metadata endpoint.
     */
    public static final String PROTECTED_RESOURCE_METADATA_PATH = "/.well-known/oauth-protected-resource";

    private final String issuer;
    private final String externalUrl;

    public McpProperties(
        @Value("${apiml.security.oidc.issuer:}") String issuer,
        @Value("${apiml.service.externalUrl:}") String externalUrl
    ) {
        this.issuer = issuer;
        this.externalUrl = externalUrl;
    }

    /**
     * @return configured OIDC issuer acting as the authorization server
     */
    public String getIssuer() {
        return issuer;
    }

    /**
     * @return {@code true} when {@code apiml.security.oidc.issuer} is configured
     */
    public boolean isIssuerConfigured() {
        return StringUtils.isNotBlank(issuer);
    }

    /**
     * Builds the RFC 9728 resource identifier of a request to the given service.
     *
     * @param serviceId  ID of the service
     * @param restOfPath part of the request path after the service ID, may be empty
     * @return external URL under which the resource is exposed
     */
    public String getResourceUrl(String serviceId, String restOfPath) {
        return getResourceUrlForRequestPath("/" + serviceId + normalizePath(restOfPath));
    }

    public String getResourceUrlForRequestPath(String requestPath) {
        return normalizeBaseUrl() + normalizePath(requestPath);
    }

    /**
     * Builds the path of the Protected Resource Metadata endpoint for the given service and path.
     *
     * @param serviceId  ID of the service
     * @param restOfPath part of the path after the service ID, may be empty
     * @return path on the Gateway
     */
    public String getMetadataPath(String serviceId, String restOfPath) {
        return PROTECTED_RESOURCE_METADATA_PATH + "/" + serviceId + normalizePath(restOfPath);
    }

    /**
     * Builds the absolute Protected Resource Metadata URL for a request path on the Gateway.
     * The request path is expected to start with the service ID of the routed service
     * (the path-insertion form of RFC 9728 section 3.1).
     *
     * @param requestPath path of the request on the Gateway, starting with {@code /}
     * @return absolute URL of the Protected Resource Metadata
     */
    public String getMetadataUrlForRequestPath(String requestPath) {
        return normalizeBaseUrl() + PROTECTED_RESOURCE_METADATA_PATH + normalizePath(requestPath);
    }

    /**
     * @return external URL of the Gateway without a trailing slash, the base of every loopback
     *     call of the aggregated MCP endpoint
     */
    public String getBaseUrl() {
        return normalizeBaseUrl();
    }

    private String normalizeBaseUrl() {
        String baseUrl = StringUtils.defaultString(externalUrl).trim();
        while (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        return baseUrl;
    }

    private static String normalizePath(String path) {
        if (StringUtils.isBlank(path)) {
            return "";
        }
        return path.startsWith("/") ? path : "/" + path;
    }

}
