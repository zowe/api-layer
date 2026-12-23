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
import static org.junit.jupiter.api.Assertions.assertFalse;

class ZoweYamlAttlsDerivationTest {

    private static final Map<String, String> ENV = Map.of("ZWE_haInstance_hostname", "myhost");

    private static Map<String, Object> derive(String yaml) {
        return ZoweYamlDerivationTestSupport.derive(yaml, ENV);
    }

    @Test
    void givenNoAttlsAndSslEnabledByDefault_whenDerived_thenReferenceDefaultsAreUsed() {
        Map<String, Object> properties = derive("""
            zowe:
              externalDomains:
                - myhost
              externalPort: 7554
            """);

        assertEquals("info", properties.get("spring.profiles.active"));
        assertEquals("true", properties.get("server.ssl.enabled"));
        assertEquals("false", properties.get("apiml.service.corsEnabled"));
        assertEquals("https://myhost:7553/eureka/", properties.get("apiml.discovery.allPeersUrls"));
        assertEquals("https://myhost:7553/eureka/", properties.get("eureka.client.serviceUrl.defaultZone"));
        assertEquals("https://myhost:7554", properties.get("apiml.service.externalUrl"));
        assertEquals("https://myhost:7554/zss/api/v1/saf-auth",
            properties.get("apiml.security.authorization.endpoint.url"));
        assertEquals("https://myhost:7554/zss/api/v1/certificate/dn",
            properties.get("apiml.security.oidc.identityMapperUrl"));
        assertEquals("https://myhost:7554/zss/api/v1/saf/authenticate",
            properties.get("apiml.security.saf.urls.authenticate"));
        assertEquals("https://myhost:7554/zss/api/v1/saf/verify",
            properties.get("apiml.security.saf.urls.verify"));
        assertEquals("https://myhost:7554/zss/api/v1/certificate/x509/map",
            properties.get("apiml.security.x509.externalMapperUrl"));
    }

    @Test
    void givenAttlsServerEnabled_whenDerived_thenServerSslIsDisabledAndProfileAndCorsAreForced() {
        Map<String, Object> properties = derive("""
            zowe:
              externalDomains:
                - myhost
              externalPort: 7554
              network:
                server:
                  tls:
                    attls: true
            components:
              apiml:
                server:
                  ssl:
                    enabled: true
                apiml:
                  service:
                    corsEnabled: false
            """);

        assertEquals("info,attlsServer", properties.get("spring.profiles.active"));
        assertEquals("false", properties.get("server.ssl.enabled"));
        assertEquals("true", properties.get("apiml.service.corsEnabled"));
        assertEquals("https://myhost:7554", properties.get("apiml.service.externalUrl"));
    }

    @Test
    void givenAttlsClientEnabled_whenDerived_thenInternalProtocolAndDiscoveryListAreHttp() {
        ZoweYamlDerivationContext context = ZoweYamlDerivationTestSupport.context("""
            zowe:
              externalDomains:
                - myhost
              externalPort: 7554
              network:
                client:
                  tls:
                    attls: true
            """, ENV);
        ZoweYamlAttlsDerivation derivation = new ZoweYamlAttlsDerivation(context);
        Map<String, Object> properties = derivation.derive();

        assertEquals("http", derivation.internalProtocol());
        assertEquals("https", derivation.externalProtocol());
        assertEquals("info,attlsClient", properties.get("spring.profiles.active"));
        assertEquals("true", properties.get("server.ssl.enabled"));
        assertEquals("true", properties.get("apiml.service.corsEnabled"));
        assertEquals("http://myhost:7553/eureka/", properties.get("apiml.discovery.allPeersUrls"));
        assertEquals("http://myhost:7553/eureka/", properties.get("eureka.client.serviceUrl.defaultZone"));
        assertEquals("https://myhost:7554", properties.get("apiml.service.externalUrl"));
        assertEquals("http://myhost:7554/zss/api/v1/saf-auth",
            properties.get("apiml.security.authorization.endpoint.url"));
        assertEquals("http://myhost:7554/zss/api/v1/certificate/dn",
            properties.get("apiml.security.oidc.identityMapperUrl"));
        assertEquals("http://myhost:7554/zss/api/v1/saf/authenticate",
            properties.get("apiml.security.saf.urls.authenticate"));
        assertEquals("http://myhost:7554/zss/api/v1/saf/verify",
            properties.get("apiml.security.saf.urls.verify"));
        assertEquals("http://myhost:7554/zss/api/v1/certificate/x509/map",
            properties.get("apiml.security.x509.externalMapperUrl"));
    }

    @Test
    void givenAttlsClientAndEnvDiscoveryList_whenDerived_thenEveryHttpsPrefixIsRewritten() {
        Map<String, Object> properties = ZoweYamlDerivationTestSupport.derive("""
            zowe:
              externalDomains:
                - myhost
              network:
                client:
                  tls:
                    attls: true
            """, Map.of(
                "ZWE_haInstance_hostname", "myhost",
                "ZWE_DISCOVERY_SERVICES_LIST", "https://a:7553/eureka/,https://b:7553/eureka/"));

        assertEquals("http://a:7553/eureka/,http://b:7553/eureka/",
            properties.get("apiml.discovery.allPeersUrls"));
        assertEquals("http://a:7553/eureka/,http://b:7553/eureka/",
            properties.get("eureka.client.serviceUrl.defaultZone"));
    }

    @Test
    void givenEnvDiscoveryListWithoutAttls_whenDerived_thenTheListIsUsedUnchanged() {
        Map<String, Object> properties = ZoweYamlDerivationTestSupport.derive("""
            zowe:
              externalDomains:
                - myhost
            """, Map.of(
                "ZWE_haInstance_hostname", "myhost",
                "ZWE_DISCOVERY_SERVICES_LIST", "https://a:7553/eureka/,https://b:7553/eureka/"));

        assertEquals("https://a:7553/eureka/,https://b:7553/eureka/",
            properties.get("apiml.discovery.allPeersUrls"));
    }

    @Test
    void givenBothAttlsModes_whenDerived_thenProfilesAreAppendedInReferenceOrder() {
        Map<String, Object> properties = derive("""
            zowe:
              network:
                server:
                  tls:
                    attls: true
                client:
                  tls:
                    attls: true
            components:
              apiml:
                spring:
                  profiles:
                    active: base,extra
                logging:
                  level: debug
            """);

        assertEquals("base,extra,debug,attlsServer,attlsClient",
            properties.get("spring.profiles.active"));
    }

    @Test
    void givenLegacyGatewayProfilesAndLogLevel_whenDerived_thenTheyAreUsed() {
        Map<String, Object> properties = derive("""
            components:
              gateway:
                spring:
                  profiles:
                    active: legacy-base
                logging:
                  level: warn
            """);

        assertEquals("legacy-base,warn", properties.get("spring.profiles.active"));
    }

    @Test
    void givenServerSslDisabled_whenDerived_thenExternalProtocolAndUrlAreHttp() {
        ZoweYamlDerivationContext context = ZoweYamlDerivationTestSupport.context("""
            zowe:
              externalDomains:
                - myhost
              externalPort: 7554
            components:
              apiml:
                server:
                  ssl:
                    enabled: false
            """, ENV);
        ZoweYamlAttlsDerivation derivation = new ZoweYamlAttlsDerivation(context);
        Map<String, Object> properties = derivation.derive();

        assertEquals("http", derivation.externalProtocol());
        assertEquals("false", properties.get("server.ssl.enabled"));
        assertEquals("http://myhost:7554", properties.get("apiml.service.externalUrl"));
    }

    @Test
    void givenLegacyDiscoverySslDisabled_whenDerived_thenExternalProtocolIsHttp() {
        ZoweYamlDerivationContext context = ZoweYamlDerivationTestSupport.context("""
            zowe:
              externalDomains:
                - myhost
              externalPort: 7554
            components:
              discovery:
                server:
                  ssl:
                    enabled: false
            """, ENV);
        ZoweYamlAttlsDerivation derivation = new ZoweYamlAttlsDerivation(context);

        assertEquals("http", derivation.externalProtocol());
    }

    @Test
    void givenExternalDomainOrPortMissing_whenDerived_thenNoExternalUrlIsProduced() {
        Map<String, Object> noPort = derive("""
            zowe:
              externalDomains:
                - myhost
            """);
        Map<String, Object> noDomain = derive("""
            zowe:
              externalPort: 7554
            """);

        assertFalse(noPort.containsKey("apiml.service.externalUrl"));
        assertFalse(noDomain.containsKey("apiml.service.externalUrl"));
    }

    @Test
    void givenGatewayAndDiscoveryPorts_whenDerived_thenUrlsUseTheMergedValues() {
        Map<String, Object> properties = derive("""
            zowe:
              externalDomains:
                - myhost
            components:
              gateway:
                port: 7777
              discovery:
                port: 8888
            """);

        assertEquals("https://myhost:8888/eureka/", properties.get("apiml.discovery.allPeersUrls"));
        assertEquals("https://myhost:7777/zss/api/v1/saf-auth",
            properties.get("apiml.security.authorization.endpoint.url"));
    }

    @Test
    void givenInternalUrlConfig_whenSet_thenComponentsAndLegacyGatewayValuesWin() {
        Map<String, Object> properties = derive("""
            components:
              gateway:
                apiml:
                  security:
                    authorization:
                      endpoint:
                        url: https://legacy/zss
              apiml:
                apiml:
                  security:
                    authorization:
                      endpoint:
                        url: https://component/zss
                    saf:
                      urls:
                        authenticate: https://component/saf/auth
            """);

        assertEquals("https://component/zss", properties.get("apiml.security.authorization.endpoint.url"));
        assertEquals("https://component/saf/auth", properties.get("apiml.security.saf.urls.authenticate"));
        assertEquals("https://myhost:7554/zss/api/v1/saf/verify",
            properties.get("apiml.security.saf.urls.verify"));
    }

    @Test
    void givenCorsEnabledConfig_whenNoAttls_thenConfigValueIsUsed() {
        assertEquals("true", derive("""
            components:
              apiml:
                apiml:
                  service:
                    corsEnabled: true
            """).get("apiml.service.corsEnabled"));
        assertEquals("true", derive("""
            components:
              gateway:
                apiml:
                  service:
                    corsEnabled: true
            """).get("apiml.service.corsEnabled"));
    }

}
