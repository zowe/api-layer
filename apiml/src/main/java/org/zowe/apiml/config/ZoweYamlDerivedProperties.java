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
 * Entry point for the Java ports of the reference launcher derivations (AC 3 of #5168).
 */
final class ZoweYamlDerivedProperties {

    private ZoweYamlDerivedProperties() {
    }

    static Map<String, Object> derive(Map<String, Object> flattened, Function<String, String> environment) {
        ZoweYamlDerivationContext context = new ZoweYamlDerivationContext(flattened, environment);
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.putAll(new ZoweYamlTlsDerivation(context).derive());
        properties.putAll(new ZoweYamlCertificateDerivation(context).derive());
        properties.putAll(new ZoweYamlSecurityDerivation(context).derive());
        properties.putAll(new ZoweYamlLoggingDerivation(context).derive());
        properties.putAll(new ZoweYamlCatalogDerivation(context).derive());
        properties.putAll(new ZoweYamlGatewayDerivation(context).derive());
        properties.putAll(new ZoweYamlCachingDerivation(context).derive());
        properties.putAll(new ZoweYamlTelemetryDerivation(context).derive());
        properties.putAll(new ZoweYamlAttlsDerivation(context).derive());
        return properties;
    }

    /**
     * Sets the non-Spring JVM system properties classified {@code java} in the checked-in
     * classification file (design Q7).
     */
    static void applyJvmSystemProperties(Map<String, Object> flattened, Function<String, String> environment) {
        ZoweYamlDerivationContext context = new ZoweYamlDerivationContext(flattened, environment);
        ZoweYamlJvmSystemProperties.apply(new ZoweYamlCachingDerivation(context).systemProperties());
    }

}
