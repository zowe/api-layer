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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.zowe.apiml.registry.InMemoryServiceRegistry;
import org.zowe.apiml.registry.RegistrationKind;
import org.zowe.apiml.registry.RegistrySettings;
import org.zowe.apiml.registry.codec.RegistryCodec;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The reactive adapter the modulith serves {@code /eureka} with. Every endpoint delegates to
 * {@link RegistryEndpoints}; what this asserts is the HTTP shape of the delegation: status codes, headers and
 * bodies on the wire, including the empty 404 that carries no content type at all.
 */
class ReactiveRegistryControllerTest {

    private static final long NOW = 1_700_000_000_000L;

    private InMemoryServiceRegistry registry;
    private WebTestClient client;

    @BeforeEach
    void setUp() {
        registry = new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), () -> NOW);
        registry.register(ServiceInstance.builder()
            .instanceId("localhost:reactive:10015")
            .appName("REACTIVE")
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(10015, true)
            .vipAddress("reactive")
            .secureVipAddress("reactive")
            .status(InstanceStatus.UP)
            .lease(Lease.renewable(30, 90, NOW))
            .build(), RegistrationKind.DYNAMIC);
        client = WebTestClient.bindToController(
            new ReactiveRegistryController(registry, new RegistryCodec())).build();
    }

    @Test
    @DisplayName("GET /eureka/apps and its trailing-slash form serve the applications in the negotiated syntax")
    void applicationsAndTrailingSlash() {
        client.get().uri("/eureka/apps").header("Accept", "application/json").exchange()
            .expectStatus().isOk()
            .expectHeader().contentType(MediaType.APPLICATION_JSON)
            .expectBody(String.class).value(body -> org.junit.jupiter.api.Assertions.assertTrue(body.contains("REACTIVE")));

        client.get().uri("/eureka/apps/").exchange()
            .expectStatus().isOk()
            .expectHeader().contentType(MediaType.APPLICATION_XML)
            .expectBody(String.class).value(body -> org.junit.jupiter.api.Assertions.assertTrue(body.contains("<applications>")));
    }

    @Test
    void deltaEndpointServesTheDelta() {
        client.get().uri("/eureka/apps/delta").header("Accept", "application/json").exchange()
            .expectStatus().isOk()
            .expectHeader().contentType(MediaType.APPLICATION_JSON)
            .expectBody(String.class).value(body -> org.junit.jupiter.api.Assertions.assertTrue(body.contains("REACTIVE")));
    }

    @Test
    void applicationInstanceAndInstanceByIdEndpoints() {
        client.get().uri("/eureka/apps/REACTIVE").header("Accept", "application/json").exchange()
            .expectStatus().isOk()
            .expectBody(String.class).value(body -> org.junit.jupiter.api.Assertions.assertTrue(body.contains("REACTIVE")));

        client.get().uri("/eureka/apps/REACTIVE/localhost:reactive:10015").header("Accept", "application/json").exchange()
            .expectStatus().isOk()
            .expectBody(String.class).value(body -> org.junit.jupiter.api.Assertions.assertTrue(body.contains("localhost:reactive:10015")));

        client.get().uri("/eureka/instances/localhost:reactive:10015").header("Accept", "application/json").exchange()
            .expectStatus().isOk()
            .expectBody(String.class).value(body -> org.junit.jupiter.api.Assertions.assertTrue(body.contains("localhost:reactive:10015")));

        client.get().uri("/eureka/apps/NOSUCHAPP").exchange()
            .expectStatus().isNotFound()
            .expectHeader().doesNotExist("Content-Type")
            .expectBody().isEmpty();
    }

    @Test
    void vipAndSecureVipEndpoints() {
        client.get().uri("/eureka/vips/reactive").header("Accept", "application/json").exchange()
            .expectStatus().isOk()
            .expectBody(String.class).value(body -> org.junit.jupiter.api.Assertions.assertTrue(body.contains("REACTIVE")));

        client.get().uri("/eureka/svips/reactive").header("Accept", "application/json").exchange()
            .expectStatus().isOk()
            .expectBody(String.class).value(body -> org.junit.jupiter.api.Assertions.assertTrue(body.contains("REACTIVE")));
    }

    @Test
    @DisplayName("registration, renewal, status override, metadata update and cancellation work over reactive HTTP")
    void writeEndpoints() {
        String payload = """
            {"instance":{"instanceId":"localhost:newreactive:10016","app":"NEWREACTIVE",\
            "hostName":"localhost","ipAddr":"127.0.0.1","status":"UP",\
            "dataCenterInfo":{"name":"MyOwn"},"port":{"$":10016,"@enabled":"true"}}}""";

        client.post().uri("/eureka/apps/NEWREACTIVE")
            .contentType(MediaType.APPLICATION_JSON).bodyValue(payload).exchange()
            .expectStatus().isNoContent();
        org.junit.jupiter.api.Assertions.assertTrue(
            registry.instance("NEWREACTIVE", "localhost:newreactive:10016").isPresent());

        client.put().uri("/eureka/apps/NEWREACTIVE/localhost:newreactive:10016").exchange()
            .expectStatus().isOk();

        client.put().uri("/eureka/apps/NEWREACTIVE/localhost:newreactive:10016/status?value=OUT_OF_SERVICE").exchange()
            .expectStatus().isOk();

        client.delete().uri("/eureka/apps/NEWREACTIVE/localhost:newreactive:10016/status").exchange()
            .expectStatus().isOk();

        client.put().uri("/eureka/apps/NEWREACTIVE/localhost:newreactive:10016/metadata?apiml.service.title=New")
            .exchange()
            .expectStatus().isOk();
        org.junit.jupiter.api.Assertions.assertEquals("New",
            registry.instance("NEWREACTIVE", "localhost:newreactive:10016")
                .orElseThrow().metadata().get("apiml.service.title"));

        client.delete().uri("/eureka/apps/NEWREACTIVE/localhost:newreactive:10016").exchange()
            .expectStatus().isOk();
        org.junit.jupiter.api.Assertions.assertTrue(
            registry.instance("NEWREACTIVE", "localhost:newreactive:10016").isEmpty());
    }

    @Test
    @DisplayName("a core registration cannot be replaced, cancelled, overridden or rewritten by a client")
    void coreRegistrationIsReadOnlyForClients() {
        var core = registry.instance("REACTIVE", "localhost:reactive:10015").orElseThrow();
        registry.register(core.toBuilder().hostName("core-host").build(), RegistrationKind.CORE);

        client.delete().uri("/eureka/apps/REACTIVE/localhost:reactive:10015").exchange()
            .expectStatus().isOk();
        client.put().uri("/eureka/apps/REACTIVE/localhost:reactive:10015/status?value=OUT_OF_SERVICE").exchange()
            .expectStatus().isOk();
        client.delete().uri("/eureka/apps/REACTIVE/localhost:reactive:10015/status").exchange()
            .expectStatus().isOk();
        client.put().uri("/eureka/apps/REACTIVE/localhost:reactive:10015/metadata?apiml.service.title=Evil")
            .exchange()
            .expectStatus().isOk();

        var stored = registry.instance("REACTIVE", "localhost:reactive:10015").orElseThrow();
        assertEquals("core-host", stored.hostName(), "the core definition must still be the one this node loaded");
        assertEquals(InstanceStatus.UP, stored.effectiveStatus());
        assertEquals(InstanceStatus.UNKNOWN, stored.overriddenStatus());
        assertFalse(stored.metadata().containsKey("apiml.service.title"));
        assertTrue(stored.lease().permanent());
    }

    @ParameterizedTest
    @CsvSource({", UNKNOWN", "DOWN, DOWN", "UNKNOWN, UNKNOWN"})
    void clearingAnOverrideRestoresTheRequestedStatus(String value, InstanceStatus expected) {
        var service = registry.instance("REACTIVE", "localhost:reactive:10015").orElseThrow();
        registry.overrideStatus(service.appName(), service.instanceId(), InstanceStatus.OUT_OF_SERVICE, false);

        String path = "/eureka/apps/REACTIVE/localhost:reactive:10015/status";
        client.delete().uri(value == null ? path : path + "?value=" + value).exchange()
            .expectStatus().isOk();

        var restored = registry.instance(service.appName(), service.instanceId()).orElseThrow();
        assertEquals(expected, restored.effectiveStatus());
        assertEquals(InstanceStatus.UNKNOWN, restored.overriddenStatus());
    }

    @Test
    void statusEndpointServesJson() {
        client.get().uri("/eureka/status").exchange()
            .expectStatus().isOk()
            .expectHeader().contentType(MediaType.APPLICATION_JSON)
            .expectBody(String.class).value(body -> {
                org.junit.jupiter.api.Assertions.assertTrue(body.contains("\"registrySize\""));
                org.junit.jupiter.api.Assertions.assertTrue(body.contains("REACTIVE"));
            });
    }

    @Test
    void replicationEndpointAnswersPerItemStatusCodes() {
        String batch = """
            {"replicationList":[\
            {"appName":"REACTIVE","id":"localhost:reactive:10015","action":"Heartbeat"},\
            {"appName":"GHOST","id":"localhost:ghost:1","action":"Heartbeat"}]}""";

        client.post().uri("/eureka/peerreplication/batch/")
            .contentType(MediaType.APPLICATION_JSON).bodyValue(batch).exchange()
            .expectStatus().isOk()
            .expectHeader().contentType(MediaType.APPLICATION_JSON)
            .expectBody(String.class).value(body -> {
                org.junit.jupiter.api.Assertions.assertTrue(body.contains("\"statusCode\":200"));
                org.junit.jupiter.api.Assertions.assertTrue(body.contains("\"statusCode\":404"));
            });
    }

}
