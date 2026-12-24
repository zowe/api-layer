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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * Read-only view over the merged zowe.yaml used by the derivations.
 *
 * <p>The merged file is flattened with Spring's YAML flattening (dot separated paths, arrays as
 * {@code key[0]}). The reference launcher receives the same values as {@code ZWE_*} environment
 * variables after zwe flattens the file with {@code _} as separator and replaces every character
 * outside {@code [a-zA-Z0-9]} with {@code _} (zowe-install-packaging {@code bin/libs/configmgr.ts}
 * {@code getZoweConfigEnv}, {@code bin/utils/ObjUtils.ts} {@code Flattener}). That normalisation is
 * applied to the paths below, so a lookup key is the reference variable name without its
 * {@code ZWE_<namespace>_} prefix.</p>
 *
 * <p>Environment reads are limited to the checked-in runtime allowlist (design Q8); see
 * {@link ZoweYamlRuntimeEnvironmentAllowlist}.</p>
 */
final class ZoweYamlDerivationContext {

    private static final Logger LOG = LoggerFactory.getLogger(ZoweYamlDerivationContext.class);

    private static final String COMPONENTS_APIML = "components.apiml.";
    private static final String COMPONENTS_GATEWAY = "components.gateway.";
    private static final String COMPONENTS_DISCOVERY = "components.discovery.";
    private static final String COMPONENTS_CACHING_SERVICE = "components.caching-service.";
    private static final String COMPONENTS_API_CATALOG = "components.api-catalog.";
    private static final String ZOWE_PREFIX = "zowe.";
    private static final String ZOSMF_PREFIX = "zOSMF.";

    private final Map<String, String> configs = new LinkedHashMap<>();
    private final Map<String, String> gateway = new LinkedHashMap<>();
    private final Map<String, String> discovery = new LinkedHashMap<>();
    private final Map<String, String> cachingService = new LinkedHashMap<>();
    private final Map<String, String> apiCatalog = new LinkedHashMap<>();
    private final Map<String, String> zowe = new LinkedHashMap<>();
    private final Map<String, String> zosmf = new LinkedHashMap<>();
    private final UnaryOperator<String> environment;
    private final ZoweYamlRuntimeEnvironmentAllowlist envAllowlist;
    private final UnaryOperator<String> systemProperties;

    ZoweYamlDerivationContext(Map<String, Object> flattened, UnaryOperator<String> environment) {
        this(flattened, environment, ZoweYamlRuntimeEnvironmentAllowlist.get());
    }

    ZoweYamlDerivationContext(Map<String, Object> flattened, UnaryOperator<String> environment,
                              ZoweYamlRuntimeEnvironmentAllowlist envAllowlist) {
        this(flattened, environment, envAllowlist, System::getProperty);
    }

    ZoweYamlDerivationContext(Map<String, Object> flattened, UnaryOperator<String> environment,
                              ZoweYamlRuntimeEnvironmentAllowlist envAllowlist,
                              UnaryOperator<String> systemProperties) {
        this.environment = environment;
        this.envAllowlist = envAllowlist;
        this.systemProperties = systemProperties;
        if (flattened == null) {
            return;
        }
        for (Map.Entry<String, Object> entry : flattened.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (key == null || value == null) {
                continue;
            }
            String text = String.valueOf(value);
            if (key.startsWith(COMPONENTS_APIML)) {
                configs.put(sanitize(key.substring(COMPONENTS_APIML.length())), text);
            } else if (key.startsWith(COMPONENTS_GATEWAY)) {
                gateway.put(sanitize(key.substring(COMPONENTS_GATEWAY.length())), text);
            } else if (key.startsWith(COMPONENTS_DISCOVERY)) {
                discovery.put(sanitize(key.substring(COMPONENTS_DISCOVERY.length())), text);
            } else if (key.startsWith(COMPONENTS_CACHING_SERVICE)) {
                cachingService.put(sanitize(key.substring(COMPONENTS_CACHING_SERVICE.length())), text);
            } else if (key.startsWith(COMPONENTS_API_CATALOG)) {
                apiCatalog.put(sanitize(key.substring(COMPONENTS_API_CATALOG.length())), text);
            } else if (key.startsWith(ZOWE_PREFIX)) {
                zowe.put(sanitize(key.substring(ZOWE_PREFIX.length())), text);
            } else if (key.startsWith(ZOSMF_PREFIX)) {
                zosmf.put(sanitize(key.substring(ZOSMF_PREFIX.length())), text);
            }
        }
    }

    static String sanitize(String key) {
        return key.replace("[", "_").replace("]", "").replaceAll("[^a-zA-Z0-9]", "_");
    }

    String configs(String key) {
        return configs.get(key);
    }

    /**
     * Spring's YAML flattening emits only {@code key[n]} entries for lists, while zwe's
     * Flattener also emits the comma-joined value under {@code key}. Rebuild the joined
     * value from the indexed entries when the direct key is absent.
     */
    String configsList(String key) {
        return joinedList(configs, key);
    }

    String zoweList(String key) {
        return joinedList(zowe, key);
    }

    private static String joinedList(Map<String, String> map, String key) {
        String direct = map.get(key);
        if (direct != null) {
            return direct;
        }
        String prefix = key + "_";
        Map<Integer, String> indexed = new java.util.TreeMap<>();
        for (Map.Entry<String, String> entry : map.entrySet()) {
            String candidate = entry.getKey();
            if (!candidate.startsWith(prefix)) {
                continue;
            }
            String suffix = candidate.substring(prefix.length());
            if (suffix.matches("\\d+")) {
                indexed.put(Integer.parseInt(suffix), entry.getValue());
            }
        }
        if (indexed.isEmpty()) {
            return null;
        }
        return String.join(",", indexed.values());
    }

    String gateway(String key) {
        return gateway.get(key);
    }

    String gatewayList(String key) {
        return joinedList(gateway, key);
    }

    String discovery(String key) {
        return discovery.get(key);
    }

    String cachingService(String key) {
        return cachingService.get(key);
    }

    String apiCatalog(String key) {
        return apiCatalog.get(key);
    }

    String zowe(String key) {
        return zowe.get(key);
    }

    String zosmf(String key) {
        return zosmf.get(key);
    }

    String env(String name) {
        if (environment == null || name == null) {
            return null;
        }
        if (!envAllowlist.isAllowed(name)) {
            LOG.warn("Ignoring environment variable {}: it is not in the runtime environment allowlist {}",
                name, ZoweYamlRuntimeEnvironmentAllowlist.RESOURCE);
            return null;
        }
        return environment.apply(name);
    }

    boolean attlsServer() {
        // apiml-common-scripts.sh:135-137
        return "true".equals(zowe("network_server_tls_attls"));
    }

    /**
     * z/OS detection. The reference launcher probes {@code uname} = {@code OS/390}
     * ({@code start.sh:174-177}); the JVM on z/OS reports {@code os.name} {@code z/OS}
     * (same rule as {@code ZosSystemInformation.isRunningOnZos}).
     */
    boolean zos() {
        return "z/OS".equals(systemProperties.apply("os.name"));
    }

    boolean attlsClient() {
        // apiml-common-scripts.sh:138-140
        return "true".equals(zowe("network_client_tls_attls"));
    }

    String internalProtocol() {
        // apiml-common-scripts.sh:145-151
        return attlsClient() ? "http" : "https";
    }

    String hostname() {
        // ZWE_haInstance_hostname is computed by zwe at runtime (Q8); default from the scripts.
        return firstNonEmpty(env("ZWE_haInstance_hostname"), "localhost");
    }

    String gatewayPort() {
        // apiml-common-scripts.sh:156-158, start.sh:541/552/569/570/578
        return firstNonEmpty(gateway("port"), "7554");
    }

    String discoveryPort() {
        // apiml-common-scripts.sh:146
        return firstNonEmpty(discovery("port"), "7553");
    }

    /**
     * Shell {@code :-} semantics: null and the empty string are unset.
     */
    static String firstNonEmpty(String... values) {
        for (String value : values) {
            if (value != null && !value.isEmpty()) {
                return value;
            }
        }
        return null;
    }

    static String orEmpty(String value) {
        return value == null ? "" : value;
    }

}
