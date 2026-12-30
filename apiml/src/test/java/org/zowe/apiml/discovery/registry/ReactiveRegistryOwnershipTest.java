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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.zowe.apiml.discovery.registry.interceptor.OwnershipInterceptor;
import org.zowe.apiml.message.yaml.YamlMessageServiceInstance;
import org.zowe.apiml.registry.InMemoryServiceRegistry;
import org.zowe.apiml.registry.RegistrationKind;
import org.zowe.apiml.registry.RegistrySettings;
import org.zowe.apiml.registry.codec.RegistryCodec;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.ServiceInstance;
import org.zowe.apiml.registry.spi.RegistryCaller;

import java.security.cert.X509Certificate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * R-2 (A4) and D6 over the reactive adapter the modulith serves the registry API with: the authenticated caller
 * is taken from the reactive security context, the ownership policy decides on it, and a restricted metadata key
 * is refused with a 400 that carries the message - for an owner as well.
 */
class ReactiveRegistryOwnershipTest {

    private static final long NOW = 1_700_000_000_000L;
    private static final String OWNER_SUBJECT = "CN=service-b,OU=api,O=Zowe";
    private static final String OTHER_SUBJECT = "CN=service-a,OU=api,O=Zowe";
    private static final String MAPPING = OWNER_SUBJECT + "=>serviceb";
    private static final String APP = "SERVICEB";
    private static final String ID = "localhost:serviceb:10010";
    private static final String METADATA_PATH = "/eureka/apps/" + APP + "/" + ID + "/metadata";
    private static final String PEER_SUBJECT = "CN=discovery-2,OU=api,O=Zowe";
    private static final String REPLICATION_PATH = "/eureka/peerreplication/batch";
    private static final String REPLICATED_ID = "localhost:servicec:10012";

    private static String replicationBatch() {
        return """
            {"replicationList":[{"appName":"SERVICEC","id":"%s","action":"Register",\
            "instanceInfo":{"instanceId":"%s","app":"SERVICEC","hostName":"localhost","ipAddr":"127.0.0.1",\
            "status":"UP","dataCenterInfo":{"name":"MyOwn"},"port":{"$":10010,"@enabled":"true"}}}]}\
            """.formatted(REPLICATED_ID, REPLICATED_ID);
    }

    private InMemoryServiceRegistry registry;

    @BeforeAll
    static void loadMessages() {
        YamlMessageServiceInstance.getInstance().loadMessages("/discovery-log-messages.yml");
    }

    @BeforeEach
    void setUp() {
        registry = new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), () -> NOW);
    }

    private void ownership(OwnershipInterceptor.Mode mode, String mapping) {
        ownership(mode, mapping, "");
    }

    private void ownership(OwnershipInterceptor.Mode mode, String mapping, String peers) {
        registry = new InMemoryServiceRegistry(RegistrySettings.defaults(),
            List.of(new OwnershipInterceptor(mode, mapping, peers)), () -> NOW);
        registry.register(ServiceInstance.builder()
            .instanceId(ID)
            .appName(APP)
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(10010, true)
            .vipAddress("serviceb")
            .secureVipAddress("serviceb")
            .status(InstanceStatus.UP)
            .lease(Lease.renewable(30, 90, NOW))
            .build(), RegistrationKind.DYNAMIC, RegistryCaller.ofCertificate(OWNER_SUBJECT));
    }

    private static Authentication certificateAuthentication(String subject) {
        X509Certificate certificate = mock(X509Certificate.class);
        when(certificate.getSubjectX500Principal())
            .thenReturn(new javax.security.auth.x500.X500Principal(subject));
        return new UsernamePasswordAuthenticationToken(
            "certificate-caller", new X509Certificate[] {certificate}, List.of());
    }

    private WebTestClient client(Authentication authentication) {
        WebTestClient.ControllerSpec spec = WebTestClient
            .bindToController(new ReactiveRegistryController(registry, new RegistryCodec()))
            .controllerAdvice(new RegistryExceptionHandler(YamlMessageServiceInstance.getInstance()));
        if (authentication == null) {
            return spec.build();
        }
        return spec.webFilter((exchange, chain) ->
            chain.filter(exchange).contextWrite(ReactiveSecurityContextHolder.withAuthentication(authentication)))
            .build();
    }

    private void assertRestrictedMessageBody(String body, String expectedKey, String expectedText) {
        assertTrue(body.contains(expectedKey), body);
        assertTrue(body.contains(expectedText), body);
    }

    @Test
    @DisplayName("enforce refuses a metadata PUT by service A on service B's instance and leaves it unchanged")
    void enforceRefusesAnotherServicesMetadataPut() {
        ownership(OwnershipInterceptor.Mode.ENFORCE, MAPPING);
        client(certificateAuthentication(OTHER_SUBJECT))
            .put().uri(METADATA_PATH + "?apiml.service.title=Hijacked").exchange()
            .expectStatus().isForbidden()
            .expectBody(String.class).value(body -> {
                assertTrue(body.contains("org.zowe.apiml.discovery.registry.ownershipDenied"), body);
                assertTrue(body.contains(OTHER_SUBJECT), body);
                assertTrue(body.contains("serviceb"), body);
            });

        assertFalse(registry.instance(APP, ID).orElseThrow().metadata().containsKey("apiml.service.title"));
    }

    @Test
    @DisplayName("enforce lets the mapped owner update its own metadata")
    void enforceAllowsTheOwner() {
        ownership(OwnershipInterceptor.Mode.ENFORCE, MAPPING);
        client(certificateAuthentication(OWNER_SUBJECT))
            .put().uri(METADATA_PATH + "?apiml.service.title=Renamed").exchange()
            .expectStatus().isOk();

        assertEquals("Renamed", registry.instance(APP, ID).orElseThrow()
            .metadata().get("apiml.service.title"));
    }

    @Test
    @DisplayName("enforce refuses a request that arrives without a caller identity")
    void unidentifiedRequestIsRefusedInEnforce() {
        ownership(OwnershipInterceptor.Mode.ENFORCE, MAPPING);
        client(null)
            .delete().uri("/eureka/apps/" + APP + "/" + ID).exchange()
            .expectStatus().isForbidden();

        assertTrue(registry.instance(APP, ID).isPresent());
    }

    @Test
    @DisplayName("warn allows a non-owner write through")
    void warnAllowsTheWrite() {
        ownership(OwnershipInterceptor.Mode.WARN, MAPPING);
        client(certificateAuthentication(OTHER_SUBJECT))
            .put().uri(METADATA_PATH + "?apiml.service.title=Renamed").exchange()
            .expectStatus().isOk();

        assertEquals("Renamed", registry.instance(APP, ID).orElseThrow()
            .metadata().get("apiml.service.title"));
    }

    @Test
    @DisplayName("a restricted metadata key answers 400 with the message, even for the owner")
    void restrictedMetadataKeyIsRefusedForTheOwner() {
        ownership(OwnershipInterceptor.Mode.ENFORCE, MAPPING);
        client(certificateAuthentication(OWNER_SUBJECT))
            .put().uri(METADATA_PATH + "?apiml.authentication.scheme=zoweJwt").exchange()
            .expectStatus().isBadRequest()
            .expectBody(String.class).value(body -> assertRestrictedMessageBody(body,
                "org.zowe.apiml.discovery.registry.metadataUpdateRestricted", "apiml.authentication.scheme"));

        assertFalse(registry.instance(APP, ID).orElseThrow().metadata().containsKey("apiml.authentication.scheme"));
    }

    @Test
    @DisplayName("enforce refuses a replication batch from a non-peer over the reactive adapter and applies nothing")
    void enforceRefusesANonPeerReplicationBatch() {
        ownership(OwnershipInterceptor.Mode.ENFORCE, MAPPING, PEER_SUBJECT);

        client(certificateAuthentication(OTHER_SUBJECT))
            .post().uri(REPLICATION_PATH).contentType(MediaType.APPLICATION_JSON).bodyValue(replicationBatch())
            .exchange()
            .expectStatus().isForbidden()
            .expectBody(String.class).value(body -> {
                assertTrue(body.contains("org.zowe.apiml.discovery.registry.peerReplicationDenied"), body);
                assertTrue(body.contains(OTHER_SUBJECT), body);
            });

        assertTrue(registry.instance("SERVICEC", "localhost:servicec:10012").isEmpty());
    }

    @Test
    @DisplayName("enforce applies a replication batch from a configured peer over the reactive adapter")
    void enforceAppliesAConfiguredPeerReplicationBatch() {
        ownership(OwnershipInterceptor.Mode.ENFORCE, MAPPING, PEER_SUBJECT);

        client(certificateAuthentication(PEER_SUBJECT))
            .post().uri(REPLICATION_PATH).contentType(MediaType.APPLICATION_JSON).bodyValue(replicationBatch())
            .exchange()
            .expectStatus().isOk();

        assertTrue(registry.instance("SERVICEC", "localhost:servicec:10012").isPresent());
    }

}
