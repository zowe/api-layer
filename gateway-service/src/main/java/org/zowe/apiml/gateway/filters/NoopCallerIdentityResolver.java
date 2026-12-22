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

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Default {@link CallerIdentityResolver} of a Gateway deployment that does not run the ZAAS
 * authentication service in the same process. The credentials of routed requests are validated by
 * the authentication scheme of the target service, so the Gateway has no validated identity for
 * them and the rate limiter counts such requests by client IP and in the aggregate bucket.
 */
@Service
@ConditionalOnMissingBean(name = "modulithConfig")
public class NoopCallerIdentityResolver implements CallerIdentityResolver {

    @Override
    public Mono<String> resolve(ServerWebExchange exchange, String serviceId) {
        return Mono.empty();
    }

}
