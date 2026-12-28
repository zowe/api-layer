/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.oidc;

import lombok.experimental.UtilityClass;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Resolves configured OIDC client provider identifiers from Spring configuration,
 * falling back to deprecated {@code ZWE_*} environment variables.
 */
@Slf4j
@UtilityClass
public class OidcUtils {

    private static final String OAUTH2_CLIENT_PREFIX = "spring.security.oauth2.client";
    private static final String CONFIGS_PREFIX = "ZWE_configs_spring_security_oauth2_client_";
    private static final String LEGACY_GATEWAY_PREFIX = "ZWE_components_gateway_spring_security_oauth2_client_";

    public List<String> getOidcProvider() {
        return getOidcProvider(null, System.getenv());
    }

    public List<String> getOidcProvider(Environment environment) {
        return getOidcProvider(environment, System.getenv());
    }

    List<String> getOidcProvider(Environment environment, Map<String, String> env) {
        Set<String> providers = new TreeSet<>();
        addProvidersFromEnvironment(environment, providers);
        addProvidersFromEnvPrefix(env, CONFIGS_PREFIX, providers,
            "Deprecated environment configuration ZWE_configs_spring_security_oauth2_client_* is used; "
                + "configure spring.security.oauth2.client.* in zowe.yaml under components.apiml instead.");
        addProvidersFromEnvPrefix(env, LEGACY_GATEWAY_PREFIX, providers,
            "Deprecated environment configuration ZWE_components_gateway_spring_security_oauth2_client_* is used; "
                + "configure spring.security.oauth2.client.* in zowe.yaml under components.apiml instead.");
        return List.copyOf(providers);
    }

    private void addProvidersFromEnvironment(Environment environment, Set<String> providers) {
        if (environment == null) {
            return;
        }
        Binder binder = Binder.get(environment);
        addBoundKeys(binder, OAUTH2_CLIENT_PREFIX + ".registration", providers);
        addBoundKeys(binder, OAUTH2_CLIENT_PREFIX + ".provider", providers);
    }

    private void addBoundKeys(Binder binder, String prefix, Set<String> providers) {
        try {
            binder.bind(prefix, Bindable.mapOf(String.class, Object.class))
                .ifBound(map -> map.keySet().stream()
                    .filter(StringUtils::isNotBlank)
                    .forEach(providers::add));
        } catch (BindException e) {
            log.debug("Ignoring non-map OIDC client property under {}", prefix, e);
        }
    }

    private void addProvidersFromEnvPrefix(Map<String, String> env, String prefix,
                                           Set<String> providers, String deprecationWarning) {
        if (env == null || env.isEmpty()) {
            return;
        }
        boolean matched = false;
        for (String key : env.keySet()) {
            if (key == null || !key.startsWith(prefix)) {
                continue;
            }
            String[] parts = key.substring(prefix.length()).split("_");
            if (parts.length > 2 && ("registration".equals(parts[0]) || "provider".equals(parts[0]))
                && StringUtils.isNotBlank(parts[1])) {
                providers.add(parts[1]);
                matched = true;
            }
        }
        if (matched) {
            log.warn(deprecationWarning);
        }
    }

}
