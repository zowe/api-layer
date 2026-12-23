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

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ZoweYamlTlsDerivationTest {

    private static Map<String, Object> derive(String yaml) {
        return ZoweYamlDerivationTestSupport.derive(yaml, Map.of());
    }

    private static String referenceDefaultCiphers() throws Exception {
        String script;
        try (var stream = ZoweYamlTlsDerivationTest.class.getResourceAsStream(
            "/config-parity/reference/apiml-common-scripts.sh")) {
            assertNotNull(stream, "Frozen reference apiml-common-scripts.sh is missing");
            script = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        Matcher matcher = Pattern.compile("(?m)^DEFAULT_CIPHERS=\"([^\"]+)\"$").matcher(script);
        assertTrue(matcher.find(), "Reference DEFAULT_CIPHERS not found");
        return matcher.group(1);
    }

    @Test
    void givenNoTlsSettings_whenDerived_thenReferenceDefaultsAreUsed() throws Exception {
        Map<String, Object> properties = derive("zowe:\n  externalDomains:\n    - localhost\n");

        assertEquals("TLSv1.2,TLSv1.3", properties.get("server.ssl.enabled-protocols"));
        assertEquals("TLSv1.2,TLSv1.3", properties.get("apiml.service.ssl.enabled-protocols"));
        assertEquals(referenceDefaultCiphers(), properties.get("server.ssl.ciphers"));
        assertEquals(referenceDefaultCiphers(), properties.get("apiml.service.ssl.ciphers"));
        assertEquals("TLS", properties.get("server.ssl.protocol"));
        assertEquals("TLS", properties.get("apiml.service.ssl.protocol"));
    }

    @Test
    void givenMinAndMaxLimits_whenDerived_thenProtocolsBetweenLimitsInclusiveAreEnumerated() {
        Map<String, Object> properties = derive("""
            zowe:
              network:
                server:
                  tls:
                    minTls: TLSv1.1
                    maxTls: TLSv1.3
                client:
                  tls:
                    minTls: TLSv1.3
                    maxTls: TLSv1.3
            """);

        assertEquals("TLSv1.1,TLSv1.2,TLSv1.3", properties.get("server.ssl.enabled-protocols"));
        assertEquals("TLSv1.3", properties.get("apiml.service.ssl.enabled-protocols"));
    }

    @Test
    void givenEqualMinAndMaxLimit_whenDerived_thenSingleProtocolIsReturned() {
        Map<String, Object> properties = derive("""
            zowe:
              network:
                server:
                  tls:
                    minTls: TLSv1.2
                    maxTls: TLSv1.2
            """);

        assertEquals("TLSv1.2", properties.get("server.ssl.enabled-protocols"));
    }

    @Test
    void givenOnlyMaxLimit_whenDerived_thenMinDefaultsToTls12() {
        Map<String, Object> properties = derive("""
            zowe:
              network:
                server:
                  tls:
                    maxTls: TLSv1.2
            """);

        assertEquals("TLSv1.2", properties.get("server.ssl.enabled-protocols"));
    }

    @Test
    void givenComponentsApimlZoweLimits_whenSet_thenTheyOverrideGlobalZoweLimits() {
        Map<String, Object> properties = derive("""
            zowe:
              network:
                server:
                  tls:
                    minTls: TLSv1.2
                    maxTls: TLSv1.2
            components:
              apiml:
                zowe:
                  network:
                    server:
                      tls:
                        maxTls: TLSv1.3
            """);

        assertEquals("TLSv1.2,TLSv1.3", properties.get("server.ssl.enabled-protocols"));
    }

    @Test
    void givenCipherOverrides_whenDerived_thenPrecedenceIsComponentGatewayGlobalDefault() {
        String base = """
            zowe:
              network:
                server:
                  tls:
                    ciphers: GLOBAL_SERVER
            """;
        assertEquals("GLOBAL_SERVER", derive(base).get("server.ssl.ciphers"));
        assertEquals("GLOBAL_SERVER", derive(base).get("apiml.service.ssl.ciphers"));

        String gateway = base + """
            components:
              gateway:
                zowe:
                  network:
                    server:
                      tls:
                        ciphers: GATEWAY_SERVER
            """;
        assertEquals("GATEWAY_SERVER", derive(gateway).get("server.ssl.ciphers"));

        String component = gateway + """
              apiml:
                zowe:
                  network:
                    server:
                      tls:
                        ciphers: COMPONENT_SERVER
            """;
        assertEquals("COMPONENT_SERVER", derive(component).get("server.ssl.ciphers"));
    }

    @Test
    void givenClientCipherOverrides_whenDerived_thenClientFallsBackToServerCiphers() {
        String base = """
            zowe:
              network:
                server:
                  tls:
                    ciphers: SERVER
                client:
                  tls:
                    ciphers: CLIENT_GLOBAL
            """;
        assertEquals("CLIENT_GLOBAL", derive(base).get("apiml.service.ssl.ciphers"));

        String legacy = """
            components:
              gateway:
                zowe:
                  network:
                    client:
                      tls:
                        ciphers: CLIENT_LEGACY
            """;
        assertEquals("CLIENT_LEGACY", derive(legacy).get("apiml.service.ssl.ciphers"));

        String direct = """
            components:
              apiml:
                apiml:
                  service:
                    ssl:
                      ciphers: CLIENT_DIRECT
            """;
        assertEquals("CLIENT_DIRECT", derive(direct).get("apiml.service.ssl.ciphers"));
    }

    @Test
    void givenLegacyGatewayClientProtocols_whenSet_thenClientUsesItAndServerStaysDerived() {
        Map<String, Object> properties = derive("""
            components:
              gateway:
                apiml:
                  httpclient:
                    ssl:
                      enabled-protocols: TLSv1.3
            """);

        assertEquals("TLSv1.3", properties.get("apiml.service.ssl.enabled-protocols"));
        assertEquals("TLSv1.2,TLSv1.3", properties.get("server.ssl.enabled-protocols"));
    }

    @Test
    void givenServiceSslConfig_whenSet_thenItOverridesTheDerivedClientValues() {
        Map<String, Object> properties = derive("""
            components:
              apiml:
                apiml:
                  service:
                    ssl:
                      protocol: TLSv1.2
                      enabled-protocols: TLSv1.1
            """);

        assertEquals("TLS", properties.get("server.ssl.protocol"));
        assertEquals("TLSv1.2", properties.get("apiml.service.ssl.protocol"));
        assertEquals("TLSv1.1", properties.get("apiml.service.ssl.enabled-protocols"));
    }

    @Test
    void givenCipherLists_whenDerived_thenPrecedenceIsComponentGatewayGlobalAndListsAreCommaJoined() {
        String global = """
            zowe:
              network:
                server:
                  tls:
                    ciphers:
                      - GLOBAL_A
                      - GLOBAL_B
            """;
        assertEquals("GLOBAL_A,GLOBAL_B", derive(global).get("server.ssl.ciphers"));
        assertEquals("GLOBAL_A,GLOBAL_B", derive(global).get("apiml.service.ssl.ciphers"));

        String gateway = global + """
            components:
              gateway:
                zowe:
                  network:
                    server:
                      tls:
                        ciphers:
                          - GATEWAY_A
                          - GATEWAY_B
            """;
        assertEquals("GATEWAY_A,GATEWAY_B", derive(gateway).get("server.ssl.ciphers"));

        String component = gateway + """
              apiml:
                zowe:
                  network:
                    server:
                      tls:
                        ciphers:
                          - COMPONENT_A
                          - COMPONENT_B
            """;
        assertEquals("COMPONENT_A,COMPONENT_B", derive(component).get("server.ssl.ciphers"));
    }

    @Test
    void givenClientCipherLists_whenDerived_thenTheyAreCommaJoinedAndOverrideServerCiphers() {
        String global = """
            zowe:
              network:
                server:
                  tls:
                    ciphers:
                      - SERVER_A
                      - SERVER_B
                client:
                  tls:
                    ciphers:
                      - CLIENT_A
                      - CLIENT_B
            """;
        assertEquals("CLIENT_A,CLIENT_B", derive(global).get("apiml.service.ssl.ciphers"));

        String legacy = """
            components:
              gateway:
                zowe:
                  network:
                    client:
                      tls:
                        ciphers:
                          - LEGACY_A
                          - LEGACY_B
            """;
        assertEquals("LEGACY_A,LEGACY_B", derive(legacy).get("apiml.service.ssl.ciphers"));
    }

    @Test
    void givenClientLimitsDifferFromServerLimits_whenDerived_thenClientUsesItsOwnLimits() {
        Map<String, Object> properties = derive("""
            zowe:
              network:
                server:
                  tls:
                    minTls: TLSv1
                    maxTls: TLSv1.1
                client:
                  tls:
                    minTls: TLSv1.2
                    maxTls: TLSv1.3
            """);

        assertEquals("TLSv1,TLSv1.1", properties.get("server.ssl.enabled-protocols"));
        assertEquals("TLSv1.2,TLSv1.3", properties.get("apiml.service.ssl.enabled-protocols"));
    }

}
