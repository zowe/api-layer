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
import org.springframework.http.HttpCookie;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.SslInfo;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.gateway.x509.ForwardClientCertFilterFactory;
import org.zowe.apiml.security.SecurityUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Detects whether a request to the Gateway carries any credential accepted by the supported
 * authentication schemes. Used to fail closed for MCP-enabled services before an
 * authentication scheme is invoked or the request is forwarded.
 */
public final class McpRequestCredentials {

    private static final List<String> CREDENTIAL_COOKIES = List.of(
        SecurityUtils.COOKIE_AUTH_NAME,
        "jwtToken",
        "LtpaToken2",
        ApimlConstants.PAT_COOKIE_AUTH_NAME
    );

    private McpRequestCredentials() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * @param request incoming request
     * @return {@code true} when the request carries a credential (authorization or token header,
     *     credential cookie, client certificate or forwarded certificate)
     */
    public static boolean hasCredentials(ServerHttpRequest request) {
        HttpHeaders headers = request.getHeaders();
        if (StringUtils.isNotBlank(headers.getFirst(HttpHeaders.AUTHORIZATION))
            || StringUtils.isNotBlank(headers.getFirst(ApimlConstants.PAT_HEADER_NAME))
            || StringUtils.isNotBlank(headers.getFirst(ApimlConstants.SAF_TOKEN_HEADER))
            || StringUtils.isNotBlank(headers.getFirst(ForwardClientCertFilterFactory.CLIENT_CERT_HEADER))
            || StringUtils.isNotBlank(headers.getFirst("X-Certificate-Public"))) {
            return true;
        }

        SslInfo sslInfo = request.getSslInfo();
        if (sslInfo != null && sslInfo.getPeerCertificates() != null && sslInfo.getPeerCertificates().length > 0) {
            return true;
        }

        return !credentialCookies(request).isEmpty();
    }

    /**
     * Collects the cookies that carry a credential of a supported authentication scheme.
     *
     * @param request incoming request
     * @return credential cookies of the request in a deterministic order, never {@code null}
     */
    public static List<HttpCookie> credentialCookies(ServerHttpRequest request) {
        List<HttpCookie> credentials = new ArrayList<>();
        for (Map.Entry<String, List<HttpCookie>> cookies : request.getCookies().entrySet()) {
            for (HttpCookie cookie : cookies.getValue()) {
                if (isCredentialCookie(cookie.getName())) {
                    credentials.add(cookie);
                }
            }
        }
        credentials.sort(Comparator.comparing(HttpCookie::getName));
        return credentials;
    }

    private static boolean isCredentialCookie(String name) {
        return CREDENTIAL_COOKIES.stream().anyMatch(expected -> expected.equalsIgnoreCase(name))
            || StringUtils.startsWithIgnoreCase(name, SecurityUtils.COOKIE_AUTH_NAME + ".");
    }

}
