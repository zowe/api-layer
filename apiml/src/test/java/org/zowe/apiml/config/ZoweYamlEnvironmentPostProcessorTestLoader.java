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

import org.springframework.boot.logging.DeferredLogFactory;

/**
 * Test-only {@code EnvironmentPostProcessor} registered in the test
 * {@code META-INF/spring.factories} so a test can run the production loader through the
 * real Spring Boot startup (SpringFactories lookup, listener order, logging lifecycle).
 *
 * <p>The only difference from the production class is where the merged zowe.yaml path comes
 * from: an environment variable cannot be set inside the test JVM, so this loader reads the
 * path from a system property. Without that property it behaves exactly like the production
 * class with no {@code ZWE_*} configuration variable set (it adds nothing).</p>
 */
class ZoweYamlEnvironmentPostProcessorTestLoader extends ZoweYamlEnvironmentPostProcessor {

    static final String CONFIG_SYSTEM_PROPERTY = "zowe.yaml.loader.test.config";

    ZoweYamlEnvironmentPostProcessorTestLoader(DeferredLogFactory deferredLogFactory) {
        super(deferredLogFactory, variable -> CLI_CONFIG_VARIABLE.equals(variable)
            ? System.getProperty(CONFIG_SYSTEM_PROPERTY)
            : System.getenv(variable), ZoweYamlKeyAliases.load());
    }

}
