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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Getter;
import lombok.Setter;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.cloud.gateway.filter.ratelimit.RateLimiter;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.message.core.Message;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.message.log.ApimlLogger;
import org.zowe.apiml.product.logging.annotations.InjectApimlLogger;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Gateway filter applying the {@link InMemoryRateLimiter} to the service the route belongs to.
 * <p>
 * The service ID and the settings of the service are passed by the {@code RouteLocator} as filter
 * arguments and the effective configuration is resolved once, when the filter is created. The
 * filter never modifies the shared gateway defaults, so the configuration of one service cannot
 * leak into another service.
 */
@Component
public class InMemoryRateLimiterFilterFactory extends AbstractGatewayFilterFactory<InMemoryRateLimiterFilterFactory.Config> {

    private static final String CONNECTIONS_LIMIT_APPROACHED = "org.zowe.apiml.gateway.connectionsLimitApproached";

    private static final String ANONYMOUS_LIMIT_APPROACHED = "org.zowe.apiml.gateway.anonymousLimitApproached";

    @InjectApimlLogger
    private ApimlLogger apimlLog = ApimlLogger.empty();

    private final InMemoryRateLimiter rateLimiter;

    private final KeyResolver keyResolver;

    private final ObjectMapper mapper;

    private final MessageService messageService;

    public InMemoryRateLimiterFilterFactory(InMemoryRateLimiter rateLimiter, KeyResolver keyResolver, ObjectMapper mapper, MessageService messageService) {
        super(Config.class);
        this.rateLimiter = rateLimiter;
        this.keyResolver = keyResolver;
        this.mapper = mapper;
        this.messageService = messageService;
    }

    @Override
    public GatewayFilter apply(Config config) {
        if (hasServiceId(config)) {
            rateLimiter.configure(config.getServiceId(), config.getCapacity(), config.getTokens(), config.getRefillDuration());
        }
        return (exchange, chain) -> filter(exchange, chain, config);
    }

    private Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain, Config config) {
        String requestPath = getRequestPath(exchange);
        if (requestPath == null) {
            return chain.filter(exchange);
        }

        String serviceId = serviceIdOf(config, requestPath);
        return keyResolver.resolve(exchange, serviceId)
            .filter(resolvedKey -> !resolvedKey.isBlank())
            .defaultIfEmpty(KeyResolver.UNKNOWN_CLIENT_KEY)
            .flatMap(key -> isAllowed(serviceId, key)
                .flatMap(response -> response.isAllowed() ? chain.filter(exchange) : reject(exchange, serviceId, key, response))
            );
    }

    /**
     * @return ID of the limited service. Routes defined without the serviceId argument keep
     *         limiting the service identified by the gateway URL, configured on every request.
     */
    private String serviceIdOf(Config config, String requestPath) {
        if (hasServiceId(config)) {
            return config.getServiceId();
        }
        rateLimiter.configure(requestPath, config.getCapacity(), config.getTokens(), config.getRefillDuration());
        return requestPath;
    }

    private Mono<RateLimiter.Response> isAllowed(String serviceId, String key) {
        return KeyResolver.isUnauthenticatedKey(key)
            ? rateLimiter.isAllowedAnonymous(serviceId, key)
            : rateLimiter.isAllowed(serviceId, key);
    }

    private Mono<Void> reject(ServerWebExchange exchange, String serviceId, String callerId, RateLimiter.Response response) {
        boolean aggregate = response instanceof InMemoryRateLimiter.AggregateRejection;
        String messageKey = aggregate ? ANONYMOUS_LIMIT_APPROACHED : CONNECTIONS_LIMIT_APPROACHED;
        RateLimitConfiguration configuration = aggregate ? rateLimiter.anonymousConfiguration() : rateLimiter.serviceConfiguration(serviceId);
        String caller = InMemoryRateLimiter.callerFingerprint(callerId);
        String capacity = String.valueOf(configuration.capacity());
        String tokens = String.valueOf(configuration.tokens());
        String refillDuration = String.valueOf(configuration.refillDuration());

        apimlLog.log(messageKey, serviceId, caller, capacity, tokens, refillDuration);
        exchange.getResponse().setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
        Message message = messageService.createMessage(messageKey, serviceId, caller, capacity, tokens, refillDuration);
        try {
            return exchange.getResponse().writeWith(Mono.just(exchange.getResponse().bufferFactory().wrap(mapper.writeValueAsBytes(message.mapToView()))));
        } catch (JsonProcessingException e) {
            apimlLog.log("org.zowe.apiml.security.errorWrittingResponse", e.getMessage());
            return Mono.error(e);
        }
    }

    private static boolean hasServiceId(Config config) {
        return (config.getServiceId() != null) && !config.getServiceId().isBlank();
    }

    private static String getRequestPath(ServerWebExchange exchange) {
        List<PathContainer.Element> pathElements = exchange.getRequest().getPath().elements();
        return (!pathElements.isEmpty() && pathElements.size() > 1) ? pathElements.get(1).value() : null;
    }

    @Getter
    @Setter
    public static class Config {
        private String serviceId;
        private int capacity;
        private int tokens;
        private int refillDuration;
    }
}
