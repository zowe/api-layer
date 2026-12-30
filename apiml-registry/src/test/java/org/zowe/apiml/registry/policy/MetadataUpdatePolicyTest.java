/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.registry.policy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.zowe.apiml.registry.RestrictedMetadataException;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * R-2 / D6: the metadata keys a post-registration update may not set or change.
 */
class MetadataUpdatePolicyTest {

    @ParameterizedTest
    @ValueSource(strings = {
        "apiml.authentication.scheme",
        "apiml.authentication.applid",
        "apiml.authentication.sso",
        "apiml.authentication.headers",
        "apiml.routes.1.gatewayUrl",
        "apiml.routes.1.serviceUrl",
        "apiml.routesX.evil.gatewayUrl",
        "apiml.routesX.evil.serviceUrl",
        "routed-services.1.gateway-url",
        "routed-servicesX.evil.gateway-url",
        "apiml.corsEnabled",
        "apiml.corsAllowedOrigins",
        "apiml.corsAllowedHeaders",
        "apiml.corsAllowCredentials",
        "apiml.corsAllowedMethods",
        "apiml.service.externalUrl",
        "apiml.service.supportClientCertForwarding",
        "apiml.enableUrlEncodedCharacters",
        "apiml.gateway.applyRateLimiterFilter",
        "apiml.gateway.rateLimiterCapacity",
        "apiml.gateway.rateLimiterTokens",
        "apiml.gateway.rateLimiterRefillDuration",
        "apiml.service.apimlId",
        "apiml.registrationType",
        "apiml.lb.type"
    })
    void securityRelevantKeysAreRestricted(String key) {
        assertTrue(MetadataUpdatePolicy.isRestricted(key));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "apiml.service.title",
        "apiml.service.description",
        "apiml.catalog.tile.title",
        "apiml.apiInfo.api-v1.externalUrl",
        "apiml.externalUrl",
        "apiml.connectTimeout",
        "custom.key"
    })
    void displayAndOtherKeysAreNotRestricted(String key) {
        assertFalse(MetadataUpdatePolicy.isRestricted(key));
    }

    @Test
    @DisplayName("a restricted key whose value would change is refused, with the key named and no value")
    void changedRestrictedKeyIsRefused() {
        Map<String, String> stored = Map.of("apiml.authentication.scheme", "x509");
        Map<String, String> incoming = Map.of("apiml.authentication.scheme", "zoweJwt",
            "apiml.service.title", "New");

        RestrictedMetadataException exception = assertThrows(RestrictedMetadataException.class,
            () -> MetadataUpdatePolicy.check(stored, incoming));

        assertEquals(java.util.List.of("apiml.authentication.scheme"), exception.keys());
        assertFalse(exception.getMessage().contains("zoweJwt"), "the supplied value is not echoed");
    }

    @Test
    @DisplayName("re-sending the current value of a restricted key is not a change")
    void unchangedRestrictedKeyPassesThrough() {
        Map<String, String> stored = Map.of("apiml.authentication.scheme", "x509", "apiml.corsEnabled", "true");

        MetadataUpdatePolicy.check(stored, Map.of("apiml.authentication.scheme", "x509"));
        MetadataUpdatePolicy.check(stored, Map.of("apiml.corsEnabled", "true", "apiml.service.title", "New"));
    }

    @Test
    @DisplayName("setting a restricted key that was absent, or blanking it, is a change")
    void settingOrRemovingARestrictedKeyIsRefused() {
        assertThrows(RestrictedMetadataException.class,
            () -> MetadataUpdatePolicy.check(Map.of(), Map.of("apiml.corsEnabled", "true")));
        assertThrows(RestrictedMetadataException.class,
            () -> MetadataUpdatePolicy.check(Map.of("apiml.routes.1.gatewayUrl", "api"),
                Map.of("apiml.routes.1.gatewayUrl", "")));
        assertThrows(RestrictedMetadataException.class,
            () -> MetadataUpdatePolicy.check(null, Map.of("apiml.corsAllowedOrigins", "https://example.org")));
    }

    @Test
    @DisplayName("only non-restricted keys and a null or empty update pass untouched")
    void nonRestrictedUpdatesPass() {
        MetadataUpdatePolicy.check(Map.of("apiml.service.title", "Old"),
            Map.of("apiml.service.title", "New", "apiml.catalog.tile.version", "2"));
        MetadataUpdatePolicy.check(Map.of(), Map.of());
        MetadataUpdatePolicy.check(Map.of(), null);
    }

}
