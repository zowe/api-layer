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

class ZoweYamlCertificateDerivationTest {

    private static Map<String, Object> derive(String yaml) {
        return ZoweYamlDerivationTestSupport.derive(yaml, Map.of());
    }

    @Test
    void givenNoCertificateSettings_whenDerived_thenReferenceDefaultsAreUsed() {
        Map<String, Object> properties = derive("zowe:\n  externalDomains:\n    - localhost\n");

        assertEquals("PKCS12", properties.get("server.ssl.keyStoreType"));
        assertEquals("", properties.get("server.ssl.keyStore"));
        assertEquals("", properties.get("server.ssl.keyStorePassword"));
        assertEquals("", properties.get("server.ssl.keyAlias"));
        assertEquals("", properties.get("server.ssl.keyPassword"));
        assertEquals("PKCS12", properties.get("server.ssl.trustStoreType"));
        assertEquals("", properties.get("server.ssl.trustStore"));
        assertEquals("", properties.get("server.ssl.trustStorePassword"));
        assertEquals("", properties.get("apiml.service.ssl.key-alias"));
        assertEquals("PKCS12", properties.get("apiml.service.ssl.key-store-type"));
        assertEquals("", properties.get("apiml.service.ssl.key-store"));
        assertEquals("", properties.get("apiml.service.ssl.key-store-password"));
        assertEquals("", properties.get("apiml.service.ssl.key-password"));
        assertEquals("PKCS12", properties.get("apiml.service.ssl.trust-store-type"));
        assertEquals("", properties.get("apiml.service.ssl.trust-store"));
        assertEquals("", properties.get("apiml.service.ssl.trust-store-password"));
        assertEquals("false", properties.get("apiml.service.ssl.trust-store-required"));
    }

    @Test
    void givenCertificateUnderZowe_whenDerived_thenServerAndClientUseItAndKeyPasswordFallsBack() {
        Map<String, Object> properties = derive("""
            zowe:
              certificate:
                keystore:
                  type: PKCS12
                  file: /keystore/server.p12
                  password: server-pass
                  alias: server-alias
                truststore:
                  type: JKS
                  file: /keystore/trust.p12
                  password: trust-pass
            """);

        assertEquals("PKCS12", properties.get("server.ssl.keyStoreType"));
        assertEquals("/keystore/server.p12", properties.get("server.ssl.keyStore"));
        assertEquals("server-pass", properties.get("server.ssl.keyStorePassword"));
        assertEquals("server-alias", properties.get("server.ssl.keyAlias"));
        assertEquals("server-pass", properties.get("server.ssl.keyPassword"));
        assertEquals("JKS", properties.get("server.ssl.trustStoreType"));
        assertEquals("/keystore/trust.p12", properties.get("server.ssl.trustStore"));
        assertEquals("trust-pass", properties.get("server.ssl.trustStorePassword"));
        assertEquals("server-alias", properties.get("apiml.service.ssl.key-alias"));
        assertEquals("/keystore/server.p12", properties.get("apiml.service.ssl.key-store"));
        assertEquals("server-pass", properties.get("apiml.service.ssl.key-password"));
        assertEquals("JKS", properties.get("apiml.service.ssl.trust-store-type"));
    }

    @Test
    void givenCertificateKeyPassword_whenSet_thenItOverridesTheKeystorePasswordFallback() {
        Map<String, Object> properties = derive("""
            zowe:
              certificate:
                keystore:
                  password: server-pass
                key-password: server-key-pass
            """);

        assertEquals("server-key-pass", properties.get("server.ssl.keyPassword"));
        assertEquals("server-pass", properties.get("server.ssl.keyStorePassword"));
        assertEquals("server-key-pass", properties.get("apiml.service.ssl.key-password"));
    }

    @Test
    void givenComponentsApimlCertificate_whenSet_thenItOverridesZoweCertificate() {
        Map<String, Object> properties = derive("""
            zowe:
              certificate:
                keystore:
                  type: PKCS12
                  file: /global/server.p12
                  password: global-pass
                  alias: global-alias
            components:
              apiml:
                certificate:
                  keystore:
                    type: JCERACFKS
                    file: safkeyring://ZWESVUSR/RING
                    password: component-pass
                    alias: component-alias
            """);

        assertEquals("JCERACFKS", properties.get("server.ssl.keyStoreType"));
        assertEquals("safkeyringjce://ZWESVUSR/RING", properties.get("server.ssl.keyStore"));
        assertEquals("component-pass", properties.get("server.ssl.keyStorePassword"));
        assertEquals("component-alias", properties.get("server.ssl.keyAlias"));
        assertEquals("component-pass", properties.get("server.ssl.keyPassword"));
    }

    @Test
    void givenCanonicalServiceSslSettings_whenSet_thenTheyOverrideTheServerCertificate() {
        Map<String, Object> properties = derive("""
            zowe:
              certificate:
                keystore:
                  type: PKCS12
                  file: /server/server.p12
                  password: server-pass
                  alias: server-alias
                truststore:
                  type: PKCS12
                  file: /server/trust.p12
                  password: server-trust-pass
            components:
              apiml:
                apiml:
                  service:
                    ssl:
                      key-alias: client-alias
                      key-password: client-key-pass
                      key-store: /client/client.p12
                      key-store-type: JKS
                      key-store-password: client-pass
                      trust-store: /client/trust.p12
                      trust-store-type: JKS
                      trust-store-password: client-trust-pass
            """);

        assertEquals("client-alias", properties.get("apiml.service.ssl.key-alias"));
        assertEquals("client-key-pass", properties.get("apiml.service.ssl.key-password"));
        assertEquals("/client/client.p12", properties.get("apiml.service.ssl.key-store"));
        assertEquals("JKS", properties.get("apiml.service.ssl.key-store-type"));
        assertEquals("client-pass", properties.get("apiml.service.ssl.key-store-password"));
        assertEquals("/client/trust.p12", properties.get("apiml.service.ssl.trust-store"));
        assertEquals("JKS", properties.get("apiml.service.ssl.trust-store-type"));
        assertEquals("client-trust-pass", properties.get("apiml.service.ssl.trust-store-password"));
        assertEquals("server-alias", properties.get("server.ssl.keyAlias"));
        assertEquals("/server/server.p12", properties.get("server.ssl.keyStore"));
    }

    @Test
    void givenLegacyKeystoreNames_whenCanonicalUnset_thenClientFallsBackToThem() {
        Map<String, Object> properties = derive("""
            zowe:
              certificate:
                keystore:
                  password: server-pass
            components:
              apiml:
                apiml:
                  service:
                    ssl:
                      keystore:
                        alias: legacy-alias
                        file: /legacy/client.p12
                        type: PKCS12
                        password: legacy-pass
                      truststore:
                        file: /legacy/trust.p12
                        type: JKS
                        password: legacy-trust-pass
                      key_password: legacy-key-pass
            """);

        assertEquals("legacy-alias", properties.get("apiml.service.ssl.key-alias"));
        assertEquals("/legacy/client.p12", properties.get("apiml.service.ssl.key-store"));
        assertEquals("PKCS12", properties.get("apiml.service.ssl.key-store-type"));
        assertEquals("legacy-pass", properties.get("apiml.service.ssl.key-store-password"));
        assertEquals("legacy-key-pass", properties.get("apiml.service.ssl.key-password"));
        assertEquals("/legacy/trust.p12", properties.get("apiml.service.ssl.trust-store"));
        assertEquals("JKS", properties.get("apiml.service.ssl.trust-store-type"));
        assertEquals("legacy-trust-pass", properties.get("apiml.service.ssl.trust-store-password"));
    }

    @Test
    void givenCanonicalAndLegacyClientSettings_whenBothSet_thenCanonicalWins() {
        Map<String, Object> properties = derive("""
            components:
              apiml:
                apiml:
                  service:
                    ssl:
                      key-alias: canonical-alias
                      keystore:
                        alias: legacy-alias
                        file: /legacy/client.p12
            """);

        assertEquals("canonical-alias", properties.get("apiml.service.ssl.key-alias"));
        assertEquals("/legacy/client.p12", properties.get("apiml.service.ssl.key-store"));
    }

    @Test
    void givenEmptyCanonicalClientSetting_whenLegacySet_thenLegacySuppliesTheValue() {
        Map<String, Object> properties = derive("""
            components:
              apiml:
                apiml:
                  service:
                    ssl:
                      key-alias: ""
                      keystore:
                        alias: legacy-alias
            """);

        assertEquals("legacy-alias", properties.get("apiml.service.ssl.key-alias"));
    }

    @Test
    void givenClientCertificateAliasOnZoweCertificate_whenSet_thenClientAliasPrefersIt() {
        Map<String, Object> properties = derive("""
            zowe:
              certificate:
                keystore:
                  alias: server-alias
                  clientCertificateAlias: dedicated-client
            """);

        assertEquals("server-alias", properties.get("server.ssl.keyAlias"));
        assertEquals("dedicated-client", properties.get("apiml.service.ssl.key-alias"));
    }

    @Test
    void givenJceracfks_whenDerived_thenAllFourLocationsRewriteSafkeyringToSafkeyringjce() {
        Map<String, Object> properties = derive("""
            zowe:
              certificate:
                keystore:
                  type: JCERACFKS
                  file: safkeyring://ZWESVUSR/SERVER
                  password: password
                truststore:
                  type: JCERACFKS
                  file: safkeyring://ZWESVUSR/TRUST
                  password: password
            components:
              apiml:
                apiml:
                  service:
                    ssl:
                      key-store: safkeyring://ZWESVUSR/CLIENT
                      trust-store: safkeyring://ZWESVUSR/CLIENTTRUST
            """);

        assertEquals("safkeyringjce://ZWESVUSR/SERVER", properties.get("server.ssl.keyStore"));
        assertEquals("safkeyringjce://ZWESVUSR/TRUST", properties.get("server.ssl.trustStore"));
        assertEquals("safkeyringjce://ZWESVUSR/CLIENT", properties.get("apiml.service.ssl.key-store"));
        assertEquals("safkeyringjce://ZWESVUSR/CLIENTTRUST",
            properties.get("apiml.service.ssl.trust-store"));
    }

    @Test
    void givenJceccaracfks_whenDerived_thenAllLocationsRewriteToSafkeyringjcecca() {
        Map<String, Object> properties = derive("""
            zowe:
              certificate:
                keystore:
                  type: JCECCARACFKS
                  file: safkeyring://ZWESVUSR/SERVER
                truststore:
                  type: JCECCARACFKS
                  file: safkeyring://ZWESVUSR/TRUST
            """);

        assertEquals("safkeyringjcecca://ZWESVUSR/SERVER", properties.get("server.ssl.keyStore"));
        assertEquals("safkeyringjcecca://ZWESVUSR/TRUST", properties.get("server.ssl.trustStore"));
        assertEquals("safkeyringjcecca://ZWESVUSR/SERVER", properties.get("apiml.service.ssl.key-store"));
        assertEquals("safkeyringjcecca://ZWESVUSR/TRUST", properties.get("apiml.service.ssl.trust-store"));
    }

    @Test
    void givenJcehybridracfks_whenDerived_thenAllLocationsRewriteToSafkeyringjcehybrid() {
        Map<String, Object> properties = derive("""
            zowe:
              certificate:
                keystore:
                  type: JCEHYBRIDRACFKS
                  file: safkeyring://ZWESVUSR/SERVER
                truststore:
                  type: JCEHYBRIDRACFKS
                  file: safkeyring://ZWESVUSR/TRUST
            """);

        assertEquals("safkeyringjcehybrid://ZWESVUSR/SERVER", properties.get("server.ssl.keyStore"));
        assertEquals("safkeyringjcehybrid://ZWESVUSR/TRUST", properties.get("server.ssl.trustStore"));
        assertEquals("safkeyringjcehybrid://ZWESVUSR/SERVER",
            properties.get("apiml.service.ssl.key-store"));
        assertEquals("safkeyringjcehybrid://ZWESVUSR/TRUST",
            properties.get("apiml.service.ssl.trust-store"));
    }

    @Test
    void givenNonKeyringType_whenDerived_thenSafkeyringUrlIsNotRewritten() {
        Map<String, Object> properties = derive("""
            zowe:
              certificate:
                keystore:
                  type: PKCS12
                  file: safkeyring://ZWESVUSR/RING
            """);

        assertEquals("safkeyring://ZWESVUSR/RING", properties.get("server.ssl.keyStore"));
    }

    @Test
    void givenClientKeystoreTypeDiffers_whenDerived_thenRewriteStillUsesServerKeystoreType() {
        Map<String, Object> properties = derive("""
            zowe:
              certificate:
                keystore:
                  type: JCERACFKS
                  file: safkeyring://ZWESVUSR/SERVER
            components:
              apiml:
                apiml:
                  service:
                    ssl:
                      key-store-type: PKCS12
                      key-store: safkeyring://ZWESVUSR/CLIENT
            """);

        assertEquals("PKCS12", properties.get("apiml.service.ssl.key-store-type"));
        assertEquals("safkeyringjce://ZWESVUSR/CLIENT", properties.get("apiml.service.ssl.key-store"));
    }

    @Test
    void givenTrustStoreRequired_whenSet_thenTheConfigValueIsUsed() {
        Map<String, Object> properties = derive("""
            components:
              apiml:
                apiml:
                  service:
                    ssl:
                      trust-store-required: true
            """);

        assertEquals("true", properties.get("apiml.service.ssl.trust-store-required"));
    }

}
