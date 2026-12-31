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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.message.yaml.YamlMessageServiceInstance;
import org.zowe.apiml.registry.InMemoryServiceRegistry;
import org.zowe.apiml.registry.RegistrationKind;
import org.zowe.apiml.registry.RegistrySettings;
import org.zowe.apiml.registry.codec.RegistryCodec;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * R-7 at the HTTP boundary, through the servlet adapter and the exception handler: a registration or metadata
 * update over a registry capacity limit answers 400 with the ZWEAD711 message, the registry is unchanged, and the
 * refusal is logged once at WARN. Uses the default limits, so the payloads are the ones a deployment actually gets
 * without configuration.
 */
class RegistryLimitsEndpointsTest {

    private static final long NOW = 1_700_000_000_000L;
    private static final String APP = "GATEWAY";
    private static final String ID = "localhost:gateway:10010";
    /** The documented defaults (apiml-config.json: apiml.registry.maxMetadataEntries / maxInstancesPerApp). */
    private static final int METADATA_LIMIT = 256;
    private static final int INSTANCE_LIMIT = 1000;

    private final Logger registryLogger = (Logger) LoggerFactory.getLogger(InMemoryServiceRegistry.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final ObjectMapper mapper = new ObjectMapper();

    private InMemoryServiceRegistry registry;
    private MockMvc mvc;

    @BeforeAll
    static void loadMessages() {
        YamlMessageServiceInstance.getInstance().loadMessages("/discovery-log-messages.yml");
    }

    @BeforeEach
    void setUp() {
        appender.list.clear();
        appender.start();
        registryLogger.addAppender(appender);
        registry = new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), () -> NOW);
        MessageService messageService = YamlMessageServiceInstance.getInstance();
        mvc = MockMvcBuilders.standaloneSetup(new RegistryController(registry, new RegistryCodec()))
            .setControllerAdvice(new RegistryExceptionHandler(messageService))
            .build();
    }

    @AfterEach
    void tearDown() {
        registryLogger.detachAppender(appender);
        appender.stop();
    }

    private static ServiceInstance instance(String id, Map<String, String> metadata) {
        return ServiceInstance.builder()
            .instanceId(id)
            .appName(APP)
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(10010, true)
            .vipAddress("gateway")
            .status(InstanceStatus.UP)
            .metadata(metadata)
            .lease(Lease.renewable(30, 90, NOW))
            .build();
    }

    private static Map<String, String> metadata(int entries) {
        Map<String, String> metadata = new LinkedHashMap<>();
        for (int i = 0; i < entries; i++) {
            metadata.put("apiml.test.key" + i, "v" + i);
        }
        return metadata;
    }

    private static String registrationJson(String id, Map<String, String> metadata) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("instance", Map.of(
            "instanceId", id,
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

    private List<String> warnings() {
        return appender.list.stream()
            .filter(event -> event.getLevel() == Level.WARN)
            .map(ILoggingEvent::getFormattedMessage)
            .toList();
    }

    private void assertCapacityMessage(String response, String expectedLimitProperty) throws Exception {
        JsonNode json = mapper.readTree(response);
        assertEquals("org.zowe.apiml.discovery.registry.capacityExceeded",
            json.get("messages").get(0).get("messageKey").asText());
        assertEquals("ZWEAD711W", json.get("messages").get(0).get("messageNumber").asText());
        assertTrue(json.get("messages").get(0).get("messageContent").asText().contains(expectedLimitProperty),
            "the body names the limit that refused the write");
    }

    @Test
    @DisplayName("a registration over the metadata entry limit is refused with 400 and nothing is stored")
    void registrationOverMetadataLimitIsRefused() throws Exception {
        String payload = registrationJson(ID, metadata(METADATA_LIMIT + 1));

        String response = mvc.perform(post("/eureka/apps/" + APP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
            .andExpect(status().isBadRequest())
            .andReturn().getResponse().getContentAsString();

        assertCapacityMessage(response, "apiml.registry.maxMetadataEntries");
        assertEquals(0, registry.size(), "the refused registration is not stored");
        mvc.perform(get("/eureka/apps/" + APP + "/" + ID)).andExpect(status().isNotFound());
        assertEquals(1, warnings().stream()
            .filter(line -> line.contains("apiml.registry.maxMetadataEntries")).count(),
            "the refusal is logged once at WARN");
    }

    @Test
    @DisplayName("a registration at the metadata entry limit is accepted")
    void registrationAtMetadataLimitIsAccepted() throws Exception {
        String payload = registrationJson(ID, metadata(METADATA_LIMIT));

        mvc.perform(post("/eureka/apps/" + APP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
            .andExpect(status().isNoContent());

        assertEquals(METADATA_LIMIT,
            registry.instance(APP, ID).orElseThrow().metadata().size());
        assertTrue(warnings().isEmpty());
    }

    @Test
    @DisplayName("a registration over the per-application instance limit is refused with 400")
    void registrationOverInstanceLimitIsRefused() throws Exception {
        for (int i = 0; i < INSTANCE_LIMIT; i++) {
            registry.register(instance("localhost:gateway:" + i, Map.of()), RegistrationKind.DYNAMIC);
        }
        String overflowingId = "localhost:gateway:" + INSTANCE_LIMIT;

        String response = mvc.perform(post("/eureka/apps/" + APP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(registrationJson(overflowingId, Map.of())))
            .andExpect(status().isBadRequest())
            .andReturn().getResponse().getContentAsString();

        assertCapacityMessage(response, "apiml.registry.maxInstancesPerApp");
        assertEquals(INSTANCE_LIMIT, registry.size());
        assertTrue(registry.instance(APP, overflowingId).isEmpty());
    }

    @Test
    @DisplayName("a metadata update that would exceed the metadata entry limit is refused with 400")
    void metadataUpdateOverLimitIsRefused() throws Exception {
        registry.register(instance(ID, metadata(METADATA_LIMIT)), RegistrationKind.DYNAMIC);

        String response = mvc.perform(put("/eureka/apps/" + APP + "/" + ID + "/metadata")
                .param("extra.key", "value"))
            .andExpect(status().isBadRequest())
            .andReturn().getResponse().getContentAsString();

        assertCapacityMessage(response, "apiml.registry.maxMetadataEntries");
        Map<String, String> stored = registry.instance(APP, ID).orElseThrow().metadata();
        assertEquals(METADATA_LIMIT, stored.size(), "the refused metadata update stores nothing");
        assertFalse(stored.containsKey("extra.key"));
        assertEquals(1, warnings().stream()
            .filter(line -> line.contains("apiml.registry.maxMetadataEntries")).count());
    }

    @Test
    @DisplayName("a metadata update within the metadata entry limit is applied")
    void metadataUpdateWithinLimitIsApplied() throws Exception {
        registry.register(instance(ID, metadata(1)), RegistrationKind.DYNAMIC);

        mvc.perform(put("/eureka/apps/" + APP + "/" + ID + "/metadata")
                .param("extra.key", "value"))
            .andExpect(status().isOk());

        assertEquals("value", registry.instance(APP, ID).orElseThrow().metadata().get("extra.key"));
    }

}
