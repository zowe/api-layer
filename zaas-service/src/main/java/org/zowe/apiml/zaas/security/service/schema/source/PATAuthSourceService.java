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

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.zowe.apiml.security.common.token.AccessTokenProvider;
import org.zowe.apiml.security.common.token.QueryResponse;
import org.zowe.apiml.zaas.security.service.AuthenticationService;
import org.zowe.apiml.zaas.security.service.TokenCreationService;

import java.util.Optional;
import java.util.function.Function;

@RequiredArgsConstructor
@Slf4j
@Service
public class PATAuthSourceService extends TokenAuthSourceService {

    public static final String SERVICE_ID_HEADER = "X-Service-Id";

    private final AuthenticationService authenticationService;
    private final AccessTokenProvider tokenProvider;
    private final TokenCreationService tokenService;

    @Override
    public Function<String, AuthSource> getMapper() {
        return PATAuthSource::new;
    }

    @Override
    public Optional<AuthSource> getAuthSourceFromRequest(HttpServletRequest request) {
        Optional<AuthSource> authSource = super.getAuthSourceFromRequest(request);

        if (authSource.isPresent()) {
            PATAuthSource patAuthSource = (PATAuthSource) authSource.get();
            String defaultServiceId = request.getHeader(SERVICE_ID_HEADER);
            patAuthSource.setDefaultServiceId(defaultServiceId);
        }

        return authSource;
    }

    @Override
    public Optional<String> getToken(HttpServletRequest request) {
        Optional<String> tokenOptional = authenticationService.getJwtTokenFromRequest(request);
        if (!tokenOptional.isPresent()) {
            // try to get token also from PAT specific cookie or header
            tokenOptional = authenticationService.getPATFromRequest(request);
        }
        if (tokenOptional.isPresent()) {
            AuthSource.Origin origin = authenticationService.getTokenOrigin(tokenOptional.get());
            if (AuthSource.Origin.ZOWE_PAT == origin) {
                return tokenOptional;
            }
        }
        return Optional.empty();
    }

    @Override
    public boolean isValid(AuthSource authSource) {
        try {
            String token = (String) authSource.getRawSource();
            String serviceId = ((PATAuthSource) authSource).getDefaultServiceId();
            boolean validForScopes = tokenProvider.isValidForScopes(token, serviceId);
            log.debug( "PAT is {} for scope: {} ", validForScopes ? "valid" : "not valid", serviceId);
            if (!validForScopes) return false;
            boolean invalidate = tokenProvider.isInvalidated(token);
            log.debug("PAT was {}}", invalidate ? "invalidated" : "not invalidated");
            return !invalidate;
        } catch (Exception e) {
            log.error( "PAT is not valid due to the exception: {}", e.getMessage());
            if (log.isDebugEnabled()) {
                log.debug("PAT is not valid due to the exception:", e);
            }
            return false;
        }
    }

    @Override
    public AuthSource.Parsed parse(AuthSource authSource) {
        if (authSource instanceof PATAuthSource) {
            String jwt = (String) authSource.getRawSource();
            QueryResponse response = authenticationService.parseJwtWithSignature(jwt);

            AuthSource.Origin origin = AuthSource.Origin.valueByTokenSource(response.getSource());
            return new ParsedTokenAuthSource(response.getUserId(), response.getCreation(), response.getExpiration(), origin);
        }
        return null;
    }

    @Override
    public String getJWT(AuthSource authSource) {
        ParsedTokenAuthSource parsed = (ParsedTokenAuthSource) parse(authSource);
        return tokenService.createJwtTokenWithoutCredentials(parsed.getUserId());
    }

    @Override
    public String getJWT(AuthSource authSource, String actorId) {
        if (StringUtils.isBlank(actorId)) {
            return getJWT(authSource);
        }
        ParsedTokenAuthSource parsed = (ParsedTokenAuthSource) parse(authSource);
        return (parsed == null) ? null : tokenService.createJwtTokenWithoutCredentials(parsed.getUserId(), actorId);
    }

}
