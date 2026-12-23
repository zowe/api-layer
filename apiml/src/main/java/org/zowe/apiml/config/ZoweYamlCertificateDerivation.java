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

/**
 * Keystore, truststore and RACF keyring derivations from the reference launcher.
 *
 * <p>Reference lines: {@code scripts/apiml-common-scripts.sh:240-277} and
 * {@code apiml-package/src/main/resources/bin/start.sh:592-601,637-645} at commit 861094c17.</p>
 */
final class ZoweYamlCertificateDerivation {

    private final ZoweYamlDerivationContext context;

    ZoweYamlCertificateDerivation(ZoweYamlDerivationContext context) {
        this.context = context;
    }

    Map<String, Object> derive() {
        // apiml-common-scripts.sh:240-249
        String keystoreType = ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("certificate_keystore_type"),
            context.zowe("certificate_keystore_type"),
            "PKCS12");
        String keystorePassword = ZoweYamlDerivationContext.orEmpty(ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("certificate_keystore_password"),
            context.zowe("certificate_keystore_password")));
        String keyAlias = ZoweYamlDerivationContext.orEmpty(ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("certificate_keystore_alias"),
            context.zowe("certificate_keystore_alias")));
        String keyPassword = ZoweYamlDerivationContext.orEmpty(ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("certificate_key_password"),
            context.zowe("certificate_key_password"),
            keystorePassword));
        String truststoreType = ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("certificate_truststore_type"),
            context.zowe("certificate_truststore_type"),
            "PKCS12");
        String truststorePassword = ZoweYamlDerivationContext.orEmpty(ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("certificate_truststore_password"),
            context.zowe("certificate_truststore_password")));
        String keystoreLocation = ZoweYamlDerivationContext.orEmpty(ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("certificate_keystore_file"),
            context.zowe("certificate_keystore_file")));
        String truststoreLocation = ZoweYamlDerivationContext.orEmpty(ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("certificate_truststore_file"),
            context.zowe("certificate_truststore_file")));

        // apiml-common-scripts.sh:252-259
        String clientKeyAlias = ZoweYamlDerivationContext.orEmpty(ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_service_ssl_key_alias"),
            context.configs("apiml_service_ssl_keystore_alias"),
            context.zowe("certificate_keystore_clientCertificateAlias"),
            keyAlias));
        String clientKeystoreType = ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_service_ssl_key_store_type"),
            context.configs("apiml_service_ssl_keystore_type"),
            keystoreType);
        String clientKeystorePassword = ZoweYamlDerivationContext.orEmpty(ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_service_ssl_key_store_password"),
            context.configs("apiml_service_ssl_keystore_password"),
            keystorePassword));
        String clientKeyPassword = ZoweYamlDerivationContext.orEmpty(ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_service_ssl_key_password"),
            keyPassword));
        String clientKeystoreLocation = ZoweYamlDerivationContext.orEmpty(ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_service_ssl_key_store"),
            context.configs("apiml_service_ssl_keystore_file"),
            keystoreLocation));
        String clientTruststoreType = ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_service_ssl_trust_store_type"),
            context.configs("apiml_service_ssl_truststore_type"),
            truststoreType);
        String clientTruststorePassword = ZoweYamlDerivationContext.orEmpty(ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_service_ssl_trust_store_password"),
            context.configs("apiml_service_ssl_truststore_password"),
            truststorePassword));
        String clientTruststoreLocation = ZoweYamlDerivationContext.orEmpty(ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_service_ssl_trust_store"),
            context.configs("apiml_service_ssl_truststore_file"),
            truststoreLocation));
        String trustStoreRequired = ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_service_ssl_trust_store_required"),
            "false");

        // apiml-common-scripts.sh:262-277
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("server.ssl.keyStoreType", keystoreType); // start.sh:641
        properties.put("server.ssl.keyStore", rewriteKeyring(keystoreLocation, keystoreType)); // start.sh:639
        properties.put("server.ssl.keyStorePassword", keystorePassword); // start.sh:640
        properties.put("server.ssl.keyAlias", keyAlias); // start.sh:637
        properties.put("server.ssl.keyPassword", keyPassword); // start.sh:638
        properties.put("server.ssl.trustStoreType", truststoreType); // start.sh:645
        properties.put("server.ssl.trustStore", rewriteKeyring(truststoreLocation, keystoreType)); // start.sh:643
        properties.put("server.ssl.trustStorePassword", truststorePassword); // start.sh:644

        properties.put("apiml.service.ssl.key-alias", clientKeyAlias); // start.sh:592
        properties.put("apiml.service.ssl.key-store-type", clientKeystoreType); // start.sh:595
        properties.put("apiml.service.ssl.key-store-password", clientKeystorePassword); // start.sh:594
        properties.put("apiml.service.ssl.key-password", clientKeyPassword); // start.sh:593
        properties.put("apiml.service.ssl.key-store", // start.sh:596
            rewriteKeyring(clientKeystoreLocation, keystoreType));
        properties.put("apiml.service.ssl.trust-store-type", clientTruststoreType); // start.sh:599
        properties.put("apiml.service.ssl.trust-store-password", clientTruststorePassword); // start.sh:598
        properties.put("apiml.service.ssl.trust-store", // start.sh:600
            rewriteKeyring(clientTruststoreLocation, keystoreType));
        properties.put("apiml.service.ssl.trust-store-required", trustStoreRequired); // start.sh:601
        return properties;
    }

    /**
     * The reference condition uses the server keystore type for all four locations
     * (apiml-common-scripts.sh:262-277).
     */
    static String rewriteKeyring(String location, String keystoreType) {
        String target;
        if ("JCERACFKS".equals(keystoreType)) {
            target = "safkeyringjce://";
        } else if ("JCECCARACFKS".equals(keystoreType)) {
            target = "safkeyringjcecca://";
        } else if ("JCEHYBRIDRACFKS".equals(keystoreType)) {
            target = "safkeyringjcehybrid://";
        } else {
            return location;
        }
        return location.replace("safkeyring://", target);
    }

}
