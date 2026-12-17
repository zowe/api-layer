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

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.HttpCookie;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.gateway.x509.ForwardClientCertFilterFactory;
import org.zowe.apiml.security.common.util.X509Util;

import java.security.cert.CertificateEncodingException;
import java.util.List;

/**
 * Collects the credential of a request to the aggregated MCP endpoint that is forwarded to the
 * Gateway's own route (loopback) when the Gateway calls a backend MCP server. Only the credential
 * headers and cookies of the supported authentication schemes are forwarded, never other headers
 * of the request; a client certificate is forwarded encoded in the {@code Client-Cert} header so
 * that the Gateway's loopback route authenticates the original client, exactly as it is
 * forwarded to a downstream service.
 */
@Slf4j
public final class McpAggregationCredentials {

    private McpAggregationCredentials() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * Collects the credential of an incoming request.
     *
     * @param request incoming request of the aggregated MCP endpoint
     * @return headers carrying only the credential of the request, never {@code null}
     */
    public static HttpHeaders forwardable(ServerHttpRequest request) {
        HttpHeaders forwarded = new HttpHeaders();
        copyHeader(request, forwarded, HttpHeaders.AUTHORIZATION);
        copyHeader(request, forwarded, ApimlConstants.PAT_HEADER_NAME);
        copyHeader(request, forwarded, ApimlConstants.SAF_TOKEN_HEADER);

        List<HttpCookie> cookies = McpRequestCredentials.credentialCookies(request);
        if (!cookies.isEmpty()) {
            StringBuilder cookieHeader = new StringBuilder();
            for (HttpCookie cookie : cookies) {
                if (cookieHeader.length() > 0) {
                    cookieHeader.append("; ");
                }
                cookieHeader.append(cookie.getName()).append('=').append(cookie.getValue());
            }
            forwarded.set(HttpHeaders.COOKIE, cookieHeader.toString());
        }

        String clientCert = clientCert(request);
        if (StringUtils.isNotBlank(clientCert)) {
            forwarded.set(ForwardClientCertFilterFactory.CLIENT_CERT_HEADER, clientCert);
        }
        return forwarded;
    }

    private static void copyHeader(ServerHttpRequest request, HttpHeaders forwarded, String name) {
        String value = request.getHeaders().getFirst(name);
        if (StringUtils.isNotBlank(value)) {
            forwarded.set(name, value);
        }
    }

    private static String clientCert(ServerHttpRequest request) {
        try {
            String encoded = X509Util.getEncodedClientCertificate(request.getSslInfo());
            if (StringUtils.isNotBlank(encoded)) {
                return encoded;
            }
        } catch (CertificateEncodingException e) {
            log.debug("Cannot encode the client certificate of the request: {}", e.getClass().getName());
        }
        return request.getHeaders().getFirst(ForwardClientCertFilterFactory.CLIENT_CERT_HEADER);
    }

}
