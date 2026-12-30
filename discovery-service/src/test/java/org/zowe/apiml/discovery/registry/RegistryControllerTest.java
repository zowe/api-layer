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
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.registry.InMemoryServiceRegistry;
import org.zowe.apiml.registry.RegistrationKind;
import org.zowe.apiml.registry.RegistryEvent;
import org.zowe.apiml.registry.RegistrySettings;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.ServiceInstance;
import org.zowe.apiml.registry.spi.RegistrationInterceptor;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.emptyString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The /eureka HTTP surface, asserted against the contract captured from the Eureka-based service.
 * <p>
 * Standalone MockMvc rather than a Spring context: this exercises the controller and the registry together with
 * no servlet container and no Jersey, so it can run while the Eureka implementation is still wired into the
 * application. The status codes and representation rules below come from
 * {@code apiml-registry/src/test/resources/wire-contract/http-contract.json}.
 */
class RegistryControllerTest {

    private static final long NOW = 1_700_000_000_000L;

    private InMemoryServiceRegistry registry;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        registry = new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), () -> NOW);
        mvc = mockMvc(registry);
        registry.register(discoverableClient(), RegistrationKind.DYNAMIC);
    }

    private static MockMvc mockMvc(InMemoryServiceRegistry registry) {
        return MockMvcBuilders.standaloneSetup(
                new RegistryController(registry, new org.zowe.apiml.registry.codec.RegistryCodec()))
            .setControllerAdvice(new RegistryExceptionHandler(mock(MessageService.class)))
            .build();
    }

    private ServiceInstance discoverableClient() {
        return ServiceInstance.builder()
            .instanceId("localhost:discoverableclient:10012")
            .appName("DISCOVERABLECLIENT")
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(10012, true)
            .vipAddress("discoverableclient")
            .secureVipAddress("discoverableclient")
            .status(InstanceStatus.UP)
            .lease(Lease.renewable(30, 90, NOW))
            .putMetadata("apiml.service.title", "Discoverable Client")
            .build();
    }

    // -----------------------------------------------------------------------------------------------------
    // Representation selection - the measured rules
    // -----------------------------------------------------------------------------------------------------

    @Nested
    class Representation {

        @Test
        @DisplayName("no Accept header yields XML, because that is what the Eureka-based service does")
        void defaultsToXml() throws Exception {
            mvc.perform(get("/eureka/apps"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/xml"))
                .andExpect(content().string(containsString("<applications>")));
        }

        @Test
        @DisplayName("Accept: */* also yields XML - a wildcard is not an explicit JSON request")
        void wildcardAcceptAlsoYieldsXml() throws Exception {
            mvc.perform(get("/eureka/apps").header("Accept", "*/*"))
                .andExpect(content().contentType("application/xml"));
        }

        @Test
        void onlyAnExplicitJsonRequestYieldsJson() throws Exception {
            mvc.perform(get("/eureka/apps").header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/json"))
                .andExpect(content().string(containsString("\"applications\"")));
        }

        @Test
        void compactHeaderSelectsTheReducedProjection() throws Exception {
            String full = mvc.perform(get("/eureka/apps").header("Accept", "application/json"))
                .andReturn().getResponse().getContentAsString();
            String compact = mvc.perform(get("/eureka/apps")
                    .header("Accept", "application/json")
                    .header(RegistryRepresentation.EUREKA_ACCEPT_HEADER, "compact"))
                .andReturn().getResponse().getContentAsString();

            assertEquals(true, compact.length() < full.length(), "compact must be smaller than full");
            assertEquals(false, compact.contains("leaseInfo"), "compact drops the lease");
            assertEquals(true, full.contains("leaseInfo"));
        }

        @Test
        @DisplayName("an unknown ?regions= is accepted and ignored rather than rejected")
        void toleratesTheRegionsParameter() throws Exception {
            mvc.perform(get("/eureka/apps").param("regions", "eu-west-1"))
                .andExpect(status().isOk());
        }
    }

    // -----------------------------------------------------------------------------------------------------
    // The empty 404 - contractual
    // -----------------------------------------------------------------------------------------------------

    @Nested
    class NotFoundResponses {

        @Test
        @DisplayName("a missed read returns 404 with an empty body and no Content-Type")
        void missedReadsReturnAnEmpty404() throws Exception {
            for (String path : List.of(
                "/eureka/apps/NOSUCHAPP",
                "/eureka/apps/unknown-service-id/unknown-instance-id",
                "/eureka/instances/unknown-instance-id"
            )) {
                var response = mvc.perform(get(path))
                    .andExpect(status().isNotFound())
                    .andExpect(content().string(emptyString()))
                    .andReturn().getResponse();
                assertNull(response.getContentType(), path + " must not carry a Content-Type");
            }
        }

        @Test
        @DisplayName("a missed write returns 404 with an empty body - enablers use this to detect they must re-register")
        void missedWritesReturnAnEmpty404() throws Exception {
            mvc.perform(put("/eureka/apps/unknown-service-id/unknown-instance-id"))
                .andExpect(status().isNotFound())
                .andExpect(content().string(emptyString()));
            mvc.perform(delete("/eureka/apps/unknown-service-id/unknown-instance-id"))
                .andExpect(status().isNotFound())
                .andExpect(content().string(emptyString()));
            mvc.perform(put("/eureka/apps/unknown-service-id/unknown-instance-id/status")
                    .param("value", "OUT_OF_SERVICE"))
                .andExpect(status().isNotFound())
                .andExpect(content().string(emptyString()));
            mvc.perform(delete("/eureka/apps/unknown-service-id/unknown-instance-id/status"))
                .andExpect(status().isNotFound())
                .andExpect(content().string(emptyString()));
        }
    }

    // -----------------------------------------------------------------------------------------------------
    // Lifecycle over HTTP
    // -----------------------------------------------------------------------------------------------------

    @Nested
    class Lifecycle {

        @Test
        void registersFromAJsonBody() throws Exception {
            String payload = """
                {"instance":{"instanceId":"localhost:newservice:10099","app":"NEWSERVICE",\
                "hostName":"localhost","ipAddr":"127.0.0.1","vipAddress":"newservice","status":"UP",\
                "dataCenterInfo":{"name":"MyOwn"},\
                "port":{"$":10099,"@enabled":"true"}}}""";

            mvc.perform(post("/eureka/apps/NEWSERVICE")
                    .contentType("application/json")
                    .content(payload))
                .andExpect(status().isNoContent());

            assertEquals(true, registry.instance("NEWSERVICE", "localhost:newservice:10099").isPresent());
        }

        @Test
        @DisplayName("registers from an XML body, which is what the documented direct-onboarding path sends")
        void registersFromAnXmlBody() throws Exception {
            String payload = """
                <instance><instanceId>localhost:xmlservice:10098</instanceId><app>XMLSERVICE</app>\
                <hostName>localhost</hostName><ipAddr>127.0.0.1</ipAddr><vipAddress>xmlservice</vipAddress>\
                <dataCenterInfo><name>MyOwn</name></dataCenterInfo>\
                <status>UP</status><port enabled="true">10098</port></instance>""";

            mvc.perform(post("/eureka/apps/XMLSERVICE")
                    .contentType("application/xml")
                    .content(payload))
                .andExpect(status().isNoContent());

            var stored = registry.instance("XMLSERVICE", "localhost:xmlservice:10098").orElseThrow();
            assertEquals(10098, stored.port().port());
            assertEquals(true, stored.port().enabled());
        }

        @Test
        void renewsCancelsAndOverridesAKnownInstance() throws Exception {
            mvc.perform(put("/eureka/apps/DISCOVERABLECLIENT/localhost:discoverableclient:10012"))
                .andExpect(status().isOk());

            mvc.perform(put("/eureka/apps/DISCOVERABLECLIENT/localhost:discoverableclient:10012/status")
                    .param("value", "OUT_OF_SERVICE"))
                .andExpect(status().isOk());
            assertEquals(InstanceStatus.OUT_OF_SERVICE,
                registry.instance("DISCOVERABLECLIENT", "localhost:discoverableclient:10012")
                    .orElseThrow().status());

            mvc.perform(delete("/eureka/apps/DISCOVERABLECLIENT/localhost:discoverableclient:10012/status")
                    .param("value", "UP"))
                .andExpect(status().isOk());

            mvc.perform(delete("/eureka/apps/DISCOVERABLECLIENT/localhost:discoverableclient:10012"))
                .andExpect(status().isOk());
            assertEquals(0, registry.size());
        }

        @Test
        void clearingAnAbsentOverrideLeavesAnUnhealthyInstanceAlone() throws Exception {
            var service = discoverableClient().toBuilder().status(InstanceStatus.DOWN).build();
            registry.register(service, RegistrationKind.DYNAMIC);
            long version = registry.version();

            mvc.perform(delete("/eureka/apps/DISCOVERABLECLIENT/localhost:discoverableclient:10012/status"))
                .andExpect(status().isOk());

            assertEquals(InstanceStatus.DOWN, registry.instance(service.appName(), service.instanceId())
                .orElseThrow().effectiveStatus());
            assertEquals(version, registry.version());
        }

        @Test
        void clearingAnOverrideWithoutAValueRequestsFreshHealthOnRenewal() throws Exception {
            var service = discoverableClient();
            registry.overrideStatus(service.appName(), service.instanceId(), InstanceStatus.OUT_OF_SERVICE, false);
            String path = "/eureka/apps/DISCOVERABLECLIENT/localhost:discoverableclient:10012";
            mvc.perform(delete(path + "/status")).andExpect(status().isOk());
            assertEquals(InstanceStatus.UNKNOWN, registry.instance(service.appName(), service.instanceId())
                .orElseThrow().effectiveStatus());
            mvc.perform(put(path)).andExpect(status().isNotFound());
            registry.register(service, RegistrationKind.DYNAMIC);
            mvc.perform(put(path)).andExpect(status().isOk());
        }

        @Test
        void mergesMetadataFromQueryParameters() throws Exception {
            mvc.perform(put("/eureka/apps/DISCOVERABLECLIENT/localhost:discoverableclient:10012/metadata")
                    .param("apiml.externalUrl", "https://example.org"))
                .andExpect(status().isOk());

            var stored = registry.instance("DISCOVERABLECLIENT", "localhost:discoverableclient:10012")
                .orElseThrow();
            assertEquals("https://example.org", stored.metadata().get("apiml.externalUrl"));
            assertEquals("Discoverable Client", stored.metadata().get("apiml.service.title"),
                "existing metadata must survive the merge");
        }
    }

    // -----------------------------------------------------------------------------------------------------
    // Lookups and replication
    // -----------------------------------------------------------------------------------------------------

    @Test
    void servesVipAndSecureVipLookups() throws Exception {
        mvc.perform(get("/eureka/vips/discoverableclient").header("Accept", "application/json"))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("DISCOVERABLECLIENT")));
        mvc.perform(get("/eureka/svips/discoverableclient").header("Accept", "application/json"))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("DISCOVERABLECLIENT")));
    }

    @Test
    @DisplayName("a replicated heartbeat for an unknown instance answers 404, asking the peer to re-register")
    void replicationReportsPerItemStatus() throws Exception {
        String batch = """
            {"replicationList":[\
            {"appName":"DISCOVERABLECLIENT","id":"localhost:discoverableclient:10012","action":"Heartbeat"},\
            {"appName":"GHOST","id":"localhost:ghost:1","action":"Heartbeat"}]}""";

        String response = mvc.perform(post("/eureka/peerreplication/batch/")
                .contentType("application/json")
                .content(batch))
            .andExpect(status().isOk())
            .andExpect(content().contentType("application/json"))
            .andReturn().getResponse().getContentAsString();

        assertEquals(true, response.contains("\"statusCode\":200"));
        assertEquals(true, response.contains("\"statusCode\":404"),
            "the unknown instance must come back as 404 so the sender replicates a full registration");
    }

    @Test
    void appliesAReplicatedRegistration() throws Exception {
        String batch = """
            {"replicationList":[{"appName":"PEERSVC","id":"localhost:peersvc:10050","action":"Register",\
            "instanceInfo":{"instanceId":"localhost:peersvc:10050","app":"PEERSVC","hostName":"localhost",\
            "ipAddr":"127.0.0.1","vipAddress":"peersvc","status":"UP","dataCenterInfo":{"name":"MyOwn"},\
            "port":{"$":10050,"@enabled":"true"}}}]}""";

        mvc.perform(post("/eureka/peerreplication/batch/")
                .contentType("application/json")
                .content(batch))
            .andExpect(status().isOk());

        assertEquals(true, registry.instance("PEERSVC", "localhost:peersvc:10050").isPresent());
    }

    // -----------------------------------------------------------------------------------------------------
    // B1: registration validation
    // -----------------------------------------------------------------------------------------------------

    @Nested
    class RegistrationValidation {

        @Test
        @DisplayName("a body missing instanceId, appName, hostName, ipAddr or dataCenterInfo answers 400")
        void bodiesMissingRequiredFieldsAreRejected() throws Exception {
            for (String payload : List.of(
                // missing instanceId
                """
                {"instance":{"app":"JUNK","hostName":"localhost","ipAddr":"127.0.0.1",\
                "dataCenterInfo":{"name":"MyOwn"}}}""",
                // missing appName (and the path is not consulted for it)
                """
                {"instance":{"instanceId":"localhost:junk:10090","hostName":"localhost",\
                "ipAddr":"127.0.0.1","dataCenterInfo":{"name":"MyOwn"}}}""",
                // missing hostName
                """
                {"instance":{"instanceId":"localhost:junk:10090","app":"JUNK",\
                "ipAddr":"127.0.0.1","dataCenterInfo":{"name":"MyOwn"}}}""",
                // missing ipAddr
                """
                {"instance":{"instanceId":"localhost:junk:10090","app":"JUNK",\
                "hostName":"localhost","dataCenterInfo":{"name":"MyOwn"}}}""",
                // missing dataCenterInfo
                """
                {"instance":{"instanceId":"localhost:junk:10090","app":"JUNK",\
                "hostName":"localhost","ipAddr":"127.0.0.1"}}"""
            )) {
                mvc.perform(post("/eureka/apps/JUNK")
                        .contentType("application/json")
                        .content(payload))
                    .andExpect(status().isBadRequest());
            }

            assertTrue(registry.application("JUNK").isEmpty(),
                "none of the refused bodies may have been stored");
            assertEquals(1, registry.size(), "only the fixture instance may remain");
        }

        @Test
        @DisplayName("a path appName that disagrees with the body appName answers 400 without registering")
        void pathAndBodyAppNameMustMatch() throws Exception {
            String payload = """
                {"instance":{"instanceId":"localhost:newservice:10099","app":"NEWSERVICE",\
                "hostName":"localhost","ipAddr":"127.0.0.1","dataCenterInfo":{"name":"MyOwn"}}}""";

            mvc.perform(post("/eureka/apps/OTHERAPP")
                    .contentType("application/json")
                    .content(payload))
                .andExpect(status().isBadRequest());

            assertTrue(registry.application("OTHERAPP").isEmpty());
            assertTrue(registry.application("NEWSERVICE").isEmpty());
        }
    }

    // -----------------------------------------------------------------------------------------------------
    // B2: one refused item must not reject the batch
    // -----------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("a replicated batch whose middle item an interceptor refuses applies the others and answers per item")
    void aRefusedItemDoesNotRejectTheBatch() throws Exception {
        RegistrationInterceptor rejectRejected = instance -> {
            if ("REJECTED".equalsIgnoreCase(instance.appName())) {
                throw new org.zowe.apiml.registry.RegistrationRejectedException("not allowed on this peer");
            }
            return instance;
        };
        InMemoryServiceRegistry isolated =
            new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(rejectRejected), () -> NOW);
        MockMvc isolatedMvc = mockMvc(isolated);

        String batch = """
            {"replicationList":[\
            {"appName":"FIRST","id":"localhost:first:10051","action":"Register",\
            "instanceInfo":{"instanceId":"localhost:first:10051","app":"FIRST","hostName":"localhost",\
            "ipAddr":"127.0.0.1","vipAddress":"first","status":"UP","dataCenterInfo":{"name":"MyOwn"},\
            "port":{"$":10051,"@enabled":"true"}}},\
            {"appName":"REJECTED","id":"localhost:rejected:10052","action":"Register",\
            "instanceInfo":{"instanceId":"localhost:rejected:10052","app":"REJECTED","hostName":"localhost",\
            "ipAddr":"127.0.0.1","vipAddress":"rejected","status":"UP","dataCenterInfo":{"name":"MyOwn"},\
            "port":{"$":10052,"@enabled":"true"}}},\
            {"appName":"THIRD","id":"localhost:third:10053","action":"Register",\
            "instanceInfo":{"instanceId":"localhost:third:10053","app":"THIRD","hostName":"localhost",\
            "ipAddr":"127.0.0.1","vipAddress":"third","status":"UP","dataCenterInfo":{"name":"MyOwn"},\
            "port":{"$":10053,"@enabled":"true"}}}]}""";

        String response = isolatedMvc.perform(post("/eureka/peerreplication/batch/")
                .contentType("application/json")
                .content(batch))
            .andExpect(status().isOk())
            .andExpect(content().contentType("application/json"))
            .andReturn().getResponse().getContentAsString();

        var decoded = new org.zowe.apiml.registry.codec.RegistryCodec().decodeReplicationResponse(response);
        assertEquals(3, decoded.items().size(), "one verdict per item");
        assertEquals(200, decoded.items().get(0).statusCode());
        assertEquals(400, decoded.items().get(1).statusCode(), "the refused item is reported on its own");
        assertEquals(200, decoded.items().get(2).statusCode(), "items after the refused one must still apply");

        assertTrue(isolated.instance("FIRST", "localhost:first:10051").isPresent());
        assertFalse(isolated.instance("REJECTED", "localhost:rejected:10052").isPresent());
        assertTrue(isolated.instance("THIRD", "localhost:third:10053").isPresent());
    }

    // -----------------------------------------------------------------------------------------------------
    // B9: poisoned metadata must not break GET /apps
    // -----------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("poisoned metadata in a registration cannot break GET /apps in XML or JSON")
    void poisonedMetadataDoesNotBreakTheApplicationsRepresentation() throws Exception {
        String payload = """
            {"instance":{"instanceId":"localhost:poisoned:10090","app":"POISONED",\
            "hostName":"localhost","ipAddr":"127.0.0.1","status":"UP",\
            "dataCenterInfo":{"name":"MyOwn"},\
            "metadata":{"a><x>1</x><b":"v","key with space":"v","apiml.service.title":"T\\u0000X"}}}""";

        mvc.perform(post("/eureka/apps/POISONED")
                .contentType("application/json")
                .content(payload))
            .andExpect(status().isNoContent());

        String xml = mvc.perform(get("/eureka/apps"))
            .andExpect(status().isOk())
            .andExpect(content().contentType("application/xml"))
            .andReturn().getResponse().getContentAsString();
        var parser = DocumentBuilderFactory.newInstance();
        parser.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        var document = parser.newDocumentBuilder().parse(new org.xml.sax.InputSource(new StringReader(xml)));
        assertEquals("applications", document.getDocumentElement().getNodeName());
        assertFalse(xml.contains("<x>1</x>"), "the injected element must not be emitted");

        String json = mvc.perform(get("/eureka/apps").header("Accept", "application/json"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        var decoded = new org.zowe.apiml.registry.codec.RegistryCodec().decodeApplications(json);
        assertEquals(2, decoded.applications().size(), "both the fixture and the poisoned registration");
    }

    // -----------------------------------------------------------------------------------------------------
    // /eureka/status representation and the replication marker header
    // -----------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("the replication marker header on a client-facing registration does not grant replicated semantics")
    void replicationHeaderOnClientRegistrationIsIgnored() throws Exception {
        List<RegistryEvent> events = new java.util.ArrayList<>();
        registry.addListener(events::add);

        String payload = """
            {"instance":{"instanceId":"localhost:clientsvc:10100","app":"CLIENTSVC",\
            "hostName":"localhost","ipAddr":"127.0.0.1","status":"UP",\
            "dataCenterInfo":{"name":"MyOwn"},\
            "port":{"$":10100,"@enabled":"true"}}}""";

        mvc.perform(post("/eureka/apps/CLIENTSVC")
                .header("x-netflix-discovery-replication", "true")
                .contentType("application/json")
                .content(payload))
            .andExpect(status().isNoContent());

        var registered = events.stream()
            .filter(RegistryEvent.InstanceRegistered.class::isInstance)
            .map(RegistryEvent.InstanceRegistered.class::cast)
            .filter(event -> "localhost:clientsvc:10100".equals(event.instance().instanceId()))
            .findFirst()
            .orElseThrow();

        assertEquals(RegistrationKind.DYNAMIC, registered.kind(),
            "a client-facing write must never be stored as peer-sourced");
        assertFalse(registered.fromPeer());
    }

    @Test
    @DisplayName("/eureka/status emits well-formed JSON even for values needing escaping")
    void statusEscapesRegistryValuesLikeAJsonEncoder() throws Exception {
        registry.register(ServiceInstance.builder()
            .instanceId("localhost:quoted:1\"q\"\nnext")
            .appName("QUOTED")
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(10099, true)
            .status(InstanceStatus.UP)
            .lease(Lease.renewable(30, 90, NOW))
            .build(), RegistrationKind.DYNAMIC);

        String body = mvc.perform(get("/eureka/status"))
            .andExpect(status().isOk())
            .andExpect(content().contentType("application/json"))
            .andReturn().getResponse().getContentAsString();

        var json = new com.fasterxml.jackson.databind.ObjectMapper().readTree(body);
        assertEquals(2, json.get("registrySize").asInt());
        var quoted = json.get("applications").findValues("name").stream()
            .filter(node -> "QUOTED".equals(node.asText()))
            .findFirst()
            .orElseThrow();
        assertEquals("QUOTED", quoted.asText());
    }

}
