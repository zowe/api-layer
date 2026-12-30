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

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.zowe.apiml.message.yaml.YamlMessageServiceInstance;
import org.zowe.apiml.registry.InMemoryServiceRegistry;
import org.zowe.apiml.registry.RegistrationKind;
import org.zowe.apiml.registry.RegistrySettings;
import org.zowe.apiml.registry.codec.RegistryCodec;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.ServiceInstance;
import org.zowe.registrytest.GenericExceptionAdvice;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The modulith runs the generic {@code ApimlExceptionHandler} ({@code @ExceptionHandler(Exception.class)}) next to the
 * registry advice. Spring resolves an exception with the FIRST advice that can handle it, not with the most specific
 * one, so without an explicit order the generic advice answered HTTP 500 ZWEAO500E for every refused registry write in
 * the modulith, although the standalone discovery service answers 400/403 with the ZWEAD message.
 */
class ReactiveRegistryErrorResponseTest {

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
        register(Map.of());
    }

    private void register(Map<String, String> metadata) {
        registry.register(ServiceInstance.builder()
            .instanceId(ID)
            .appName(APP)
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(10010, true)
            .vipAddress("gateway")
            .status(InstanceStatus.UP)
            .lease(Lease.renewable(30, 90, NOW))
            .metadata(metadata)
            .build(), RegistrationKind.DYNAMIC);
    }

    private WebTestClient client() {
        return WebTestClient
            .bindToController(new ReactiveRegistryController(registry, new RegistryCodec()))
            // The generic advice is listed first: that is the order the modulith falls back to when neither advice
            // declares a precedence, and it is the order that made a refused write a 500.
            .controllerAdvice(new GenericExceptionAdvice(),
                new RegistryExceptionHandler(YamlMessageServiceInstance.getInstance()))
            .build();
    }

    @Test
    @DisplayName("a restricted metadata update answers 400 with the ZWEAD709 message, not the generic 500")
    void restrictedMetadataUpdateAnswers400() {
        client().put().uri("/eureka/apps/" + APP + "/" + ID + "/metadata?apiml.authentication.scheme=x509").exchange()
            .expectStatus().isBadRequest()
            .expectBody(String.class).value(body -> assertTrue(body.contains("ZWEAD709"), body));
    }

    @Test
    @DisplayName("a metadata update over the entry limit answers 400 with the ZWEAD711 message, not the generic 500")
    void capacityRefusalAnswers400() {
        Map<String, String> metadata = new LinkedHashMap<>();
        for (int i = 0; i < METADATA_LIMIT; i++) {
            metadata.put("apiml.test.key" + i, "v" + i);
        }
        registry.updateMetadata(APP, ID, metadata);

        client().put().uri("/eureka/apps/" + APP + "/" + ID + "/metadata?extra.key=value").exchange()
            .expectStatus().isBadRequest()
            .expectBody(String.class).value(body -> assertTrue(body.contains("ZWEAD711"), body));
    }

}
