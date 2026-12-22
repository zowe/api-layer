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

import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Resolves the identity of the caller from the credentials of a routed request whose
 * authentication is not exposed by the Spring Security context of the Gateway.
 * <p>
 * The Gateway only authenticates its own endpoints and client certificates itself; cookie,
 * Basic and personal access token credentials of a routed request are validated by the ZAAS
 * authentication scheme of the service. A deployment can supply an implementation that
 * validates the request credentials in-process and returns the user ID the credentials resolve
 * to, so the rate limiter can account the request to that identity without changing the
 * authentication flow of the request.
 * <p>
 * The returned identity must already be validated. Any failure, or a request whose credentials
 * cannot be validated, resolves to an empty result and the caller is treated as a request
 * without a resolved identity.
 */
public interface CallerIdentityResolver {

    /**
     * @param exchange  the request exchange carrying the credentials of the caller
     * @param serviceId ID of the service the request is routed to, needed to validate service-scoped credentials
     * @return the validated user ID or an empty result when the request has no validated identity
     */
    Mono<String> resolve(ServerWebExchange exchange, String serviceId);

}
