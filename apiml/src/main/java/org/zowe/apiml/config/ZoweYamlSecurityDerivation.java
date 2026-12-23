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
import java.util.Locale;
import java.util.Map;

/**
 * Certificate verification, discovery credentials and certificate URL derivations.
 *
 * <p>Reference lines: {@code scripts/apiml-common-scripts.sh:94-119,156-158} and
 * {@code apiml-package/src/main/resources/bin/start.sh:510,513,572-573,576} at commit 861094c17.</p>
 */
final class ZoweYamlSecurityDerivation {

    private final ZoweYamlDerivationContext context;

    ZoweYamlSecurityDerivation(ZoweYamlDerivationContext context) {
        this.context = context;
    }

    Map<String, Object> derive() {
        // apiml-common-scripts.sh:94-105
        String verifyConfig = ZoweYamlDerivationContext
            .firstNonEmpty(context.zowe("verifyCertificates"), "STRICT")
            .toUpperCase(Locale.ROOT);
        String verify = "DISABLED".equals(verifyConfig) ? "false" : "true";
        String nonStrict = "NONSTRICT".equals(verifyConfig) ? "true" : "false";

        // apiml-common-scripts.sh:113-119
        String userId = ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_discovery_userid"),
            context.discovery("apiml_discovery_userid"));
        String password = ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_discovery_password"),
            context.discovery("apiml_discovery_password"));
        if ("false".equals(verify)) {
            userId = ZoweYamlDerivationContext.firstNonEmpty(userId, "eureka");
            password = ZoweYamlDerivationContext.firstNonEmpty(password, "password");
        }

        // apiml-common-scripts.sh:156-158
        String certificatesUrls = ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_security_x509_certificatesUrl"),
            context.gateway("apiml_security_x509_certificatesUrl"),
            context.internalProtocol() + "://" + context.hostname() + ":" + context.gatewayPort()
                + "/gateway/certificates");
        certificatesUrls = ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_security_x509_certificatesUrls"),
            context.gateway("apiml_security_x509_certificatesUrls"),
            certificatesUrls);

        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("apiml.security.ssl.verifySslCertificatesOfServices", verify); // start.sh:573
        properties.put("apiml.security.ssl.nonStrictVerifySslCertificatesOfServices", nonStrict); // start.sh:572
        properties.put("apiml.discovery.userid", ZoweYamlDerivationContext.orEmpty(userId)); // start.sh:513
        properties.put("apiml.discovery.password", ZoweYamlDerivationContext.orEmpty(password)); // start.sh:510
        properties.put("apiml.security.x509.certificatesUrls", certificatesUrls); // start.sh:576
        return properties;
    }

}
