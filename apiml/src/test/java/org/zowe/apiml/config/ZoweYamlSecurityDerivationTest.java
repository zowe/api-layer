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

    private static final String LOCALHOST_ONLY_YAML = """
            zowe:
              externalDomains:
                - localhost
            """;

    private static final String CONFIGURED_SECURITY_YAML = """
            zowe:
              externalDomains:
                - localhost
              setup:
                security:
                  users:
                    zowe: CUSTOMUSR
            components:
              apiml:
                apiml:
                  security:
                    allowtokenrefresh: true
                    auth:
                      jwt:
                        customAuthHeader: X-JWT
                      passticket:
                        customAuthHeader: X-PASS
                        customUserHeader: X-USER
                      zosmf:
                        jwtAutoconfiguration: jwt2
                        serviceId: zosmf2
                    authorization:
                      endpoint:
                        enabled: true
                        url: https://auth.example.com/zss
                      provider: endpoint
                      resourceClass: ZOWE2
                      resourceNamePrefix: APIML2.
                    domains:
                      allowAnyApiDocUrl: true
                      onlyWarn: true
                      portValidationDisabled: true
                    enableStrictUrlValidation: false
                    jwtInitializerTimeout: 9
                    jwtVerificationKeyAliases: alias1,alias2
                    oidc:
                      enabled: true
                      identityMapperUser: OIDCUSR
                      jwks:
                        refreshInternalHours: 3
                        uri: https://oidc.example.com/jwks
                      registry: https://oidc.example.com/registry
                      userIdField: preferred_username
                      userInfo:
                        uri: https://oidc.example.com/userinfo
                      validationType: JWKS
                    personalAccessToken:
                      enabled: true
                      maxScopes: 32
                      cutoverDate: '2026-01-01'
                      cutoverSkewAllowanceSeconds: 120
                      revocationLookupBatchKeys: 33
                      revokeRuleSkewAllowanceMillis: 30000
                    rauditx:
                      oidcSourceUserPaths: sub,email
                      onOidcUserIsMapped: true
                    saf:
                      provider: saf
                      urls:
                        authenticate: https://saf.example.com/auth
                        verify: https://saf.example.com/verify
                    secFetch:
                      enabled: false
                    useInternalMapper: false
                    x509:
                      acceptForwardedCert: true
                      enabled: true
                      externalMapperUrl: https://mapper.example.com/x509
                      externalMapperUser: MAPUSR
                      registry:
                        allowedUsers: user1,user2
            """;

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

    @Test
    void givenSecuritySettingsUnset_whenDerived_thenAuthorizationDefaultsAreUsed() {
        Map<String, Object> properties = derive(LOCALHOST_ONLY_YAML, Map.of());

        assertEquals("false", properties.get("apiml.security.allowTokenRefresh"));
        assertEquals("", properties.get("apiml.security.auth.jwt.customAuthHeader"));
        assertEquals("", properties.get("apiml.security.auth.passticket.customAuthHeader"));
        assertEquals("", properties.get("apiml.security.auth.passticket.customUserHeader"));
        assertEquals("zosmf", properties.get("apiml.security.auth.provider"));
        assertEquals("jwt", properties.get("apiml.security.auth.zosmf.jwtAutoconfiguration"));
        assertEquals("ibmzosmf", properties.get("apiml.security.auth.zosmf.serviceId"));
        assertEquals("false", properties.get("apiml.security.authorization.endpoint.enabled"));
        assertEquals("native", properties.get("apiml.security.authorization.provider"));
        assertEquals("ZOWE", properties.get("apiml.security.authorization.resourceClass"));
        assertEquals("APIML.", properties.get("apiml.security.authorization.resourceNamePrefix"));
        assertEquals("false", properties.get("apiml.security.domains.allowAnyApiDocUrl"));
        assertEquals("false", properties.get("apiml.security.domains.onlyWarn"));
        assertEquals("false", properties.get("apiml.security.domains.portValidationDisabled"));
        assertEquals("true", properties.get("apiml.security.enableStrictUrlValidation"));
        assertEquals("5", properties.get("apiml.security.jwtInitializerTimeout"));
        assertEquals("", properties.get("apiml.security.jwtVerificationKeyAliases"));
    }

    @Test
    void givenSecuritySettingsUnset_whenDerived_thenOidcAndPersonalAccessTokenDefaultsAreUsed() {
        Map<String, Object> properties = derive(LOCALHOST_ONLY_YAML, Map.of());

        assertEquals("false", properties.get("apiml.security.oidc.enabled"));
        assertEquals("ZWESVUSR", properties.get("apiml.security.oidc.identityMapperUser"));
        assertEquals("1", properties.get("apiml.security.oidc.jwks.refreshInternalHours"));
        assertEquals("", properties.get("apiml.security.oidc.jwks.uri"));
        assertEquals("", properties.get("apiml.security.oidc.registry"));
        assertEquals("sub", properties.get("apiml.security.oidc.userIdField"));
        assertEquals("", properties.get("apiml.security.oidc.userInfo.uri"));
        assertEquals("JWK", properties.get("apiml.security.oidc.validationType"));
        assertEquals("false", properties.get("apiml.security.personalAccessToken.enabled"));
        assertEquals("64", properties.get("apiml.security.personalAccessToken.maxScopes"));
        assertEquals("", properties.get("apiml.security.personalAccessToken.cutoverDate"));
        assertEquals("300", properties.get("apiml.security.personalAccessToken.cutoverSkewAllowanceSeconds"));
        assertEquals("66", properties.get("apiml.security.personalAccessToken.revocationLookupBatchKeys"));
        assertEquals("60000", properties.get("apiml.security.personalAccessToken.revokeRuleSkewAllowanceMillis"));
        assertEquals("sub", properties.get("apiml.security.rauditx.oidcSourceUserPaths"));
        assertEquals("false", properties.get("apiml.security.rauditx.onOidcUserIsMapped"));
    }

    @Test
    void givenSecuritySettingsUnset_whenDerived_thenSafAndX509DefaultsAreUsed() {
        Map<String, Object> properties = derive(LOCALHOST_ONLY_YAML, Map.of());

        assertEquals("rest", properties.get("apiml.security.saf.provider"));
        assertEquals("true", properties.get("apiml.security.secFetch.enabled"));
        assertEquals("true", properties.get("apiml.security.useInternalMapper"));
        assertEquals("false", properties.get("apiml.security.x509.acceptForwardedCert"));
        assertEquals("false", properties.get("apiml.security.x509.enabled"));
        assertEquals("ZWESVUSR", properties.get("apiml.security.x509.externalMapperUser"));
        assertEquals("", properties.get("apiml.security.x509.registry.allowedUsers"));
        assertEquals("false", properties.get("apiml.service.forwardClientCertEnabled"));
    }

    @Test
    void givenSecuritySettingsConfigured_whenDerived_thenAuthorizationAndDomainValuesWinOverDefaults() {
        Map<String, Object> properties = derive(CONFIGURED_SECURITY_YAML, Map.of());

        assertEquals("true", properties.get("apiml.security.allowTokenRefresh"));
        assertEquals("X-JWT", properties.get("apiml.security.auth.jwt.customAuthHeader"));
        assertEquals("X-PASS", properties.get("apiml.security.auth.passticket.customAuthHeader"));
        assertEquals("X-USER", properties.get("apiml.security.auth.passticket.customUserHeader"));
        assertEquals("jwt2", properties.get("apiml.security.auth.zosmf.jwtAutoconfiguration"));
        assertEquals("zosmf2", properties.get("apiml.security.auth.zosmf.serviceId"));
        assertEquals("true", properties.get("apiml.security.authorization.endpoint.enabled"));
        assertEquals("https://auth.example.com/zss", properties.get("apiml.security.authorization.endpoint.url"));
        assertEquals("endpoint", properties.get("apiml.security.authorization.provider"));
        assertEquals("ZOWE2", properties.get("apiml.security.authorization.resourceClass"));
        assertEquals("APIML2.", properties.get("apiml.security.authorization.resourceNamePrefix"));
        assertEquals("true", properties.get("apiml.security.domains.allowAnyApiDocUrl"));
        assertEquals("true", properties.get("apiml.security.domains.onlyWarn"));
        assertEquals("true", properties.get("apiml.security.domains.portValidationDisabled"));
        assertEquals("false", properties.get("apiml.security.enableStrictUrlValidation"));
        assertEquals("9", properties.get("apiml.security.jwtInitializerTimeout"));
        assertEquals("alias1,alias2", properties.get("apiml.security.jwtVerificationKeyAliases"));
    }

    @Test
    void givenSecuritySettingsConfigured_whenDerived_thenOidcAndPersonalAccessTokenValuesWinOverDefaults() {
        Map<String, Object> properties = derive(CONFIGURED_SECURITY_YAML, Map.of());

        assertEquals("true", properties.get("apiml.security.oidc.enabled"));
        assertEquals("OIDCUSR", properties.get("apiml.security.oidc.identityMapperUser"));
        assertEquals("3", properties.get("apiml.security.oidc.jwks.refreshInternalHours"));
        assertEquals("https://oidc.example.com/jwks", properties.get("apiml.security.oidc.jwks.uri"));
        assertEquals("https://oidc.example.com/registry", properties.get("apiml.security.oidc.registry"));
        assertEquals("preferred_username", properties.get("apiml.security.oidc.userIdField"));
        assertEquals("https://oidc.example.com/userinfo", properties.get("apiml.security.oidc.userInfo.uri"));
        assertEquals("JWKS", properties.get("apiml.security.oidc.validationType"));
        assertEquals("true", properties.get("apiml.security.personalAccessToken.enabled"));
        assertEquals("32", properties.get("apiml.security.personalAccessToken.maxScopes"));
        assertEquals("2026-01-01", properties.get("apiml.security.personalAccessToken.cutoverDate"));
        assertEquals("120", properties.get("apiml.security.personalAccessToken.cutoverSkewAllowanceSeconds"));
        assertEquals("33", properties.get("apiml.security.personalAccessToken.revocationLookupBatchKeys"));
        assertEquals("30000", properties.get("apiml.security.personalAccessToken.revokeRuleSkewAllowanceMillis"));
    }

    @Test
    void givenSecuritySettingsConfigured_whenDerived_thenSafMapperAndX509ValuesWinOverDefaults() {
        Map<String, Object> properties = derive(CONFIGURED_SECURITY_YAML, Map.of());

        assertEquals("sub,email", properties.get("apiml.security.rauditx.oidcSourceUserPaths"));
        assertEquals("true", properties.get("apiml.security.rauditx.onOidcUserIsMapped"));
        assertEquals("saf", properties.get("apiml.security.saf.provider"));
        assertEquals("https://saf.example.com/auth", properties.get("apiml.security.saf.urls.authenticate"));
        assertEquals("https://saf.example.com/verify", properties.get("apiml.security.saf.urls.verify"));
        assertEquals("false", properties.get("apiml.security.secFetch.enabled"));
        assertEquals("false", properties.get("apiml.security.useInternalMapper"));
        assertEquals("true", properties.get("apiml.security.x509.acceptForwardedCert"));
        assertEquals("true", properties.get("apiml.security.x509.enabled"));
        assertEquals("https://mapper.example.com/x509", properties.get("apiml.security.x509.externalMapperUrl"));
        assertEquals("MAPUSR", properties.get("apiml.security.x509.externalMapperUser"));
        assertEquals("user1,user2", properties.get("apiml.security.x509.registry.allowedUsers"));
        assertEquals("true", properties.get("apiml.service.forwardClientCertEnabled"));
    }

    @Test
    void givenLegacyNamespaces_whenSecurityValuesUnset_thenTheySupplyTheReferenceFallbacks() {
        Map<String, Object> properties = derive("""
            zowe:
              externalDomains:
                - localhost
              setup:
                security:
                  users:
                    zowe: ZOWEUSR
            components:
              gateway:
                apiml:
                  security:
                    auth:
                      jwt:
                        customAuthHeader: LEGACY-JWT
              discovery:
                apiml:
                  security:
                    domains:
                      onlyWarn: true
                      portValidationDisabled: true
              api-catalog:
                apiml:
                  security:
                    domains:
                      allowAnyApiDocUrl: true
            """, Map.of());

        assertEquals("LEGACY-JWT", properties.get("apiml.security.auth.jwt.customAuthHeader"));
        assertEquals("true", properties.get("apiml.security.domains.onlyWarn"));
        assertEquals("true", properties.get("apiml.security.domains.portValidationDisabled"));
        assertEquals("true", properties.get("apiml.security.domains.allowAnyApiDocUrl"));
        assertEquals("ZOWEUSR", properties.get("apiml.security.oidc.identityMapperUser"));
        assertEquals("ZOWEUSR", properties.get("apiml.security.x509.externalMapperUser"));
    }

}
