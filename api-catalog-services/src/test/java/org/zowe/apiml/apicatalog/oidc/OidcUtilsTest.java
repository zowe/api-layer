/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.oidc;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.env.MockEnvironment;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OidcUtilsTest {

    private Logger oidcUtilsLogger;
    private ListAppender<ILoggingEvent> logAppender;

    @BeforeEach
    void attachLogAppender() {
        oidcUtilsLogger = (Logger) LoggerFactory.getLogger(OidcUtils.class);
        logAppender = new ListAppender<>();
        logAppender.start();
        oidcUtilsLogger.addAppender(logAppender);
    }

    @AfterEach
    void detachLogAppender() {
        oidcUtilsLogger.detachAppender(logAppender);
    }

    private boolean hasLogContaining(String fragment) {
        return logAppender.list.stream()
            .map(ILoggingEvent::getFormattedMessage)
            .anyMatch(msg -> msg.contains(fragment));
    }

    @Nested
    class WhenReadingFromSpringEnvironment {

        @Test
        void givenRegistrationAndProviderProperties_whenGetOidcProvider_thenReturnSortedDistinctIds() {
            MockEnvironment env = new MockEnvironment()
                .withProperty("spring.security.oauth2.client.registration.okta.clientId", "id1")
                .withProperty("spring.security.oauth2.client.provider.azure.authorizationUri", "https://example.com/auth")
                .withProperty("spring.security.oauth2.client.provider.okta.tokenUri", "https://example.com/token");

            List<String> providers = OidcUtils.getOidcProvider(env, Map.of());

            assertEquals(List.of("azure", "okta"), providers);
            assertFalse(hasLogContaining("Deprecated environment configuration"));
        }

        @Test
        void givenNonMapScalarProperty_whenGetOidcProvider_thenIgnoreGracefully() {
            MockEnvironment env = new MockEnvironment()
                .withProperty("spring.security.oauth2.client.registration", "invalid-scalar")
                .withProperty("spring.security.oauth2.client.provider.keycloak.tokenUri", "https://example.com/token");

            List<String> providers = OidcUtils.getOidcProvider(env, Map.of());

            assertEquals(List.of("keycloak"), providers);
        }

        @Test
        void givenNoConfiguration_whenGetOidcProvider_thenReturnEmptyList() {
            assertTrue(OidcUtils.getOidcProvider(new MockEnvironment(), Map.of()).isEmpty());
            assertTrue(OidcUtils.getOidcProvider(null, null).isEmpty());
        }
    }

    @Nested
    class WhenReadingFromLegacyEnvironmentVariables {

        @Test
        void givenConfigsPrefixEnv_whenGetOidcProvider_thenReturnIdsAndWarn() {
            Map<String, String> env = Map.of(
                "ZWE_configs_spring_security_oauth2_client_registration_okta_clientId", "abc",
                "ZWE_configs_spring_security_oauth2_client_provider_ping_tokenUri", "https://ping.example/token"
            );

            List<String> providers = OidcUtils.getOidcProvider(null, env);

            assertEquals(List.of("okta", "ping"), providers);
            assertTrue(hasLogContaining("ZWE_configs_spring_security_oauth2_client_*"));
        }

        @Test
        void givenLegacyGatewayPrefixEnv_whenGetOidcProvider_thenReturnIdsAndWarn() {
            Map<String, String> env = Map.of(
                "ZWE_components_gateway_spring_security_oauth2_client_provider_oidc1_authorizationUri", "https://example/auth",
                "ZWE_components_gateway_spring_security_oauth2_client_registration_oidc2_clientId", "id2"
            );

            List<String> providers = OidcUtils.getOidcProvider(null, env);

            assertEquals(List.of("oidc1", "oidc2"), providers);
            assertTrue(hasLogContaining("ZWE_components_gateway_spring_security_oauth2_client_*"));
        }

        @Test
        void givenNullAndUnrecognizedKeys_whenGetOidcProvider_thenSkipThem() {
            Map<String, String> env = new HashMap<>();
            env.put(null, "ignored");
            env.put("ZWE_configs_spring_security_oauth2_client_other_foo_bar", "ignored");
            env.put("ZWE_configs_spring_security_oauth2_client_registration_short", "ignored");
            env.put("ZWE_configs_spring_security_oauth2_client_registration_ _clientId", "ignored");
            env.put("ZWE_configs_spring_security_oauth2_client_provider_valid_tokenUri", "https://example/token");

            List<String> providers = OidcUtils.getOidcProvider(null, env);

            assertEquals(List.of("valid"), providers);
        }

        @Test
        void givenSpringEnvironmentAndLegacyEnv_whenGetOidcProvider_thenReturnMergedSortedDistinctIds() {
            MockEnvironment springEnv = new MockEnvironment()
                .withProperty("spring.security.oauth2.client.registration.okta.clientId", "yaml-id");
            Map<String, String> env = Map.of(
                "ZWE_configs_spring_security_oauth2_client_registration_okta_clientId", "env-id",
                "ZWE_configs_spring_security_oauth2_client_provider_azure_tokenUri", "https://azure/token",
                "ZWE_components_gateway_spring_security_oauth2_client_provider_legacy_tokenUri", "https://legacy/token"
            );

            List<String> providers = OidcUtils.getOidcProvider(springEnv, env);

            assertEquals(List.of("azure", "legacy", "okta"), providers);
        }
    }

}
