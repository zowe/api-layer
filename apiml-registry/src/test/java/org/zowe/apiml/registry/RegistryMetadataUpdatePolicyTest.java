/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.registry;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * R-2 / D6 at the registry boundary: the initial registration is not restricted - an onboarded service declares
 * its authentication scheme, routes and CORS settings there - but the post-registration metadata update may not
 * set or change them, and a refused update leaves the registry untouched.
 */
class RegistryMetadataUpdatePolicyTest {

    private static final long NOW = 1_700_000_000_000L;
    private static final String APP = "SERVICE";
    private static final String ID = "localhost:service:10010";

    private InMemoryServiceRegistry registry;

    @BeforeEach
    void setUp() {
        registry = new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), () -> NOW);
    }

    private static Map<String, String> registrationMetadata() {
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("apiml.authentication.scheme", "zoweJwt");
        metadata.put("apiml.routes.1.gatewayUrl", "api/v1");
        metadata.put("apiml.routes.1.serviceUrl", "/");
        metadata.put("apiml.corsEnabled", "true");
        metadata.put("apiml.corsAllowedOrigins", "https://www.zowe.org");
        metadata.put("apiml.service.externalUrl", "https://example.org/service");
        metadata.put("apiml.service.title", "Service");
        return metadata;
    }

    private ServiceInstance instance() {
        return ServiceInstance.builder()
            .instanceId(ID)
            .appName(APP)
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(10010, true)
            .vipAddress("service")
            .status(InstanceStatus.UP)
            .lease(Lease.renewable(30, 90, NOW))
            .metadata(registrationMetadata())
            .build();
    }

    private ServiceInstance stored() {
        return registry.instance(APP, ID).orElseThrow();
    }

    @Test
    @DisplayName("registration with authentication, route and CORS metadata keeps working")
    void registrationIsNotRestricted() {
        registry.register(instance(), RegistrationKind.DYNAMIC);

        Map<String, String> metadata = stored().metadata();
        assertEquals("zoweJwt", metadata.get("apiml.authentication.scheme"));
        assertEquals("api/v1", metadata.get("apiml.routes.1.gatewayUrl"));
        assertEquals("true", metadata.get("apiml.corsEnabled"));
        assertEquals("https://www.zowe.org", metadata.get("apiml.corsAllowedOrigins"));
    }

    @Test
    @DisplayName("a metadata update that changes a restricted key is refused and changes nothing")
    void restrictedKeysCannotBeChanged() {
        registry.register(instance(), RegistrationKind.DYNAMIC);
        long version = registry.version();

        for (String key : List.of(
            "apiml.authentication.scheme",
            "apiml.authentication.applid",
            "apiml.routes.1.gatewayUrl",
            "apiml.routes.2.serviceUrl",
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
        )) {
            RestrictedMetadataException exception = assertThrows(RestrictedMetadataException.class,
                () -> registry.updateMetadata(APP, ID, Map.of(key, "changed")), key);
            assertEquals(List.of(key), exception.keys());
        }

        assertEquals("zoweJwt", stored().metadata().get("apiml.authentication.scheme"));
        assertFalse(stored().metadata().containsKey("apiml.routes.2.serviceUrl"));
        assertFalse(stored().metadata().containsKey("apiml.service.apimlId"));
        assertEquals(version, registry.version());
        assertFalse(registry.delta().applications().stream()
            .flatMap(application -> application.instances().stream())
            .anyMatch(instance -> "changed".equals(instance.metadata().get("apiml.authentication.scheme"))));
    }

    @Test
    @DisplayName("a metadata update of an unrestricted key still applies and keeps the rest")
    void allowedKeysStillUpdate() {
        registry.register(instance(), RegistrationKind.DYNAMIC);

        assertTrue(registry.updateMetadata(APP, ID, Map.of("apiml.service.title", "Renamed")));

        Map<String, String> metadata = stored().metadata();
        assertEquals("Renamed", metadata.get("apiml.service.title"));
        assertEquals("zoweJwt", metadata.get("apiml.authentication.scheme"));
        assertEquals("true", metadata.get("apiml.corsEnabled"));
    }

    @Test
    @DisplayName("re-sending the stored value of a restricted key is not a change and is accepted")
    void resendingTheStoredRestrictedValueIsAccepted() {
        registry.register(instance(), RegistrationKind.DYNAMIC);

        assertTrue(registry.updateMetadata(APP, ID,
            Map.of("apiml.authentication.scheme", "zoweJwt", "apiml.service.title", "Renamed")));

        assertEquals("Renamed", stored().metadata().get("apiml.service.title"));
        assertEquals("zoweJwt", stored().metadata().get("apiml.authentication.scheme"));
    }

}
