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
import org.zowe.apiml.gateway.filters.McpAuthorizationFilterFactory;
import org.zowe.apiml.gateway.filters.McpAuditFilterFactory;
import org.zowe.apiml.gateway.filters.McpLimitsFilterFactory;
import org.zowe.apiml.gateway.filters.McpMessageFilterFactory;
import org.zowe.apiml.gateway.filters.McpMethodAllowListFilterFactory;
import org.zowe.apiml.gateway.filters.McpPinningFilterFactory;
import org.zowe.apiml.gateway.filters.McpPolicyFilterFactory;
import org.zowe.apiml.gateway.filters.McpToolRegistryFilterFactory;
import org.zowe.apiml.gateway.filters.McpUnsupportedSchemeFilterFactory;
import org.zowe.apiml.gateway.mcp.McpAuthenticationPolicy;
import org.zowe.apiml.gateway.mcp.McpAuthenticationPolicy.Mode;
import org.zowe.apiml.gateway.mcp.McpWorkloadLimiter;
import org.zowe.apiml.gateway.service.routing.ByHeader;
import org.zowe.apiml.gateway.service.routing.RouteDefinitionProducer;
import org.zowe.apiml.gateway.service.scheme.SchemeHandler;
import org.zowe.apiml.mcp.McpServiceMetadata;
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

    /**
     * Total order of the instances of a service. It makes the resolution of the rate limiter
     * configuration independent of the order in which discovery returns the instances.
     */
    private static final Comparator<ServiceInstance> INSTANCE_ORDER = Comparator
        .comparing(ServiceInstance::getInstanceId, Comparator.nullsLast(Comparator.naturalOrder()))
        .thenComparing(ServiceInstance::getHost, Comparator.nullsLast(Comparator.naturalOrder()))
        .thenComparingInt(ServiceInstance::getPort);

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
    private final McpAuthenticationPolicy mcpAuthenticationPolicy;
    private final McpWorkloadLimiter mcpWorkloadLimiter;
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
        return getPostRoutingFilters(serviceInstance, routedService,
            resolveRateLimiterSettings(serviceInstance.getServiceId(), List.of(serviceInstance)));
    }

    List<FilterDefinition> getPostRoutingFilters(
        ServiceInstance serviceInstance,
        RoutedService routedService,
        Optional<RateLimiterSettings> rateLimiterSettings
    ) {
        List<FilterDefinition> serviceRelated = new LinkedList<>();
        if (forwardingClientCertEnabled
                && mcpAuthenticationPolicy.mode(serviceInstance) != Mode.OIDC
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

        rateLimiterSettings.ifPresent(settings -> serviceRelated.add(getRateLimiterFilter(settings)));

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
     * Resolves the rate limiter settings of a service once from all instances currently registered
     * for it.
     * <p>
     * Instances of one service can disagree while the service is being rolled, so resolving the
     * settings per instance would make the effective configuration - and with it the caller
     * buckets - depend on the order in which discovery returns the instances. The settings are
     * therefore resolved once for the service: the rate limiter is applied when any instance asks
     * for it in its metadata (the metadata takes precedence over the service list), and the
     * settings are read from the metadata-enabled instance with the lowest {@link #INSTANCE_ORDER}
     * (instance ID, then host and port). The result is the same for any order of the instances.
     *
     * @param serviceId        ID of the service the settings belong to
     * @param serviceInstances instances of the service from one discovery snapshot
     * @return settings of the service, empty when the rate limiter is not applied to the service
     */
    Optional<RateLimiterSettings> resolveRateLimiterSettings(String serviceId, List<ServiceInstance> serviceInstances) {
        Optional<ServiceInstance> source = serviceInstances.stream()
            .filter(RouteLocator::isRateLimiterEnabledByMetadata)
            .min(INSTANCE_ORDER);
        if (source.isPresent()) {
            return Optional.of(RateLimiterSettings.fromMetadata(serviceId, source.get().getMetadata()));
        }
        if ((serviceId != null) && (servicesToLimitRequestRate != null) && servicesToLimitRequestRate.contains(serviceId.toLowerCase())) {
            return Optional.of(new RateLimiterSettings(serviceId, null, null, null));
        }
        return Optional.empty();
    }

    /**
     * Resolves the rate limiter settings of every service present in one discovery snapshot.
     *
     * @param serviceInstances instances from one discovery snapshot
     * @return settings of each service by the service ID
     */
    Map<String, Optional<RateLimiterSettings>> resolveRateLimiterSettings(List<ServiceInstance> serviceInstances) {
        Map<String, List<ServiceInstance>> instancesByService = new LinkedHashMap<>();
        for (ServiceInstance serviceInstance : serviceInstances) {
            instancesByService.computeIfAbsent(serviceInstance.getServiceId(), id -> new ArrayList<>()).add(serviceInstance);
        }
        Map<String, Optional<RateLimiterSettings>> settingsByService = new HashMap<>();
        instancesByService.forEach((serviceId, instances) ->
            settingsByService.put(serviceId, resolveRateLimiterSettings(serviceId, instances)));
        return settingsByService;
    }

    private static boolean isRateLimiterEnabledByMetadata(ServiceInstance serviceInstance) {
        return Optional.ofNullable(serviceInstance.getMetadata())
            .map(metadata -> metadata.get(APPLY_RATE_LIMITER_FILTER))
            .map(Boolean::parseBoolean)
            .orElse(false);
    }

    /**
     * Creates the rate limiter filter of a service. The service ID is always passed, so the filter
     * and the limiter identify the allowance of the service independently of the requested route.
     * Only the settings the service actually overrides are passed - the omitted ones are resolved
     * to the gateway defaults by the filter.
     *
     * @param settings settings resolved for the service
     * @return definition of the rate limiter filter
     */
    private static FilterDefinition getRateLimiterFilter(RateLimiterSettings settings) {
        FilterDefinition rateLimiterFilter = new FilterDefinition();
        rateLimiterFilter.setName("InMemoryRateLimiterFilterFactory");
        rateLimiterFilter.addArg(SERVICE_ID_ARG, settings.serviceId());
        addRateLimiterArg(rateLimiterFilter, "capacity", settings.capacity());
        addRateLimiterArg(rateLimiterFilter, "tokens", settings.tokens());
        addRateLimiterArg(rateLimiterFilter, "refillDuration", settings.refillDuration());
        return rateLimiterFilter;
    }

    private static void addRateLimiterArg(FilterDefinition filterDefinition, String name, String value) {
        if ((value != null) && !value.isBlank()) {
            filterDefinition.addArg(name, value);
        }
    }

    private List<RouteDefinition> getAuthFilterPerRoute(
        AtomicInteger orderHolder,
        Mode mode,
        ServiceInstance serviceInstance,
        Optional<RateLimiterSettings> rateLimiterSettings
    ) {
        Authentication auth = metadataParser.parseAuthentication(serviceInstance.getMetadata());
        if (McpServiceMetadata.isMcpEnabled(serviceInstance) || McpServiceMetadata.isOpenApiEnabled(serviceInstance)) {
            // the per-tool limits the service may lower, and the warning of an ignored value
            mcpWorkloadLimiter.configure(serviceInstance.getServiceId(), serviceInstance.getMetadata());
        }
        if (mode == Mode.REJECT) {
            mcpAuthenticationPolicy.warnRejected(serviceInstance.getServiceId(), schemeOf(auth));
        }
        if (mode != Mode.DISABLED) {
            mcpAuthenticationPolicy.warnOnInvalidMcpPath(serviceInstance.getServiceId(), serviceInstance.getMetadata());
        }
        // iterate over routing definition (ordered from the longest one to match with the most specific)
        return getRoutedService(serviceInstance)
            .map(routedService ->
                routeDefinitionProducers.stream()
                    .sorted(Comparator.comparingInt(RouteDefinitionProducer::getOrder))
                    .map(rdp -> {
                        // generate a new routing rule by a specific produces
                        RouteDefinition routeDefinition = rdp.get(serviceInstance, routedService);
                        routeDefinition.setOrder(orderHolder.getAndIncrement());
                        routeDefinition.getFilters().addAll(getPostRoutingFilters(serviceInstance, routedService, rateLimiterSettings));
                        var filters = routeDefinition.getFilters();
                        switch (mode) {
                            case DISABLED -> setAuth(serviceInstance, routeDefinition, auth);
                            case REJECT -> filters.add(0, mcpRejectFilter(serviceInstance, auth));
                            case OIDC -> filters.add(0, mcpEntryFilter("McpOidcFilterFactory", rdp, serviceInstance));
                            case GATEWAY -> {
                                // Capture the original path before route filters rewrite it.
                                filters.add(0, mcpEntryFilter("McpCredentialFilterFactory", rdp, serviceInstance));
                                // the message must be parsed and allowed before the scheme acts on the request
                                filters.add(1, mcpFilter(McpMessageFilterFactory.NAME));
                                filters.add(2, mcpFilter(McpMethodAllowListFilterFactory.NAME));
                                filters.add(3, mcpFilter(
                                    McpToolRegistryFilterFactory.NAME, serviceInstance.getServiceId()));
                                setAuth(serviceInstance, routeDefinition, auth);
                                filters.add(mcpFilter(
                                    McpAuthorizationFilterFactory.NAME, serviceInstance.getServiceId()));
                                // after the SAF decision and before the limits: a denied call never
                                // reveals the pin status and never consumes a token or a slot
                                filters.add(mcpFilter(
                                    McpPinningFilterFactory.NAME, serviceInstance.getServiceId()));
                                // the policy is evaluated after SAF and pinning and before the
                                // limits: a call either of them denied never consumes a token
                                filters.add(mcpFilter(
                                    McpPolicyFilterFactory.NAME, serviceInstance.getServiceId()));
                                // after the SAF decision: a denied call never consumes a token or a slot
                                filters.add(mcpFilter(
                                    McpLimitsFilterFactory.NAME, serviceInstance.getServiceId()));
                                // after every control that decides about the call: an allowed
                                // tools/call is audited once, a denied one by the denying control
                                filters.add(mcpFilter(
                                    McpAuditFilterFactory.NAME, serviceInstance.getServiceId()));
                                filters.add(mcpFilter("McpAgentIdentityFilterFactory"));
                                filters.add(mcpFilter("McpAuthFailureFilterFactory"));
                            }
                        }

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
        return getServiceInstances()
            .flatMap(serviceInstances -> {
                Map<String, Optional<RateLimiterSettings>> rateLimiterSettings = resolveRateLimiterSettings(serviceInstances);
                Map<String, Mode> modes = resolveMcpModes(serviceInstances);
                return Flux.fromIterable(serviceInstances).map(serviceInstance ->
                    // generate route definition per services and its routing rules
                    getAuthFilterPerRoute(
                        order,
                        modes.get(serviceInstance.getServiceId()),
                        serviceInstance,
                        rateLimiterSettings.getOrDefault(serviceInstance.getServiceId(), Optional.empty())
                    )
                );
            })
            .flatMapIterable(list -> list);
    }

    private static FilterDefinition mcpEntryFilter(String name, RouteDefinitionProducer producer, ServiceInstance instance) {
        FilterDefinition filter = mcpFilter(name);
        if (producer instanceof ByHeader) {
            // Header routes need the registered service ID for discovery, even after X-Forward-To is consumed.
            filter.addArg(SERVICE_ID_ARG, instance.getServiceId().toLowerCase(Locale.ROOT));
        }
        return filter;
    }

    private static FilterDefinition mcpFilter(String name) {
        FilterDefinition filterDefinition = new FilterDefinition();
        filterDefinition.setName(name);
        return filterDefinition;
    }

    private static FilterDefinition mcpFilter(String name, String serviceId) {
        FilterDefinition filterDefinition = mcpFilter(name);
        filterDefinition.addArg(SERVICE_ID_ARG, serviceId);
        return filterDefinition;
    }

    private static FilterDefinition mcpRejectFilter(ServiceInstance serviceInstance, Authentication auth) {
        FilterDefinition filterDefinition = mcpFilter(McpUnsupportedSchemeFilterFactory.NAME);
        filterDefinition.addArg(SERVICE_ID_ARG, serviceInstance.getServiceId());
        filterDefinition.addArg("authenticationScheme", McpAuthenticationPolicy.schemeName(schemeOf(auth)));
        return filterDefinition;
    }

    private static AuthenticationScheme schemeOf(Authentication auth) {
        return (auth == null) ? null : auth.getScheme();
    }

    // A route may be load balanced to any instance. All must agree on who validates the token.
    private Map<String, Mode> resolveMcpModes(List<ServiceInstance> instances) {
        Map<String, Mode> modes = new HashMap<>();
        for (ServiceInstance instance : instances) {
            modes.merge(instance.getServiceId(), mcpAuthenticationPolicy.mode(instance),
                (first, next) -> first == next ? first : Mode.REJECT);
        }
        return modes;
    }

    private boolean filterIgnored(String serviceId) {
        return !PatternMatchUtils.simpleMatch(ignoredServices, serviceId.toLowerCase());
    }

    /**
     * Rate limiter filter arguments resolved for a whole service.
     *
     * @param serviceId      ID of the service the arguments belong to
     * @param capacity       overridden capacity, {@code null} or blank to use the gateway default
     * @param tokens         overridden refill token count, {@code null} or blank to use the gateway default
     * @param refillDuration overridden refill interval in minutes, {@code null} or blank to use the gateway default
     */
    record RateLimiterSettings(String serviceId, String capacity, String tokens, String refillDuration) {

        private static RateLimiterSettings fromMetadata(String serviceId, Map<String, String> metadata) {
            Map<String, String> values = (metadata == null) ? Collections.emptyMap() : metadata;
            return new RateLimiterSettings(
                serviceId,
                values.get(RATE_LIMITER_CAPACITY),
                values.get(RATE_LIMITER_TOKENS),
                values.get(RATE_LIMITER_REFILL_DURATION)
            );
        }

    }

}
