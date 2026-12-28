/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.extension;

import org.apache.commons.lang3.StringUtils;
import org.springframework.core.env.Environment;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static java.util.Collections.emptyList;

public class ZoweRuntimeEnvironment {

    static final String INSTALLED_EXTENSIONS_ENV = "ZWE_INSTALLED_COMPONENTS";
    static final String ENABLED_EXTENSIONS_ENV = "ZWE_ENABLED_COMPONENTS";

    static final String WORKSPACE_DIR_ENV = "ZWE_zowe_workspaceDirectory";
    static final String WORKSPACE_DIR_PROPERTY = "zowe.workspaceDirectory";
    static final String COMPONENTS_APP_SERVER_DIR_ENV = "ZWE_components_app_server_pluginsDir";
    static final String COMPONENTS_APP_SERVER_DIR_PROPERTY = "components.app-server.pluginsDir";
    static final String PLUGINS_DIR_ENV = "ZWED_pluginsDir";
    static final String EXTENSION_DIR_ENV = "ZWE_zowe_extensionDirectory";
    static final String EXTENSION_DIR_PROPERTY = "zowe.extensionDirectory";
    static final String PRIVATE_WORKSPACE_ENV = "ZWE_PRIVATE_WORKSPACE_ENV_DIR";

    private final Environment springEnvironment;
    private final Map<String, String> env;

    public ZoweRuntimeEnvironment() {
        this(null, null);
    }

    public ZoweRuntimeEnvironment(Environment springEnvironment) {
        this(springEnvironment, null);
    }

    ZoweRuntimeEnvironment(Environment springEnvironment, Map<String, String> env) {
        this.springEnvironment = springEnvironment;
        this.env = env;
    }

    public static ZoweRuntimeEnvironment defaultEnv() {
        return new ZoweRuntimeEnvironment();
    }

    Environment getSpringEnvironment() {
        return springEnvironment;
    }

    ZoweRuntimeEnvironment withSpringEnvironment(Environment springEnvironment) {
        return springEnvironment == null ? this : new ZoweRuntimeEnvironment(springEnvironment, this.env);
    }

    Optional<String> getPluginsDir() {
        String pluginsDir = getEnv(PLUGINS_DIR_ENV);
        String componentsAppServerPluginsDir = lookup(COMPONENTS_APP_SERVER_DIR_PROPERTY, COMPONENTS_APP_SERVER_DIR_ENV);
        String workspaceDir = lookup(WORKSPACE_DIR_PROPERTY, WORKSPACE_DIR_ENV);

        if (StringUtils.isNotEmpty(pluginsDir)) {
            return Optional.of(pluginsDir);
        } else if (StringUtils.isNotEmpty(componentsAppServerPluginsDir)) {
            return Optional.of(componentsAppServerPluginsDir);
        } else if (StringUtils.isNotEmpty(workspaceDir)) {
            return Optional.of(workspaceDir);
        }
        return Optional.empty();
    }

    private List<String> getComponents(String envValue) {
        return Optional.ofNullable(envValue)
                .map(installed -> installed.split(","))
                .map(Arrays::asList)
                .orElse(emptyList());
    }

    List<String> getInstalledComponents() {
        return getComponents(getEnv(INSTALLED_EXTENSIONS_ENV));
    }

    List<String> getEnabledComponents() {
        return getComponents(getEnv(ENABLED_EXTENSIONS_ENV));
    }

    String getExtensionDirectory() {
        return lookup(EXTENSION_DIR_PROPERTY, EXTENSION_DIR_ENV);
    }

    String getWorkspaceDirectory() {
        return getEnv(PRIVATE_WORKSPACE_ENV);
    }

    private String lookup(String propertyKey, String envKey) {
        if (springEnvironment != null && env == null) {
            String envProperty = springEnvironment.getProperty(envKey);
            if (StringUtils.isNotEmpty(envProperty)) {
                return envProperty;
            }
        }
        String envValue = getEnv(envKey);
        if (StringUtils.isNotEmpty(envValue)) {
            return envValue;
        }
        return springEnvironment != null ? springEnvironment.getProperty(propertyKey) : null;
    }

    private String getEnv(String key) {
        return env != null ? env.get(key) : System.getenv(key);
    }
}
