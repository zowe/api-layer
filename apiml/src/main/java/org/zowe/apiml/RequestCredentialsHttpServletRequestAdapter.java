/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpUpgradeHandler;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Delegate;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.zowe.apiml.gateway.filters.RequestCredentials;

import java.io.ByteArrayInputStream;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Enumeration;
import java.util.Optional;

import static org.zowe.apiml.security.common.filter.CategorizeCertsFilter.ATTR_NAME_CLIENT_AUTH_X509_CERTIFICATE;

/**
 * Exposes the credentials the Gateway extracted from a routed request as a servlet request, the
 * form the ZAAS authentication source services consume them in.
 */
@Slf4j
@RequiredArgsConstructor
class RequestCredentialsHttpServletRequestAdapter implements HttpServletRequest {

    private final RequestCredentials requestCredentials;

    @Delegate(excludes = Exclude.class)
    private HttpServletRequest request;

    public String getServiceId() {
        return requestCredentials.getServiceId();
    }

    @Override
    public Cookie[] getCookies() {
        return Optional.ofNullable(requestCredentials.getCookies())
            .orElse(Collections.emptyMap())
            .entrySet().stream()
            .map(entry -> {
                var cookie = new Cookie(entry.getKey(), entry.getValue());
                cookie.setSecure(true);
                cookie.setHttpOnly(true);
                return cookie;
            })
            .toArray(Cookie[]::new);
    }

    @Override
    public String getHeader(String name) {
        return Optional.ofNullable(requestCredentials.getHeaders())
            .map(h -> h.get(StringUtils.lowerCase(name)))
            .map(a -> a.length > 0 ? a[0] : null)
            .orElse(null);
    }

    @Override
    public Enumeration<String> getHeaders(String name) {
        return Collections.enumeration(
            Optional.ofNullable(requestCredentials.getHeaders())
                .map(h -> h.get(name))
                .map(Arrays::asList)
                .orElse(Collections.emptyList())
        );
    }

    @Override
    public Object getAttribute(String name) {
        if (ATTR_NAME_CLIENT_AUTH_X509_CERTIFICATE.equals(name)) {
            try {
                var certBase64 = requestCredentials.getX509Certificate();
                if (StringUtils.isBlank(certBase64)) return null;

                byte[] certBytes = Base64.getDecoder().decode(certBase64);
                CertificateFactory cf = CertificateFactory.getInstance("X.509");
                X509Certificate cert = (X509Certificate) cf.generateCertificate(new ByteArrayInputStream(certBytes));
                return new X509Certificate[]{cert};
            } catch (Exception e) {
                log.debug("Invalid certificate format in RequestCredentials", e);
                return null;
            }
        }
        return null;
    }

    @Override
    public String getRequestURI() {
        return requestCredentials.getRequestURI();
    }

    @Override
    public <T extends HttpUpgradeHandler> T upgrade(Class<T> handlerClass) {
        throw new UnsupportedOperationException();
    }

    interface Exclude {
        Enumeration<String> getHeaders(String name);
    }

}
