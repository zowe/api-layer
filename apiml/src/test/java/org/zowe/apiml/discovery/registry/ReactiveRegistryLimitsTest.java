/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.discovery.registry;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.zowe.apiml.message.yaml.YamlMessageServiceInstance;
import org.zowe.apiml.registry.InMemoryServiceRegistry;
import org.zowe.apiml.registry.RegistrationKind;
import org.zowe.apiml.registry.RegistrySettings;
import org.zowe.apiml.registry.codec.RegistryCodec;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * R-7 over the reactive adapter the modulith serves the registry API with: a registration over the default
 * metadata entry limit answers 400 with the ZWEAD711 message and stores nothing - not 500, and not 204.
 */
class ReactiveRegistryLimitsTest {

    private static final long NOW = 1_700_000_000_000L;
    private static final String APP = "GATEWAY";
    private static final String ID = "localhost:gateway:10010";
    /** The documented default of apiml.registry.maxMetadataEntries. */
    private static final int METADATA_LIMIT = 256;

    private InMemoryServiceRegistry registry;

    @BeforeAll
    static void loadMessages() {
        YamlMessageServiceInstance.getInstance().loadMessages("/discovery-log-messages.yml");
    }

    @BeforeEach
    void setUp() {
        registry = new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), () -> NOW);
    }

    private WebTestClient client() {
        return WebTestClient
            .bindToController(new ReactiveRegistryController(registry, new RegistryCodec()))
            .controllerAdvice(new RegistryExceptionHandler(YamlMessageServiceInstance.getInstance()))
            .build();
    }

    private static String registrationJson(int metadataEntries) throws Exception {
        Map<String, String> metadata = new LinkedHashMap<>();
        for (int i = 0; i < metadataEntries; i++) {
            metadata.put("apiml.test.key" + i, "v" + i);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("instance", Map.of(
            "instanceId", ID,
            "app", APP,
            "hostName", "localhost",
            "ipAddr", "127.0.0.1",
            "status", "UP",
            "vipAddress", "gateway",
            "dataCenterInfo", Map.of("name", "MyOwn"),
            "port", Map.of("$", 10010, "@enabled", "true"),
            "leaseInfo", Map.of("renewalIntervalInSecs", 30, "durationInSecs", 90),
            "metadata", metadata));
        return new ObjectMapper().writeValueAsString(body);
    }

    @Test
    @DisplayName("a registration over the metadata entry limit answers 400 with the capacity message")
    void registrationOverMetadataLimitAnswers400() throws Exception {
        client().post().uri("/eureka/apps/" + APP)
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(registrationJson(METADATA_LIMIT + 1))
            .exchange()
            .expectStatus().isBadRequest()
            .expectBody(String.class).value(body -> {
                assertTrue(body.contains("org.zowe.apiml.discovery.registry.capacityExceeded"), body);
                assertTrue(body.contains("ZWEAD711W"), body);
                assertTrue(body.contains("apiml.registry.maxMetadataEntries"), body);
            });

        assertEquals(0, registry.size(), "the refused registration is not stored");
    }

    @Test
    @DisplayName("a registration at the metadata entry limit is accepted over the reactive adapter")
    void registrationAtMetadataLimitIsAccepted() throws Exception {
        client().post().uri("/eureka/apps/" + APP)
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(registrationJson(METADATA_LIMIT))
            .exchange()
            .expectStatus().isNoContent();

        assertEquals(METADATA_LIMIT, registry.instance(APP, ID).orElseThrow().metadata().size());
    }

    @Test
    @DisplayName("a metadata update over the metadata entry limit answers 400 and stores nothing")
    void metadataUpdateOverLimitAnswers400() throws Exception {
        Map<String, String> metadata = new LinkedHashMap<>();
        for (int i = 0; i < METADATA_LIMIT; i++) {
            metadata.put("apiml.test.key" + i, "v" + i);
        }
        registry.register(ServiceInstance.builder()
            .instanceId(ID)
            .appName(APP)
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(10010, true)
            .vipAddress("gateway")
            .status(InstanceStatus.UP)
            .metadata(metadata)
            .build(), RegistrationKind.DYNAMIC);

        client().put().uri("/eureka/apps/" + APP + "/" + ID + "/metadata?extra.key=value").exchange()
            .expectStatus().isBadRequest()
            .expectBody(String.class).value(body -> {
                assertTrue(body.contains("org.zowe.apiml.discovery.registry.capacityExceeded"), body);
                assertTrue(body.contains("apiml.registry.maxMetadataEntries"), body);
            });

        Map<String, String> stored = registry.instance(APP, ID).orElseThrow().metadata();
        assertEquals(METADATA_LIMIT, stored.size(), "the refused metadata update stores nothing");
        assertFalse(stored.containsKey("extra.key"));
    }

}
