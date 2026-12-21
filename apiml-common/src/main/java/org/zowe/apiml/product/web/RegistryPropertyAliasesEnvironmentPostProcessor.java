/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.product.web;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Keeps the legacy {@code eureka.*} property names working as deprecated aliases for the renamed
 * {@code apiml.registry.*} properties.
 * <p>
 * A property is aliased only when the equivalent canonical {@code apiml.registry.*} key is absent from the
 * environment: the new names always win, even over a legacy key in a higher-precedence property source. Both
 * plain dotted keys and environment-variable-style names ({@code EUREKA_INSTANCE_IPADDRESS},
 * {@code APIML_CATALOG_EUREKA_INSTANCE_*}) are mapped. One deprecation warning names every legacy property in
 * use.
 * <p>
 * Runs after configuration data has been loaded but before {@link EurekaBasicAuthEnvironmentPostProcessor}, so
 * the latter can read and update {@code apiml.registry.client.serviceUrl.defaultZone} even when the deployment
 * only configured the legacy name.
 */
@Slf4j
public class RegistryPropertyAliasesEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    static final String PROPERTY_SOURCE_NAME = "apimlRegistryPropertyAliases";
    static final String PROPERTY_SOURCE_NAME_ENVIRONMENT = "apimlRegistryPropertyAliases-systemEnvironment";

    private static final Pattern SUB_SERVICE_LEGACY_PROPERTY =
        Pattern.compile("^apiml\\.([^.]+)\\.eureka\\.instance\\.(.+)$");
    private static final Pattern ENVIRONMENT_VARIABLE_NAME = Pattern.compile("^[A-Z][A-Z0-9_]*$");

    @Override
    public int getOrder() {
        // After ConfigDataEnvironmentPostProcessor has loaded application.yml, before the basic-auth processor.
        return Ordered.LOWEST_PRECEDENCE - 1;
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        environment.getPropertySources().remove(PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(PROPERTY_SOURCE_NAME_ENVIRONMENT);

        List<LegacyProperty> legacyProperties = new ArrayList<>();
        Set<String> canonicalNames = new HashSet<>();

        for (PropertySource<?> source : environment.getPropertySources()) {
            if (!(source instanceof EnumerablePropertySource<?> enumerable)) {
                continue;
            }
            for (String name : enumerable.getPropertyNames()) {
                Optional<String> target = toCanonicalName(name);
                if (target.isPresent()) {
                    Object value = enumerable.getProperty(name);
                    if (value != null) {
                        legacyProperties.add(new LegacyProperty(
                            name, target.get(), value, isEnvironmentVariableStyle(name)));
                    }
                } else {
                    canonicalNames.add(normalize(canonicalPath(name)));
                }
            }
        }

        Map<String, Object> dottedAliases = new LinkedHashMap<>();
        Map<String, Object> environmentAliases = new LinkedHashMap<>();
        Set<String> aliasedTargets = new HashSet<>();
        Set<String> deprecatedNames = new LinkedHashSet<>();
        for (LegacyProperty legacyProperty : legacyProperties) {
            deprecatedNames.add(legacyProperty.legacyName());
            if (canonicalNames.contains(normalize(legacyProperty.canonicalName()))
                || !aliasedTargets.add(normalize(legacyProperty.canonicalName()))) {
                continue;
            }
            // Property sources are iterated in precedence order, so the first legacy value wins.
            if (legacyProperty.environmentVariableStyle()) {
                environmentAliases.putIfAbsent(toEnvironmentVariableName(legacyProperty.canonicalName()),
                    legacyProperty.value());
            } else {
                dottedAliases.putIfAbsent(legacyProperty.canonicalName(), legacyProperty.value());
            }
        }

        if (!dottedAliases.isEmpty()) {
            environment.getPropertySources()
                .addLast(new RelaxedMapPropertySource(PROPERTY_SOURCE_NAME, dottedAliases));
        }
        if (!environmentAliases.isEmpty()) {
            // Keep environment-variable names in the form Spring Boot's environment property mapper expects,
            // so map keys and dashed property names bind the same way as a directly configured env variable.
            environment.getPropertySources()
                .addLast(new SystemEnvironmentPropertySource(PROPERTY_SOURCE_NAME_ENVIRONMENT, environmentAliases));
        }

        if (!deprecatedNames.isEmpty()) {
            log.warn("Deprecated Eureka configuration properties are in use: {}. Use the equivalent "
                + "apiml.registry.* properties instead; the legacy eureka.* names are deprecated and will be "
                + "removed in a future release.", deprecatedNames);
        }
    }

    /**
     * Maps a legacy property name to its canonical name, or empty when the name is not a legacy registry
     * property.
     */
    static Optional<String> toCanonicalName(String propertyName) {
        String candidate = isEnvironmentVariableStyle(propertyName)
            ? propertyName.toLowerCase(Locale.ROOT).replace('_', '.')
            : propertyName;

        String canonical = replacePrefix(candidate, "eureka.instance.", "apiml.registry.instance.");
        if (canonical != null) {
            return Optional.of(canonical);
        }
        canonical = replacePrefix(candidate, "eureka.client.", "apiml.registry.client.");
        if (canonical != null) {
            return Optional.of(canonical);
        }
        canonical = replacePrefix(candidate, "eureka.server.", "apiml.registry.server.");
        if (canonical != null) {
            return Optional.of(canonical);
        }

        Matcher subService = SUB_SERVICE_LEGACY_PROPERTY.matcher(candidate);
        if (subService.matches()) {
            return Optional.of("apiml." + subService.group(1) + ".registry.instance." + subService.group(2));
        }
        return Optional.empty();
    }

    private static String replacePrefix(String propertyName, String legacyPrefix, String canonicalPrefix) {
        if (propertyName.startsWith(legacyPrefix) && propertyName.length() > legacyPrefix.length()) {
            return canonicalPrefix + propertyName.substring(legacyPrefix.length());
        }
        return null;
    }

    private static boolean isEnvironmentVariableStyle(String propertyName) {
        return propertyName.indexOf('.') < 0
            && propertyName.indexOf('_') > 0
            && ENVIRONMENT_VARIABLE_NAME.matcher(propertyName).matches();
    }

    private static String canonicalPath(String propertyName) {
        return isEnvironmentVariableStyle(propertyName)
            ? propertyName.toLowerCase(Locale.ROOT).replace('_', '.')
            : propertyName;
    }

    private static String toEnvironmentVariableName(String canonicalPropertyName) {
        return canonicalPropertyName.toUpperCase(Locale.ROOT).replace('.', '_').replace('-', '_');
    }

    /** Spring's relaxed binding equivalent: case, hyphens, underscores and dots are not significant. */
    private static String normalize(String propertyName) {
        return propertyName.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private record LegacyProperty(String legacyName, String canonicalName, Object value,
                                  boolean environmentVariableStyle) {
    }

    /**
     * Resolves canonical names through the same relaxed rules as Spring Boot's binder, so a canonical
     * {@code @Value} placeholder finds an alias created from an environment variable whose spelling does not
     * preserve camel case ({@code APIML_REGISTRY_INSTANCE_IPADDRESS} for
     * {@code apiml.registry.instance.ipAddress}).
     */
    private static final class RelaxedMapPropertySource extends MapPropertySource {

        private final Map<String, String> normalizedKeys = new HashMap<>();

        private RelaxedMapPropertySource(String name, Map<String, Object> source) {
            super(name, source);
            source.keySet().forEach(key -> normalizedKeys.putIfAbsent(normalize(key), key));
        }

        @Override
        public Object getProperty(String name) {
            Object direct = super.getProperty(name);
            if (direct != null) {
                return direct;
            }
            String key = normalizedKeys.get(normalize(name));
            return key == null ? null : super.getProperty(key);
        }

        @Override
        public boolean containsProperty(String name) {
            return getProperty(name) != null;
        }

    }

}
