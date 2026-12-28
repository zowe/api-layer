/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.registry.client.spring;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * How a service finds its Discovery Service instances in {@code apiml.registry.client.serviceUrl.*}.
 * <p>
 * The zone value is a comma-separated list that is pasted into zowe.yaml and start scripts, so trailing commas,
 * padding spaces and an empty or absent zone entry are all normal input rather than errors.
 */
class RegistryFetchPropertiesTest {

    @Test
    @DisplayName("A comma-separated zone is split, trimmed, and blank entries are ignored")
    void thenTheZoneIsSplitIntoUsableUrls() {
        RegistryFetchProperties config = new RegistryFetchProperties();
        Map<String, String> zones = new LinkedHashMap<>();
        zones.put("defaultZone", "https://localhost:10011/eureka/, https://localhost:10021/eureka/ ,");
        zones.put("empty", "   ");
        zones.put("absent", null);
        config.setServiceUrl(zones);

        assertEquals(List.of("https://localhost:10011/eureka/", "https://localhost:10021/eureka/"),
            config.discoveryServiceUrls(),
            "a blank, empty or missing entry must not become an empty URL the transport would call");
    }

    @Test
    @DisplayName("No configured zone yields no URLs, which the autoconfiguration refuses at start-up")
    void thenNoZoneYieldsNoUrls() {
        RegistryFetchProperties config = new RegistryFetchProperties();

        assertTrue(config.discoveryServiceUrls().isEmpty());
    }

    @Test
    @DisplayName("A single zone without trailing punctuation is kept as it is")
    void thenASingleUrlIsKept() {
        RegistryFetchProperties config = new RegistryFetchProperties();
        config.setServiceUrl(Map.of("defaultZone", "https://discovery.example.com:10011/eureka/"));

        assertEquals(List.of("https://discovery.example.com:10011/eureka/"), config.discoveryServiceUrls());
        assertFalse(config.discoveryServiceUrls().isEmpty());
    }

}
