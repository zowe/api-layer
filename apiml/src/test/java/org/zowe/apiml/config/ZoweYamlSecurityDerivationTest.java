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

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ZoweYamlSecurityDerivationTest {

    private static Map<String, Object> derive(String yaml, Map<String, String> env) {
        return ZoweYamlDerivationTestSupport.derive(yaml, env);
    }

    @Test
    void givenNoVerifyCertificates_whenDerived_thenStrictIsTheDefault() {
        Map<String, Object> properties = derive("zowe:\n  externalDomains:\n    - localhost\n", Map.of());

        assertEquals("true", properties.get("apiml.security.ssl.verifySslCertificatesOfServices"));
        assertEquals("false", properties.get("apiml.security.ssl.nonStrictVerifySslCertificatesOfServices"));
    }

    @Test
    void givenNonStrictVerifyCertificates_whenDerived_thenBothFlagsAreTrueIgnoringCase() {
        Map<String, Object> properties = derive("""
            zowe:
              verifyCertificates: NonStrict
            """, Map.of());

        assertEquals("true", properties.get("apiml.security.ssl.verifySslCertificatesOfServices"));
        assertEquals("true", properties.get("apiml.security.ssl.nonStrictVerifySslCertificatesOfServices"));
    }

    @Test
    void givenDisabledVerifyCertificates_whenDerived_thenVerifyIsFalseAndNonStrictIsFalse() {
        Map<String, Object> properties = derive("""
            zowe:
              verifyCertificates: disabled
            """, Map.of());

        assertEquals("false", properties.get("apiml.security.ssl.verifySslCertificatesOfServices"));
        assertEquals("false", properties.get("apiml.security.ssl.nonStrictVerifySslCertificatesOfServices"));
    }

    @Test
    void givenUnknownVerifyCertificates_whenDerived_thenStrictIsUsed() {
        Map<String, Object> properties = derive("""
            zowe:
              verifyCertificates: something-else
            """, Map.of());

        assertEquals("true", properties.get("apiml.security.ssl.verifySslCertificatesOfServices"));
        assertEquals("false", properties.get("apiml.security.ssl.nonStrictVerifySslCertificatesOfServices"));
    }

    @Test
    void givenVerifyDisabledAndNoDiscoveryCredentials_whenDerived_thenEurekaDefaultsApply() {
        Map<String, Object> properties = derive("""
            zowe:
              verifyCertificates: DISABLED
            """, Map.of());

        assertEquals("eureka", properties.get("apiml.discovery.userid"));
        assertEquals("password", properties.get("apiml.discovery.password"));
    }

    @Test
    void givenVerifyStrictAndNoDiscoveryCredentials_whenDerived_thenCredentialsStayEmpty() {
        Map<String, Object> properties = derive("zowe:\n  externalDomains:\n    - localhost\n", Map.of());

        assertEquals("", properties.get("apiml.discovery.userid"));
        assertEquals("", properties.get("apiml.discovery.password"));
    }

    @Test
    void givenVerifyDisabledAndExplicitCredentials_whenDerived_thenExplicitValuesAreKept() {
        Map<String, Object> properties = derive("""
            zowe:
              verifyCertificates: DISABLED
            components:
              apiml:
                apiml:
                  discovery:
                    userid: explicit-user
                    password: explicit-pass
            """, Map.of());

        assertEquals("explicit-user", properties.get("apiml.discovery.userid"));
        assertEquals("explicit-pass", properties.get("apiml.discovery.password"));
    }

    @Test
    void givenLegacyDiscoveryCredentials_whenSet_thenTheySupplyTheValues() {
        Map<String, Object> properties = derive("""
            zowe:
              verifyCertificates: STRICT
            components:
              discovery:
                apiml:
                  discovery:
                    userid: legacy-user
                    password: legacy-pass
            """, Map.of());

        assertEquals("legacy-user", properties.get("apiml.discovery.userid"));
        assertEquals("legacy-pass", properties.get("apiml.discovery.password"));
    }

    @Test
    void givenComponentsApimlAndLegacyDiscoveryCredentials_whenBothSet_thenComponentsApimlWins() {
        Map<String, Object> properties = derive("""
            zowe:
              verifyCertificates: STRICT
            components:
              apiml:
                apiml:
                  discovery:
                    userid: component-user
                    password: component-pass
              discovery:
                apiml:
                  discovery:
                    userid: legacy-user
                    password: legacy-pass
            """, Map.of());

        assertEquals("component-user", properties.get("apiml.discovery.userid"));
        assertEquals("component-pass", properties.get("apiml.discovery.password"));
    }

    @Test
    void givenCertificatesUrlsUnset_whenDerivedFromCommonScript_thenTheComputedDefaultUrlIsUsed() {
        Map<String, Object> properties = derive("""
            zowe:
              externalDomains:
                - gateway.example.com
            components:
              gateway:
                port: 7654
            """, Map.of("ZWE_haInstance_hostname", "gateway.example.com"));

        assertEquals("https://gateway.example.com:7654/gateway/certificates",
            properties.get("apiml.security.x509.certificatesUrls"));
    }

    @Test
    void givenCertificatesUrlsUnsetAndAttlsClient_whenDerived_thenDefaultUsesHttp() {
        Map<String, Object> properties = derive("""
            zowe:
              network:
                client:
                  tls:
                    attls: true
            """, Map.of());

        assertEquals("http://localhost:7554/gateway/certificates",
            properties.get("apiml.security.x509.certificatesUrls"));
    }

    @Test
    void givenCertificatesUrlOverrides_whenDerived_thenPrecedenceMatchesCommonScript() {
        String gatewaySingular = """
            zowe:
              externalDomains:
                - gateway.example.com
            components:
              gateway:
                apiml:
                  security:
                    x509:
                      certificatesUrl: gateway-singular
            """;
        assertEquals("gateway-singular",
            derive(gatewaySingular, Map.of()).get("apiml.security.x509.certificatesUrls"));

        String configsSingular = """
            zowe:
              externalDomains:
                - gateway.example.com
            components:
              gateway:
                apiml:
                  security:
                    x509:
                      certificatesUrl: gateway-singular
              apiml:
                apiml:
                  security:
                    x509:
                      certificatesUrl: configs-singular
            """;
        assertEquals("configs-singular",
            derive(configsSingular, Map.of()).get("apiml.security.x509.certificatesUrls"));

        String gatewayPlural = """
            zowe:
              externalDomains:
                - gateway.example.com
            components:
              gateway:
                apiml:
                  security:
                    x509:
                      certificatesUrl: gateway-singular
                      certificatesUrls: gateway-plural
              apiml:
                apiml:
                  security:
                    x509:
                      certificatesUrl: configs-singular
            """;
        assertEquals("gateway-plural",
            derive(gatewayPlural, Map.of()).get("apiml.security.x509.certificatesUrls"));

        String configsPlural = """
            zowe:
              externalDomains:
                - gateway.example.com
            components:
              gateway:
                apiml:
                  security:
                    x509:
                      certificatesUrl: gateway-singular
                      certificatesUrls: gateway-plural
              apiml:
                apiml:
                  security:
                    x509:
                      certificatesUrl: configs-singular
                      certificatesUrls: configs-plural
            """;
        assertEquals("configs-plural",
            derive(configsPlural, Map.of()).get("apiml.security.x509.certificatesUrls"));
    }

}
