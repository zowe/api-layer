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

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.logging.DeferredLogFactory;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.io.FileSystemResource;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * Reads the merged zowe.yaml produced by zwe and adds its configuration as Spring property sources.
 *
 * <p>Runs before {@code ConfigDataEnvironmentPostProcessor} so a profile activated in the merged
 * file selects the profile-specific {@code application-*.yml} documents. The sources are placed
 * directly after {@code systemEnvironment}: below command line arguments, system properties and
 * environment variables, and above the packaged {@code application.yml} defaults.</p>
 *
 * <p>The {@code components.apiml} subtree is the supported namespace. The legacy component
 * namespaces ({@code components.gateway}, {@code components.discovery},
 * {@code components.caching-service} and {@code components.api-catalog}) are lower-priority
 * sources and log one deprecation warning per key that actually supplies a value.</p>
 *
 * <p>This post-processor runs before {@code LoggingApplicationListener} initializes the logging
 * system, so a logger obtained here would silently drop every message. Spring Boot therefore
 * injects a {@link DeferredLogFactory} (constructor injection, the documented way for
 * {@code EnvironmentPostProcessor}s registered in {@code META-INF/spring.factories}): the
 * messages are recorded and replayed once logging is initialized.</p>
 */
public class ZoweYamlEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    public static final String HA_CONFIG_VARIABLE = "ZWE_HA_INSTANCE_CONFIG";
    public static final String CLI_CONFIG_VARIABLE = "ZWE_CLI_PARAMETER_CONFIG";

    static final String COMPONENTS = "components.";
    static final String COMPONENTS_APIML = "components.apiml";
    static final String APIML_PREFIX = COMPONENTS_APIML + ".";
    static final String COMPONENTS_APIML_SOURCE = "zoweYaml:components.apiml";
    static final List<String> LEGACY_NAMESPACES = List.of("gateway", "discovery", "caching-service", "api-catalog");
    static final String SYSTEM_ENVIRONMENT_SOURCE = "systemEnvironment";

    private static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 5;

    private final Log log;
    private final UnaryOperator<String> environmentVariableLookup;
    private final ZoweYamlKeyAliases keyAliases;

    /**
     * Constructor Spring Boot uses when the post-processor is loaded from
     * {@code META-INF/spring.factories}: the log defers every message until the logging
     * system is initialized. This is the only public constructor on purpose - Spring Boot
     * picks a constructor by parameter count and would otherwise be free to fall back to a
     * no-argument constructor whose logger drops every message.
     */
    public ZoweYamlEnvironmentPostProcessor(DeferredLogFactory deferredLogFactory) {
        this(deferredLogFactory.getLog(ZoweYamlEnvironmentPostProcessor.class));
    }

    private ZoweYamlEnvironmentPostProcessor(Log log) {
        this(log, System::getenv, ZoweYamlKeyAliases.load());
    }

    ZoweYamlEnvironmentPostProcessor(DeferredLogFactory deferredLogFactory,
                                     UnaryOperator<String> environmentVariableLookup,
                                     ZoweYamlKeyAliases keyAliases) {
        this(deferredLogFactory.getLog(ZoweYamlEnvironmentPostProcessor.class),
            environmentVariableLookup, keyAliases);
    }

    ZoweYamlEnvironmentPostProcessor(UnaryOperator<String> environmentVariableLookup) {
        this(logForDirectUse(), environmentVariableLookup, ZoweYamlKeyAliases.load());
    }

    ZoweYamlEnvironmentPostProcessor(UnaryOperator<String> environmentVariableLookup, ZoweYamlKeyAliases keyAliases) {
        this(logForDirectUse(), environmentVariableLookup, keyAliases);
    }

    ZoweYamlEnvironmentPostProcessor(Log log, UnaryOperator<String> environmentVariableLookup,
                                     ZoweYamlKeyAliases keyAliases) {
        this.log = log;
        this.environmentVariableLookup = environmentVariableLookup;
        this.keyAliases = keyAliases;
    }

    private static Log logForDirectUse() {
        return LogFactory.getLog(ZoweYamlEnvironmentPostProcessor.class);
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String variableName = null;
        String variableValue = null;
        String haValue = trimToNull(environmentVariableLookup.apply(HA_CONFIG_VARIABLE));
        if (haValue != null) {
            variableName = HA_CONFIG_VARIABLE;
            variableValue = haValue;
        } else {
            String cliValue = trimToNull(environmentVariableLookup.apply(CLI_CONFIG_VARIABLE));
            if (cliValue != null) {
                variableName = CLI_CONFIG_VARIABLE;
                variableValue = cliValue;
            }
        }
        if (variableName == null) {
            return;
        }

        Path configPath = resolveConfigPath(variableName, variableValue);
        if (configPath == null) {
            return;
        }

        Map<String, Object> flattened;
        try {
            flattened = readYaml(configPath);
        } catch (RuntimeException e) {
            log.warn("Cannot parse merged zowe.yaml from " + variableName + "=" + variableValue + ": "
                + e.getMessage() + ". No configuration loaded, startup continues.");
            return;
        }

        validateNoUnresolvedTemplates(flattened);

        Map<String, Object> componentsApiml = subtree(flattened, APIML_PREFIX);
        Map<String, Object> primary = buildComponentsApimlProperties(componentsApiml);
        // Legacy namespace keys are suppressed only by explicit components.apiml keys, never by
        // derived defaults, so a legacy-only key still lands in its namespace source and warns once.
        Set<String> supplied = new HashSet<>(primary.keySet());
        primary.putAll(ZoweYamlDerivedProperties.derive(flattened, environmentVariableLookup));
        ZoweYamlDerivedProperties.applyJvmSystemProperties(flattened, environmentVariableLookup);
        Map<String, Map<String, Object>> legacyProperties = buildLegacyProperties(flattened, supplied);

        String anchor = SYSTEM_ENVIRONMENT_SOURCE;
        if (!primary.isEmpty()) {
            addSourceAfter(environment, anchor, COMPONENTS_APIML_SOURCE, primary);
            anchor = COMPONENTS_APIML_SOURCE;
        }
        for (Map.Entry<String, Map<String, Object>> entry : legacyProperties.entrySet()) {
            String sourceName = "zoweYaml:components." + entry.getKey();
            addSourceAfter(environment, anchor, sourceName, entry.getValue());
            anchor = sourceName;
        }

        log.info("Loaded merged zowe.yaml from " + configPath + ": " + componentsApiml.size()
            + " keys under components.apiml");
    }

    private Path resolveConfigPath(String variableName, String value) {
        if (value.contains("FILE(") || value.contains("PARMLIB(") || value.contains(":")) {
            warnUnreadablePath(variableName, value, "not a plain file path");
            return null;
        }
        Path path;
        try {
            path = Path.of(value);
        } catch (InvalidPathException e) {
            warnUnreadablePath(variableName, value, "not a valid file path");
            return null;
        }
        if (!Files.isRegularFile(path) || !Files.isReadable(path)) {
            warnUnreadablePath(variableName, value, "the file does not exist or is not readable");
            return null;
        }
        return path;
    }

    private void warnUnreadablePath(String variableName, String value, String reason) {
        log.warn("Cannot load merged zowe.yaml from " + variableName + "=" + value + ": " + reason
            + ". No configuration loaded, startup continues.");
    }

    private Map<String, Object> readYaml(Path configPath) {
        YamlPropertiesFactoryBean factory = new YamlPropertiesFactoryBean();
        factory.setResources(new FileSystemResource(configPath));
        Properties properties = factory.getObject();
        Map<String, Object> flattened = new LinkedHashMap<>();
        if (properties != null) {
            for (Map.Entry<Object, Object> entry : properties.entrySet()) {
                Object value = entry.getValue();
                flattened.put(String.valueOf(entry.getKey()), value == null ? null : String.valueOf(value));
            }
        }
        return flattened;
    }

    private void validateNoUnresolvedTemplates(Map<String, Object> flattened) {
        List<String> prefixes = new ArrayList<>();
        prefixes.add(APIML_PREFIX);
        for (String namespace : LEGACY_NAMESPACES) {
            prefixes.add(COMPONENTS + namespace + ".");
        }
        for (Map.Entry<String, Object> entry : flattened.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (value == null || !String.valueOf(value).contains("${{")) {
                continue;
            }
            for (String prefix : prefixes) {
                if (key.startsWith(prefix)) {
                    throw new IllegalStateException("Unresolved template in configuration key " + key
                        + ": configmgr must resolve the template in the merged zowe.yaml before API ML starts");
                }
            }
        }
    }

    private Map<String, Object> buildComponentsApimlProperties(Map<String, Object> componentsApiml) {
        Map<String, Object> properties = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : componentsApiml.entrySet()) {
            addProperty(properties, entry.getKey(), entry.getValue());
        }
        List<ZoweYamlKeyAliases.Alias> aliases = keyAliases.aliasesForNamespace(ZoweYamlKeyAliases.CONFIGS_NAMESPACE);
        Set<String> warnedDeprecatedKeys = new HashSet<>();
        for (ZoweYamlKeyAliases.Alias alias : aliases) {
            if (!componentsApiml.containsKey(alias.sourceKey()) || properties.containsKey(alias.springKey())) {
                continue;
            }
            addProperty(properties, alias.springKey(), componentsApiml.get(alias.sourceKey()));
            if (alias.deprecated() && warnedDeprecatedKeys.add(alias.sourceKey())) {
                log.warn("Deprecated configuration key components.apiml." + alias.sourceKey()
                    + " is used; move it to components.apiml." + alias.replacementKey());
            }
        }
        return properties;
    }

    private Map<String, Map<String, Object>> buildLegacyProperties(Map<String, Object> flattened, Set<String> supplied) {
        Map<String, Map<String, Object>> result = new LinkedHashMap<>();
        for (String namespace : LEGACY_NAMESPACES) {
            Map<String, Object> subtree = subtree(flattened, COMPONENTS + namespace + ".");
            if (subtree.isEmpty()) {
                continue;
            }
            Map<String, Object> properties = legacyNamespaceProperties(namespace, subtree, supplied);
            if (!properties.isEmpty()) {
                result.put(namespace, properties);
            }
        }
        return result;
    }

    private Map<String, Object> legacyNamespaceProperties(String namespace, Map<String, Object> subtree,
                                                          Set<String> supplied) {
        Map<String, Object> properties = new LinkedHashMap<>();
        Set<String> warnedPaths = new HashSet<>();
        for (Map.Entry<String, Object> entry : subtree.entrySet()) {
            String path = entry.getKey();
            if (applyLegacyEntry(namespace, path, entry.getValue(), supplied, properties) && warnedPaths.add(path)) {
                log.warn("Deprecated configuration key components." + namespace + "." + path
                    + " is used; move it to components.apiml." + path);
            }
        }
        return properties;
    }

    private boolean applyLegacyEntry(String namespace, String path, Object value, Set<String> supplied,
                                     Map<String, Object> properties) {
        Set<String> mapped = keyAliases.legacySpringKeysFor(namespace, path);
        List<String> targets = mapped.isEmpty() ? List.of(path) : new ArrayList<>(mapped);
        boolean suppliedByKey = false;
        for (String target : targets) {
            if (!isLegacyTargetAvailable(namespace, target, supplied)) {
                continue;
            }
            properties.put(target, value);
            supplied.add(target);
            suppliedByKey = true;
        }
        return suppliedByKey;
    }

    private boolean isLegacyTargetAvailable(String namespace, String target, Set<String> supplied) {
        Set<String> owners = keyAliases.legacyNamespacesForSpringKey(target);
        boolean readableByNamespace = owners.isEmpty() || owners.contains(namespace);
        return readableByNamespace && !supplied.contains(target);
    }

    private Map<String, Object> subtree(Map<String, Object> flattened, String prefix) {
        Map<String, Object> subtree = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : flattened.entrySet()) {
            if (entry.getKey().startsWith(prefix)) {
                subtree.put(entry.getKey().substring(prefix.length()), entry.getValue());
            }
        }
        return subtree;
    }

    private void addProperty(Map<String, Object> properties, String springKey, Object value) {
        properties.putIfAbsent(springKey, value);
    }

    private void addSourceAfter(ConfigurableEnvironment environment, String anchor,
                                String name, Map<String, Object> properties) {
        MutablePropertySources sources = environment.getPropertySources();
        MapPropertySource propertySource = new MapPropertySource(name, properties);
        if (sources.contains(anchor)) {
            sources.addAfter(anchor, propertySource);
        } else if (sources.contains(SYSTEM_ENVIRONMENT_SOURCE)) {
            sources.addAfter(SYSTEM_ENVIRONMENT_SOURCE, propertySource);
        } else if (sources.contains("systemProperties")) {
            sources.addAfter("systemProperties", propertySource);
        } else {
            sources.addLast(propertySource);
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

}
