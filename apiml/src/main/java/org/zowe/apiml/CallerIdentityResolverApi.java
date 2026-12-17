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

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.gateway.filters.AbstractAuthSchemeFactory;
import org.zowe.apiml.gateway.filters.CallerIdentityResolver;
import org.zowe.apiml.gateway.filters.RequestCredentials;
import org.zowe.apiml.zaas.security.service.schema.source.AuthSource;
import org.zowe.apiml.zaas.security.service.schema.source.AuthSourceService;
import org.zowe.apiml.zaas.security.service.schema.source.PATAuthSource;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.Optional;

/**
 * Resolves the caller identity of a routed request from its credentials in-process, using the
 * ZAAS authentication source services of the modulith deployment.
 * <p>
 * The credentials are the same set the authentication schemes forward to ZAAS (credential
 * cookies, credential headers and the client certificate). Validation performs the same checks
 * as the authentication scheme transform but issues no token or pass ticket, so a request that
 * is about to be rejected by the rate limiter causes no exchange side effect. The validation may
 * block (cryptography, z/OSMF or SAF mapping), so it runs on the bounded elastic scheduler and
 * never on the Netty event loop of the single modulith JVM.
 */
@Service
@Slf4j
@RequiredArgsConstructor
@ConditionalOnBean(name = "modulithConfig")
public class CallerIdentityResolverApi implements CallerIdentityResolver {

    private final AuthSourceService authSourceService;

    @Override
    public Mono<String> resolve(ServerWebExchange exchange, String serviceId) {
        return Mono.fromCallable(() -> resolveIdentity(exchange, serviceId))
            .subscribeOn(Schedulers.boundedElastic())
            .onErrorResume(e -> {
                log.debug("Cannot resolve the caller identity from the request credentials", e);
                return Mono.empty();
            });
    }

    private String resolveIdentity(ServerWebExchange exchange, String serviceId) {
        RequestCredentials requestCredentials = AbstractAuthSchemeFactory.createRequestCredentials(exchange, serviceId).build();
        HttpServletRequest request = new RequestCredentialsHttpServletRequestAdapter(requestCredentials);
        Optional<AuthSource> authSource = authSourceService.getAuthSourceFromRequest(request);
        if (authSource.isEmpty()) {
            return null;
        }
        updateServiceId(authSource, serviceId);
        if (!authSourceService.isValid(authSource.get())) {
            return null;
        }
        AuthSource.Parsed parsed = authSourceService.parse(authSource.get());
        return (parsed == null) ? null : parsed.getUserId();
    }

    /**
     * A personal access token is bound to the service it is used for. When neither the request
     * carries the service header nor the token scope names the service, the routed service is the
     * scope to validate against, the same way the authentication scheme transform does it.
     */
    private void updateServiceId(Optional<AuthSource> authSource, String serviceId) {
        authSource
            .filter(PATAuthSource.class::isInstance)
            .map(PATAuthSource.class::cast)
            .filter(as -> StringUtils.isBlank(as.getDefaultServiceId()))
            .ifPresent(as -> as.setDefaultServiceId(serviceId));
    }

}
