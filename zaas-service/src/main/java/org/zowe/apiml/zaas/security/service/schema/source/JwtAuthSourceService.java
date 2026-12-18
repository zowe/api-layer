/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.zaas.security.service.schema.source;

import lombok.RequiredArgsConstructor;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.context.annotation.Scope;
import org.springframework.context.annotation.ScopedProxyMode;
import org.springframework.stereotype.Service;
import org.zowe.apiml.zaas.security.service.AuthenticationService;
import org.zowe.apiml.zaas.security.service.schema.source.AuthSource.Origin;
import org.zowe.apiml.security.common.token.QueryResponse;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import java.util.function.Function;

/**
 * Implementation of AuthSourceService which supports JWT token as authentication source.
 */
@Service
@Slf4j
@Scope(proxyMode = ScopedProxyMode.TARGET_CLASS)
@EnableAspectJAutoProxy(proxyTargetClass = true)
@RequiredArgsConstructor
public class JwtAuthSourceService extends TokenAuthSourceService {

    private final AuthenticationService authenticationService;

    @Override
    public Function<String, AuthSource> getMapper() {
        return JwtAuthSource::new;
    }

    @Override
    public Optional<String> getToken(HttpServletRequest request) {
        Optional<String> tokenOptional = authenticationService.getJwtTokenFromRequest(request);
        if (tokenOptional.isPresent()) {
            AuthSource.Origin origin = authenticationService.getTokenOrigin(tokenOptional.get());
            if (Origin.ZOSMF == origin || Origin.ZOWE == origin) {
                return tokenOptional;
            }
        }
        return Optional.empty();
    }

    /**
     * Validates authentication source (JWT token) using method of {@link AuthenticationService}
     *
     * @param authSource {@link AuthSource} object which hold original source of authentication (JWT token)
     * @return true if token is valid, false otherwise
     */
    public boolean isValid(AuthSource authSource) {
        if (authSource instanceof JwtAuthSource) {
            String jwtToken = ((JwtAuthSource) authSource).getRawSource();
            log.debug("Validating JWT token.");
            return jwtToken != null && authenticationService.validateJwtToken(jwtToken).isAuthenticated();
        }
        return false;
    }

    /**
     * Validates authentication source (JWT token) using method of {@link AuthenticationService}
     *
     * @param authSource {@link AuthSource} object which hold original source of authentication (JWT token)
     * @return authentication source in parsed form
     */
    public AuthSource.Parsed parse(AuthSource authSource) {
        if (authSource instanceof JwtAuthSource) {
            String jwtToken = ((JwtAuthSource) authSource).getRawSource();
            log.debug("Parsing JWT token.");
            QueryResponse queryResponse = jwtToken == null ? null : authenticationService.parseJwtToken(jwtToken).getQueryResponse();
            return queryResponse == null ? null : new ParsedTokenAuthSource(queryResponse.getUserId(), queryResponse.getCreation(), queryResponse.getExpiration(),
                Origin.valueByTokenSource(queryResponse.getSource()));
        }
        return null;
    }

    @Override
    public String getJWT(AuthSource authSource) {
        return ((JwtAuthSource) authSource).getRawSource();
    }

    /**
     * A Zowe JWT is passed through unchanged: an {@code act} claim it already carries is kept and
     * never nested, so an MCP server calling further APIs with its delegation token keeps the
     * original actor.
     */
    @Override
    public String getJWT(AuthSource authSource, String actorId) {
        return getJWT(authSource);
    }
}
