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
import java.util.regex.Pattern;

/**
 * TLS protocol limits and cipher derivations from the reference launcher.
 *
 * <p>Reference lines: {@code scripts/apiml-common-scripts.sh:188-235} and
 * {@code apiml-package/src/main/resources/bin/start.sh:590-591,597,634-635,642} at
 * commit 861094c17.</p>
 */
final class ZoweYamlTlsDerivation {

    static final String DEFAULT_CIPHERS = "TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384,"
        + "TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256,"
        + "TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384,"
        + "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256,"
        + "TLS_DHE_RSA_WITH_AES_256_GCM_SHA384,"
        + "TLS_DHE_DSS_WITH_AES_256_GCM_SHA384,"
        + "TLS_DHE_RSA_WITH_AES_128_GCM_SHA256,"
        + "TLS_DHE_DSS_WITH_AES_128_GCM_SHA256,"
        + "TLS_ECDH_ECDSA_WITH_AES_256_GCM_SHA384,"
        + "TLS_ECDH_RSA_WITH_AES_256_GCM_SHA384,"
        + "TLS_ECDH_ECDSA_WITH_AES_128_GCM_SHA256,"
        + "TLS_ECDH_RSA_WITH_AES_128_GCM_SHA256,"
        + "TLS_RSA_WITH_AES_256_GCM_SHA384,"
        + "TLS_RSA_WITH_AES_128_GCM_SHA256,"
        + "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA256,"
        + "TLS_ECDHE_ECDSA_WITH_AES_128_CBC_SHA256,"
        + "TLS_ECDHE_ECDSA_WITH_AES_256_CBC_SHA384,"
        + "TLS_AES_128_GCM_SHA256,"
        + "TLS_AES_256_GCM_SHA384,"
        + "TLS_RSA_WITH_AES_256_CBC_SHA256,"
        + "TLS_RSA_WITH_AES_128_CBC_SHA256,"
        + "TLS_RSA_WITH_AES_256_CBC_SHA,"
        + "TLS_RSA_WITH_AES_128_CBC_SHA,"
        + "TLS_EMPTY_RENEGOTIATION_INFO_SCSV"; // apiml-common-scripts.sh:226

    private static final String SERVER_PROTOCOL = "TLS"; // apiml-common-scripts.sh:228
    private static final String DEFAULT_TLS_VERSION = "TLSv1.3";

    private final ZoweYamlDerivationContext context;

    ZoweYamlTlsDerivation(ZoweYamlDerivationContext context) {
        this.context = context;
    }

    Map<String, Object> derive() {
        String serverProtocols = serverEnabledProtocols();
        String clientProtocols = clientEnabledProtocols(serverProtocols);
        String serverCiphers = serverCiphers();
        String clientCiphers = clientCiphers(serverCiphers);

        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("server.ssl.protocol", SERVER_PROTOCOL); // start.sh:642
        properties.put("apiml.service.ssl.protocol", // start.sh:597
            ZoweYamlDerivationContext.firstNonEmpty(context.configs("apiml_service_ssl_protocol"), SERVER_PROTOCOL));
        properties.put("server.ssl.enabled-protocols", serverProtocols); // start.sh:635
        properties.put("apiml.service.ssl.enabled-protocols", // start.sh:591
            ZoweYamlDerivationContext.firstNonEmpty(
                context.configs("apiml_service_ssl_enabled_protocols"), clientProtocols));
        properties.put("server.ssl.ciphers", serverCiphers); // start.sh:634
        properties.put("apiml.service.ssl.ciphers", // start.sh:590
            ZoweYamlDerivationContext.firstNonEmpty(context.configs("apiml_service_ssl_ciphers"), clientCiphers));
        return properties;
    }

    String serverEnabledProtocols() {
        // apiml-common-scripts.sh:229-230
        String result = enabledProtocols("server");
        return result == null || result.isEmpty() ? DEFAULT_TLS_VERSION : result;
    }

    String clientEnabledProtocols(String serverEnabledProtocols) {
        // apiml-common-scripts.sh:233-234
        String result = enabledProtocols("client");
        return ZoweYamlDerivationContext.firstNonEmpty(
            context.gateway("apiml_httpclient_ssl_enabled_protocols"),
            result,
            serverEnabledProtocols);
    }

    String serverCiphers() {
        // apiml-common-scripts.sh:231; zowe.network.*.tls.ciphers are arrays in the zowe schema
        return ZoweYamlDerivationContext.firstNonEmpty(
            context.configsList("zowe_network_server_tls_ciphers"),
            context.gatewayList("zowe_network_server_tls_ciphers"),
            context.zoweList("network_server_tls_ciphers"),
            DEFAULT_CIPHERS);
    }

    String clientCiphers(String serverCiphers) {
        // apiml-common-scripts.sh:235
        return ZoweYamlDerivationContext.firstNonEmpty(
            context.configsList("zowe_network_client_tls_ciphers"),
            context.gatewayList("zowe_network_client_tls_ciphers"),
            context.zoweList("network_client_tls_ciphers"),
            serverCiphers);
    }

    private String enabledProtocols(String target) {
        // apiml-common-scripts.sh:203-221
        String min = protocolLimit(target, "min", "TLSv1.2");
        String max = protocolLimit(target, "max", DEFAULT_TLS_VERSION);
        if (min.equals(max) || min.isEmpty()) {
            return max;
        }
        String effectiveMax = max.isEmpty() ? DEFAULT_TLS_VERSION : max;
        String known = ",TLSv1,TLSv1.1,TLSv1.2,TLSv1.3,TLSv1.4,";
        String between = extractBetween(known, min, effectiveMax);
        return min + "," + between + effectiveMax;
    }

    private String protocolLimit(String target, String type, String defaultValue) {
        // apiml-common-scripts.sh:188-197
        String componentKey = "zowe_network_" + target + "_tls_" + type + "Tls";
        String zoweKey = "network_" + target + "_tls_" + type + "Tls";
        return ZoweYamlDerivationContext.firstNonEmpty(
            context.configs(componentKey),
            context.zowe(zoweKey),
            defaultValue);
    }

    static String extractBetween(String value, String before, String after) {
        // apiml-common-scripts.sh:199-201: sed -e "s/.*$2,//" -e "s/$3.*//"
        String first = value.replaceFirst(".*" + Pattern.quote(before) + ",", "");
        return first.replaceFirst(Pattern.quote(after) + ".*", "");
    }

}
