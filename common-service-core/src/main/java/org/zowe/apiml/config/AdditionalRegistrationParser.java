/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.config;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.tuple.Pair;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertyName;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Environment;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.apache.commons.lang3.StringUtils.isNotBlank;

public class AdditionalRegistrationParser {

    private static final Logger log = LoggerFactory.getLogger(AdditionalRegistrationParser.class);

    public static final String ADDITIONAL_REGISTRATION_PROPERTY = "apiml.service.additionalRegistration";
    private static final ConfigurationPropertyName ADDITIONAL_REGISTRATION_CONFIGURATION_PROPERTY =
        ConfigurationPropertyName.adapt(ADDITIONAL_REGISTRATION_PROPERTY, '.');
    public static final String ADDITIONAL_REGISTRATION_INDEX_GROUP_NAME = "index";
    public static final Pattern DISCOVERYSERVICEURLS_PATTERN = Pattern.compile("^ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_(?<index>\\d+)_DISCOVERYSERVICEURLS$", Pattern.CASE_INSENSITIVE);
    public static final Pattern ROUTE_SERVICEURL_PATTERN = Pattern.compile("^ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_(?<index>\\d+)_ROUTES_(?<routeIndex>\\d+)_SERVICEURL$", Pattern.CASE_INSENSITIVE);
    public static final Pattern ROUTE_GATEWAYURL_PATTERN = Pattern.compile("^ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_(?<index>\\d+)_ROUTES_(?<routeIndex>\\d+)_GATEWAYURL$", Pattern.CASE_INSENSITIVE);

    /**
     * Extracts additional registrations from the bound Spring property {@code apiml.service.additionalRegistration}
     * (a YAML list of registrations) or, when that list is empty or missing, from the indexed environment variables
     * parsed by {@link #extractAdditionalRegistrations(Map)}. The bound Spring list takes precedence when both forms
     * are present, and exact duplicate entries are removed from the result. Environment registrations that the bound
     * list does not already contain are reported once at WARN because they are not used.
     */
    public List<AdditionalRegistration> extractAdditionalRegistrations(Environment environment, Map<String, String> allProperties) {
        List<AdditionalRegistration> springRegistrations = extractSpringAdditionalRegistrations(environment);
        List<AdditionalRegistration> environmentRegistrations = deduplicate(extractAdditionalRegistrations(allProperties));
        if (springRegistrations.isEmpty()) {
            return environmentRegistrations;
        }
        long ignoredRegistrations = environmentRegistrations.stream()
            .filter(registration -> !springRegistrations.contains(registration))
            .count();
        if (ignoredRegistrations > 0) {
            log.warn("apiml.service.additionalRegistration is defined as a Spring list; {} registration(s) from the "
                + "ZWE_CONFIGS_APIML_SERVICE_ADDITIONALREGISTRATION_* environment variables are ignored", ignoredRegistrations);
        }
        return springRegistrations;
    }

    /**
     * Returns whether at least one usable additional registration is configured, in either the bound Spring form
     * or the indexed environment form. Uses the same binding and filtering as
     * {@link #extractAdditionalRegistrations(Environment, Map)}, so a bean condition and the bean agree.
     */
    public static boolean isAdditionalRegistrationConfigured(Environment environment) {
        if (environment == null) {
            return false;
        }
        if (!extractSpringAdditionalRegistrations(environment).isEmpty()) {
            return true;
        }
        return !new AdditionalRegistrationParser().extractAdditionalRegistrations(systemEnvironment(environment)).isEmpty();
    }

    private static Map<String, String> systemEnvironment(Environment environment) {
        if (!(environment instanceof ConfigurableEnvironment configurableEnvironment)) {
            return Collections.emptyMap();
        }
        Map<String, String> systemEnvironment = new HashMap<>();
        configurableEnvironment.getSystemEnvironment().forEach((key, value) -> {
            if (value != null) {
                systemEnvironment.put(key, String.valueOf(value));
            }
        });
        return systemEnvironment;
    }

    private static List<AdditionalRegistration> extractSpringAdditionalRegistrations(Environment environment) {
        if (environment == null) {
            return new ArrayList<>();
        }
        List<AdditionalRegistration> bound = Binder.get(environment)
            .bind(ADDITIONAL_REGISTRATION_CONFIGURATION_PROPERTY, Bindable.listOf(AdditionalRegistration.class))
            .orElseGet(ArrayList::new);
        return deduplicate(bound.stream()
            .filter(Objects::nonNull)
            .filter(registration -> isNotBlank(registration.getDiscoveryServiceUrls()))
            .map(AdditionalRegistrationParser::normalizeRegistration)
            .toList());
    }

    private static List<AdditionalRegistration> deduplicate(List<AdditionalRegistration> registrations) {
        if (registrations == null) {
            return new ArrayList<>();
        }
        return new ArrayList<>(new LinkedHashSet<>(registrations));
    }

    private static AdditionalRegistration normalizeRegistration(AdditionalRegistration registration) {
        List<AdditionalRegistration.Route> routes = registration.getRoutes() == null ? Collections.emptyList()
            : registration.getRoutes().stream().filter(AdditionalRegistrationParser::isRouteDefined).toList();
        return AdditionalRegistration.builder()
            .discoveryServiceUrls(registration.getDiscoveryServiceUrls())
            .routes(new ArrayList<>(routes))
            .build();
    }

    public List<AdditionalRegistration> extractAdditionalRegistrations(Map<String, String> allProperties) {
        if (allProperties == null) {
            return new ArrayList<>();
        }
        final Map<Integer, AdditionalRegistration> map = new TreeMap<>();
        for (Map.Entry<String, String> entry : allProperties.entrySet()) {
            matchDiscoveryUrl(entry.getKey()).ifPresent(index -> putAdditionalRegistration(map, index, entry.getValue()));
        }
        for (Map.Entry<String, String> entry : allProperties.entrySet()) {
            parseServiceUrl(entry.getKey()).ifPresent(pair -> putRouteServiceUrl(map, pair, entry.getValue()));
        }

        for (Map.Entry<String, String> entry : allProperties.entrySet()) {
            parseGatewayUrl(entry.getKey()).ifPresent(pair -> putRouteGatewayUrl(map, pair, entry.getValue()));
        }
        map.values().forEach(registration -> registration.setRoutes(registration.getRoutes().stream()
            .filter(AdditionalRegistrationParser::isRouteDefined).toList()));
        return new ArrayList<>(map.values());
    }

    private static void putRouteServiceUrl(Map<Integer, AdditionalRegistration> map, Pair<Integer, Long> pair, String value) {
        AdditionalRegistration registration = map.get(pair.getKey());
        if (registration != null && StringUtils.isNoneBlank(value)) {
            int routeIndex = pair.getValue().intValue();
            while (registration.getRoutes().size() <= routeIndex) {
                registration.getRoutes().add(new AdditionalRegistration.Route());
            }
            registration.getRoutes().get(routeIndex).setServiceUrl(value);
        }
    }

    private static void putRouteGatewayUrl(Map<Integer, AdditionalRegistration> map, Pair<Integer, Long> pair, String value) {
        AdditionalRegistration registration = map.get(pair.getKey());
        if (registration != null && StringUtils.isNoneBlank(value)) {
            int routeIndex = pair.getValue().intValue();
            while (registration.getRoutes().size() <= routeIndex) {
                registration.getRoutes().add(new AdditionalRegistration.Route());
            }
            registration.getRoutes().get(routeIndex).setGatewayUrl(value);
        }
    }

    private static void putAdditionalRegistration(Map<Integer, AdditionalRegistration> map, Integer index, String value) {
        if (StringUtils.isNoneBlank(value)) {
            map.put(index, AdditionalRegistration.builder().discoveryServiceUrls(value).routes(new ArrayList<>()).build());
        }
    }

    public static Optional<Integer> matchDiscoveryUrl(String line) {
        Matcher matcher = DISCOVERYSERVICEURLS_PATTERN.matcher(line);
        if (matcher.matches()) {
            String index = matcher.group(ADDITIONAL_REGISTRATION_INDEX_GROUP_NAME);
            return Optional.ofNullable(index).map(Integer::parseInt);
        }
        return Optional.empty();
    }

    public static Optional<Pair<Integer, Long>> parseServiceUrl(String line) {
        Matcher matcher = ROUTE_SERVICEURL_PATTERN.matcher(line);
        if (matcher.matches()) {

            String index = matcher.group(ADDITIONAL_REGISTRATION_INDEX_GROUP_NAME);
            String routeIndex = matcher.group("routeIndex");
            return Optional.of(Pair.of(Integer.decode(index), Long.decode(routeIndex)));
        }
        return Optional.empty();
    }

    public static Optional<Pair<Integer, Long>> parseGatewayUrl(String line) {
        Matcher matcher = ROUTE_GATEWAYURL_PATTERN.matcher(line);
        if (matcher.matches()) {
            String index = matcher.group(ADDITIONAL_REGISTRATION_INDEX_GROUP_NAME);
            String routeIndex = matcher.group("routeIndex");
            return Optional.of(Pair.of(Integer.decode(index), Long.decode(routeIndex)));
        }
        return Optional.empty();
    }

    private static boolean isRouteDefined(AdditionalRegistration.Route route) {
        return route != null && (isNotBlank(route.getGatewayUrl()) || isNotBlank(route.getServiceUrl()));
    }
}
