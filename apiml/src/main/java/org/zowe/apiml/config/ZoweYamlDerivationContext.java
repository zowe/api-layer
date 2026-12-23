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

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * Read-only view over the merged zowe.yaml used by the security derivations.
 *
 * <p>The merged file is flattened with Spring's YAML flattening (dot separated paths, arrays as
 * {@code key[0]}). The reference launcher receives the same values as {@code ZWE_*} environment
 * variables after zwe flattens the file with {@code _} as separator and replaces every character
 * outside {@code [a-zA-Z0-9]} with {@code _} (zowe-install-packaging {@code bin/libs/configmgr.ts}
 * {@code getZoweConfigEnv}, {@code bin/utils/ObjUtils.ts} {@code Flattener}). That normalisation is
 * applied to the paths below, so a lookup key is the reference variable name without its
 * {@code ZWE_<namespace>_} prefix.</p>
 */
final class ZoweYamlDerivationContext {

    private static final String COMPONENTS_APIML = "components.apiml.";
    private static final String COMPONENTS_GATEWAY = "components.gateway.";
    private static final String COMPONENTS_DISCOVERY = "components.discovery.";
    private static final String ZOWE = "zowe.";

    private final Map<String, String> configs = new LinkedHashMap<>();
    private final Map<String, String> gateway = new LinkedHashMap<>();
    private final Map<String, String> discovery = new LinkedHashMap<>();
    private final Map<String, String> zowe = new LinkedHashMap<>();
    private final Function<String, String> environment;

    ZoweYamlDerivationContext(Map<String, Object> flattened, Function<String, String> environment) {
        this.environment = environment;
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
            } else if (key.startsWith(ZOWE)) {
                zowe.put(sanitize(key.substring(ZOWE.length())), text);
            }
        }
    }

    static String sanitize(String key) {
        return key.replace("[", "_").replace("]", "").replaceAll("[^a-zA-Z0-9]", "_");
    }

    String configs(String key) {
        return configs.get(key);
    }

    String gateway(String key) {
        return gateway.get(key);
    }

    String discovery(String key) {
        return discovery.get(key);
    }

    String zowe(String key) {
        return zowe.get(key);
    }

    String env(String name) {
        return environment == null ? null : environment.apply(name);
    }

    boolean attlsServer() {
        // apiml-common-scripts.sh:135-137
        return "true".equals(zowe("network_server_tls_attls"));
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
