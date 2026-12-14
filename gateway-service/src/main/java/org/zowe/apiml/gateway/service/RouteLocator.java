/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.service;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.ReactiveDiscoveryClient;
import org.springframework.cloud.gateway.filter.FilterDefinition;
import org.springframework.cloud.gateway.route.RouteDefinition;
import org.springframework.cloud.gateway.route.RouteDefinitionLocator;
import org.springframework.stereotype.Service;
import org.springframework.util.PatternMatchUtils;
import org.zowe.apiml.auth.Authentication;
import org.zowe.apiml.auth.AuthenticationScheme;
import org.zowe.apiml.eurekaservice.client.util.EurekaMetadataParser;
import org.zowe.apiml.gateway.service.routing.RouteDefinitionProducer;
import org.zowe.apiml.gateway.service.scheme.SchemeHandler;
import org.zowe.apiml.product.routing.RoutedService;
import org.zowe.apiml.util.StringUtils;
import reactor.core.publisher.Flux;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.zowe.apiml.constants.EurekaMetadataDefinition.*;

@Service
@Slf4j
@RequiredArgsConstructor
public class RouteLocator implements RouteDefinitionLocator {

    private static final EurekaMetadataParser metadataParser = new EurekaMetadataParser();

    private static final String SERVICE_ID_ARG = "serviceId";

    @Value("${apiml.routing.ignoredServices:}")
    private String[] ignoredServices;

    @Value("${apiml.service.forwardClientCertEnabled:true}")
    private boolean forwardingClientCertEnabled;

    @Value("${otel.sdk.disabled:true}")
    boolean otelDisabled;

    @Value("${apiml.gateway.servicesToLimitRequestRate:}")
    List<String> servicesToLimitRequestRateProperty;
    List<String> servicesToLimitRequestRate;

    @Value("${apiml.gateway.servicesToDisableRetry:}")
    List<String> servicesToDisableRetryProperty;
    List<String> servicesToDisableRetry;

    private final ReactiveDiscoveryClient discoveryClient;

    @Qualifier("commonFilters")
    private final List<FilterDefinition> commonFilters;
    @Qualifier("commonNoRetryFilters")
    private final List<FilterDefinition> commonNoRetryFilters;
    private final List<RouteDefinitionProducer> routeDefinitionProducers;
    private final List<SchemeHandler> schemeHandlersList;
    private final Map<AuthenticationScheme, SchemeHandler> schemeHandlers = new EnumMap<>(AuthenticationScheme.class);

    @PostConstruct
    void afterPropertiesSet() {
        for (SchemeHandler schemeHandler : schemeHandlersList) {
            schemeHandlers.put(schemeHandler.getAuthenticationScheme(), schemeHandler);
        }

        servicesToLimitRequestRate = servicesToLimitRequestRateProperty.stream().map(String::toLowerCase).toList();
        servicesToDisableRetry = servicesToDisableRetryProperty.stream().map(String::toLowerCase).toList();
    }

    Flux<List<ServiceInstance>> getServiceInstances() {
        return discoveryClient.getServices()
            .filter(this::filterIgnored)
            .flatMap(service -> discoveryClient.getInstances(service)
            .collectList());
    }

    void setAuth(ServiceInstance serviceInstance, RouteDefinition routeDefinition, Authentication auth) {
        if (auth != null && auth.getScheme() != null) {
            SchemeHandler schemeHandler = schemeHandlers.get(auth.getScheme());
            if (schemeHandler != null) {
                schemeHandler.apply(serviceInstance, routeDefinition, auth);
            }
        }
    }

    Stream<RoutedService> getRoutedService(ServiceInstance serviceInstance) {
        return metadataParser.parseToListRoute(serviceInstance.getMetadata()).stream()
            // sorting avoid a conflict with the more general pattern
            .sorted(Comparator.<RoutedService>comparingInt(x -> StringUtils.removeFirstAndLastOccurrence(x.getGatewayUrl(), "/").length()).reversed());
    }

    static <T> List<T> join(List<T> a, List<T> b) {
        if (b.isEmpty()) return a;

        List<T> output = new LinkedList<>(a);
        output.addAll(b);
        return output;
    }

    List<FilterDefinition> getPostRoutingFilters(ServiceInstance serviceInstance, RoutedService routedService) {
        List<FilterDefinition> serviceRelated = new LinkedList<>();
        if (forwardingClientCertEnabled
                && Optional.ofNullable(serviceInstance.getMetadata().get(SERVICE_SUPPORTING_CLIENT_CERT_FORWARDING))
                    .map(Boolean::parseBoolean)
                    .orElse(false)
        ) {
            log.debug("Forwarding client cert is enabled for service: {}", serviceInstance.getServiceId());
            FilterDefinition forwardClientCertFilter = new FilterDefinition();
            forwardClientCertFilter.setName("ForwardClientCertFilterFactory");
            serviceRelated.add(forwardClientCertFilter);
        } else {
            log.debug("Forwarding client cert is not enabled for service: {}", serviceInstance.getServiceId());
        }
        //Allow encoded characters by default
        if (!Optional.ofNullable(serviceInstance.getMetadata().get(ENABLE_URL_ENCODED_CHARACTERS))
            .map(Boolean::parseBoolean)
            .orElse(true)) {
            FilterDefinition forbidEncodedCharactersFilter = new FilterDefinition();
            forbidEncodedCharactersFilter.setName("ForbidEncodedCharactersFilterFactory");
            serviceRelated.add(forbidEncodedCharactersFilter);
        }

        if (Optional.ofNullable(serviceInstance.getMetadata().get(APPLY_RATE_LIMITER_FILTER))
            .map(Boolean::parseBoolean)
            .orElse(false)) {
            serviceRelated.add(getRateLimiterFilter(serviceInstance, serviceInstance.getMetadata()));
        } else if (servicesToLimitRequestRate != null && servicesToLimitRequestRate.contains(serviceInstance.getServiceId().toLowerCase())) {
            serviceRelated.add(getRateLimiterFilter(serviceInstance, Collections.emptyMap()));
        }

        FilterDefinition pageRedirectionFilter = new FilterDefinition();
        pageRedirectionFilter.setName("PageRedirectionFilterFactory");
        pageRedirectionFilter.addArg(SERVICE_ID_ARG, serviceInstance.getServiceId());
        pageRedirectionFilter.addArg("instanceId", serviceInstance.getInstanceId());
        pageRedirectionFilter.addArg("gatewayUrl", routedService.getGatewayUrl());
        pageRedirectionFilter.addArg("serviceUrl", routedService.getServiceUrl());
        serviceRelated.add(pageRedirectionFilter);

        if (!otelDisabled) {
            FilterDefinition otelRequestBasicFilter = new FilterDefinition();
            otelRequestBasicFilter.setName("OtelServiceFilterFactory");
            otelRequestBasicFilter.addArg(SERVICE_ID_ARG, serviceInstance.getServiceId());
            otelRequestBasicFilter.addArg("instanceId", serviceInstance.getInstanceId());
            serviceRelated.add(otelRequestBasicFilter);
        }

        if (servicesToDisableRetry.contains(serviceInstance.getServiceId().toLowerCase())) {
            return join(commonNoRetryFilters, serviceRelated);
        } else {
            return join(commonFilters, serviceRelated);
        }
    }

    /**
     * Creates the rate limiter filter of a service. The service ID is always passed, so the filter
     * and the limiter identify the allowance of the service independently of the requested route.
     * Only the settings the service actually overrides are passed - the omitted ones are resolved
     * to the gateway defaults by the filter.
     *
     * @param serviceInstance instance of the service the route belongs to
     * @param metadata        onboarding metadata carrying the overrides, empty for a service enabled by the service list
     * @return definition of the rate limiter filter
     */
    private FilterDefinition getRateLimiterFilter(ServiceInstance serviceInstance, Map<String, String> metadata) {
        FilterDefinition rateLimiterFilter = new FilterDefinition();
        rateLimiterFilter.setName("InMemoryRateLimiterFilterFactory");
        rateLimiterFilter.addArg(SERVICE_ID_ARG, serviceInstance.getServiceId());
        addRateLimiterArg(rateLimiterFilter, "capacity", metadata.get(RATE_LIMITER_CAPACITY));
        addRateLimiterArg(rateLimiterFilter, "tokens", metadata.get(RATE_LIMITER_TOKENS));
        addRateLimiterArg(rateLimiterFilter, "refillDuration", metadata.get(RATE_LIMITER_REFILL_DURATION));
        return rateLimiterFilter;
    }

    private static void addRateLimiterArg(FilterDefinition filterDefinition, String name, String value) {
        if ((value != null) && !value.isBlank()) {
            filterDefinition.addArg(name, value);
        }
    }

    private List<RouteDefinition> getAuthFilterPerRoute(
        AtomicInteger orderHolder,
        ServiceInstance serviceInstance
    ) {
        Authentication auth = metadataParser.parseAuthentication(serviceInstance.getMetadata());
        // iterate over routing definition (ordered from the longest one to match with the most specific)
        return getRoutedService(serviceInstance)
            .map(routedService ->
                routeDefinitionProducers.stream()
                    .sorted(Comparator.comparingInt(RouteDefinitionProducer::getOrder))
                    .map(rdp -> {
                        // generate a new routing rule by a specific produces
                        RouteDefinition routeDefinition = rdp.get(serviceInstance, routedService);
                        routeDefinition.setOrder(orderHolder.getAndIncrement());
                        routeDefinition.getFilters().addAll(getPostRoutingFilters(serviceInstance, routedService));
                        setAuth(serviceInstance, routeDefinition, auth);

                        return routeDefinition;
                    }).toList()
            )
            .flatMap(List::stream)
            .toList();
    }

    /**
     * It generates each rule for each combination of instance x routing x generator ({@link RouteDefinitionProducer})
     * The routes are sorted by serviceUrl to avoid clashing between multiple levels of paths, ie. / vs. /a.
     * Sorting routes and generators by order allows to redefine order of each rule. There is no possible to have
     * multiple valid rules for the same case at one moment.
     *
     * @return routing rules
     */
    @Override
    public Flux<RouteDefinition> getRouteDefinitions() {
        // counter of generated route definition to prevent clashing by the order
        AtomicInteger order = new AtomicInteger();
        // iterate over services
        return getServiceInstances().flatMap(Flux::fromIterable).map(serviceInstance ->
            // generate route definition per services and its routing rules
            getAuthFilterPerRoute(order, serviceInstance)
        )
        .flatMapIterable(list -> list);
    }

    private boolean filterIgnored(String serviceId) {
        return !PatternMatchUtils.simpleMatch(ignoredServices, serviceId.toLowerCase());
    }

}
