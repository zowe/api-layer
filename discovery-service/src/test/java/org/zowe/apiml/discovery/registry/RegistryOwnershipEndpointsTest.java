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

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.turbo.DuplicateMessageFilter;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.zowe.apiml.discovery.metadata.MetadataDefaultsService;
import org.zowe.apiml.discovery.metadata.MetadataTranslationService;
import org.zowe.apiml.discovery.registry.interceptor.MetadataTranslationInterceptor;
import org.zowe.apiml.discovery.registry.interceptor.OwnershipInterceptor;
import org.zowe.apiml.message.core.MessageService;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * R-2 (A4) and D6 at the HTTP boundary, through the servlet adapter and the exception handler: who may write
 * which service in each ownership mode, and the metadata-update deny-list that holds in every mode.
 */
class RegistryOwnershipEndpointsTest {

    private static final long NOW = 1_700_000_000_000L;
    private static final String SERVICE_A_SUBJECT = "CN=service-a,OU=api,O=Zowe";
    private static final String SERVICE_B_SUBJECT = "CN=service-b,OU=api,O=Zowe";
    private static final String SERVICE_C_SUBJECT = "CN=service-c,OU=api,O=Zowe";
    private static final String MAPPING =
        SERVICE_A_SUBJECT + "=>servicea;" + SERVICE_B_SUBJECT + "=>serviceb;discoveryuser=>serviceb";

    private static final String APP_B = "SERVICEB";
    private static final String ID_B = "localhost:serviceb:10010";

    private final Logger ownershipLogger = (Logger) LoggerFactory.getLogger(OwnershipInterceptor.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final ObjectMapper mapper = new ObjectMapper();
    private List<DuplicateMessageFilter> removedDuplicateFilters = List.of();

    private InMemoryServiceRegistry registry;
    private MockMvc mvc;

    @BeforeAll
    static void loadMessages() {
        YamlMessageServiceInstance.getInstance().loadMessages("/discovery-log-messages.yml");
    }

    @BeforeEach
    void setUp() {
        // A Spring Boot test in the same JVM initialises logging from logback-spring.xml, whose
        // ApimlDuplicateMessagesFilter (AllowedRepetitions=0) drops a ZWEAD708W line identical to one logged by an
        // earlier test. Detach it for the duration of the test so the captured log does not depend on test
        // order; tearDown restores it.
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        removedDuplicateFilters = context.getTurboFilterList().stream()
            .filter(DuplicateMessageFilter.class::isInstance)
            .map(DuplicateMessageFilter.class::cast)
            .toList();
        removedDuplicateFilters.forEach(context.getTurboFilterList()::remove);
        appender.list.clear();
        appender.start();
        ownershipLogger.addAppender(appender);
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        ownershipLogger.detachAppender(appender);
        appender.stop();
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        removedDuplicateFilters.forEach(context.getTurboFilterList()::add);
        removedDuplicateFilters = List.of();
        SecurityContextHolder.clearContext();
    }

    private void registryWith(OwnershipInterceptor.Mode mode, String mapping) {
        registryWith(mode, mapping, "");
    }

    private void registryWith(OwnershipInterceptor.Mode mode, String mapping, String peers) {
        registry = new InMemoryServiceRegistry(RegistrySettings.defaults(),
            List.of(new OwnershipInterceptor(mode, mapping, peers)), () -> NOW);
        MessageService messageService = YamlMessageServiceInstance.getInstance();
        mvc = MockMvcBuilders.standaloneSetup(new RegistryController(registry, new RegistryCodec()))
            .setControllerAdvice(new RegistryExceptionHandler(messageService))
            .build();
        registry.register(instanceOf(APP_B, ID_B, "serviceb"), RegistrationKind.DYNAMIC, callerOf(SERVICE_B_SUBJECT));
    }

    private static ServiceInstance instanceOf(String app, String id, String serviceId) {
        return ServiceInstance.builder()
            .instanceId(id)
            .appName(app)
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(10010, true)
            .vipAddress(serviceId)
            .secureVipAddress(serviceId)
            .status(InstanceStatus.UP)
            .lease(Lease.renewable(30, 90, NOW))
            .build();
    }

    private static RegistryCaller callerOf(String subject) {
        return RegistryCaller.ofCertificate(subject);
    }

    /** Puts a caller into the thread's security context the way Spring Security does before the controller. */
    private static void authenticatedAs(String subject) {
        X509Certificate certificate = mock(X509Certificate.class);
        when(certificate.getSubjectX500Principal())
            .thenReturn(new javax.security.auth.x500.X500Principal(subject));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            "certificate-caller", new X509Certificate[] {certificate}, List.of()));
    }

    private static void authenticatedAsUser(String userName) {
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(userName, "password", List.of()));
    }

    private static String registrationPayload(String app, String id) {
        return """
            {"instance":{"instanceId":"%s","app":"%s","hostName":"localhost","ipAddr":"127.0.0.1",\
            "status":"UP","dataCenterInfo":{"name":"MyOwn"},"port":{"$":10010,"@enabled":"true"},\
            "metadata":{"apiml.authentication.scheme":"zoweJwt","apiml.routes.1.gatewayUrl":"api/v1",\
            "apiml.routes.1.serviceUrl":"/"}}}""".formatted(id, app);
    }

    private List<String> loggedMessages() {
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    @Nested
    class OwnershipPolicy {

        @Test
        @DisplayName("enforce refuses a metadata PUT by service A on service B's instance and leaves it unchanged")
        void enforceRefusesAnotherServicesMetadataPut() throws Exception {
            registryWith(OwnershipInterceptor.Mode.ENFORCE, MAPPING);
            authenticatedAs(SERVICE_A_SUBJECT);

            String response = mvc.perform(put("/eureka/apps/" + APP_B + "/" + ID_B + "/metadata")
                    .param("apiml.service.title", "Hijacked"))
                .andExpect(status().isForbidden())
                .andReturn().getResponse().getContentAsString();

            JsonNode json = mapper.readTree(response);
            assertEquals("org.zowe.apiml.discovery.registry.ownershipDenied",
                json.get("messages").get(0).get("messageKey").asText());
            assertTrue(json.get("messages").get(0).get("messageContent")
                .asText().contains(SERVICE_A_SUBJECT));
            assertTrue(json.get("messages").get(0).get("messageContent").asText().contains("serviceb"));

            ServiceInstance stored = registry.instance(APP_B, ID_B).orElseThrow();
            assertFalse(stored.metadata().containsKey("apiml.service.title"));
            assertEquals(1, loggedMessages().stream().filter(m -> m.contains("ZWEAD708W")).count(),
                "the refusal is logged once with the same message the body carries");
            assertTrue(loggedMessages().get(0).contains(SERVICE_A_SUBJECT));
            assertFalse(loggedMessages().get(0).contains("\n"));
        }

        @Test
        @DisplayName("warn allows the write by service A on service B and logs it once")
        void warnAllowsAndLogsOnce() throws Exception {
            registryWith(OwnershipInterceptor.Mode.WARN, MAPPING);
            authenticatedAs(SERVICE_A_SUBJECT);

            mvc.perform(put("/eureka/apps/" + APP_B + "/" + ID_B + "/metadata")
                    .param("apiml.service.title", "Renamed"))
                .andExpect(status().isOk());
            mvc.perform(put("/eureka/apps/" + APP_B + "/" + ID_B + "/metadata")
                    .param("apiml.service.title", "Renamed again"))
                .andExpect(status().isOk());

            assertEquals("Renamed again", registry.instance(APP_B, ID_B).orElseThrow()
                .metadata().get("apiml.service.title"));
            assertEquals(1, loggedMessages().stream().filter(m -> m.contains("ZWEAD708W")).count(),
                "one line per principal and serviceId");
        }

        @Test
        @DisplayName("off allows the write by service A on service B without logging")
        void offAllows() throws Exception {
            registryWith(OwnershipInterceptor.Mode.OFF, MAPPING);
            authenticatedAs(SERVICE_A_SUBJECT);

            mvc.perform(put("/eureka/apps/" + APP_B + "/" + ID_B + "/metadata")
                    .param("apiml.service.title", "Renamed"))
                .andExpect(status().isOk());

            assertEquals("Renamed", registry.instance(APP_B, ID_B).orElseThrow()
                .metadata().get("apiml.service.title"));
            assertEquals(List.of(), loggedMessages());
        }

        @Test
        @DisplayName("enforce allows the owner to write its own service")
        void enforceAllowsTheOwner() throws Exception {
            registryWith(OwnershipInterceptor.Mode.ENFORCE, MAPPING);
            authenticatedAs(SERVICE_B_SUBJECT);

            mvc.perform(put("/eureka/apps/" + APP_B + "/" + ID_B + "/metadata")
                    .param("apiml.service.title", "Renamed"))
                .andExpect(status().isOk());

            assertEquals("Renamed", registry.instance(APP_B, ID_B).orElseThrow()
                .metadata().get("apiml.service.title"));
        }

        @Test
        @DisplayName("a basic-auth user mapped to the service owns it (DISABLED certificate mode)")
        void basicAuthUserCanOwnAService() throws Exception {
            registryWith(OwnershipInterceptor.Mode.ENFORCE, MAPPING);
            authenticatedAsUser("discoveryuser");

            mvc.perform(put("/eureka/apps/" + APP_B + "/" + ID_B + "/metadata")
                    .param("apiml.service.title", "Renamed"))
                .andExpect(status().isOk());

            assertEquals("Renamed", registry.instance(APP_B, ID_B).orElseThrow()
                .metadata().get("apiml.service.title"));
        }

        @Test
        @DisplayName("enforce refuses register, heartbeat, cancel and status writes by a non-owner")
        void enforceRefusesEveryWriteByANonOwner() throws Exception {
            registryWith(OwnershipInterceptor.Mode.ENFORCE, MAPPING);
            authenticatedAs(SERVICE_A_SUBJECT);
            String newId = "localhost:servicec:10011";
            String payload = registrationPayload("SERVICEC", newId);

            mvc.perform(post("/eureka/apps/SERVICEC").contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isForbidden());
            assertTrue(registry.instance("SERVICEC", newId).isEmpty(), "refused registration is not stored");

            mvc.perform(put("/eureka/apps/" + APP_B + "/" + ID_B)).andExpect(status().isForbidden());
            mvc.perform(put("/eureka/apps/" + APP_B + "/" + ID_B + "/status").param("value", "OUT_OF_SERVICE"))
                .andExpect(status().isForbidden());
            mvc.perform(delete("/eureka/apps/" + APP_B + "/" + ID_B + "/status"))
                .andExpect(status().isForbidden());
            mvc.perform(delete("/eureka/apps/" + APP_B + "/" + ID_B)).andExpect(status().isForbidden());

            ServiceInstance stored = registry.instance(APP_B, ID_B).orElseThrow();
            assertEquals(InstanceStatus.UP, stored.effectiveStatus());
            assertEquals(InstanceStatus.UNKNOWN, stored.overriddenStatus());
        }

        @Test
        @DisplayName("enforce refuses a caller that is not in the mapping at all")
        void unmappedCallerIsRefused() throws Exception {
            registryWith(OwnershipInterceptor.Mode.ENFORCE, MAPPING);
            authenticatedAs(SERVICE_C_SUBJECT);

            mvc.perform(delete("/eureka/apps/" + APP_B + "/" + ID_B)).andExpect(status().isForbidden());
            assertTrue(registry.instance(APP_B, ID_B).isPresent());
        }

        @Test
        @DisplayName("with an empty mapping the policy is a no-op even in enforce mode")
        void emptyMappingIsANoOp() throws Exception {
            registryWith(OwnershipInterceptor.Mode.ENFORCE, "");
            authenticatedAs(SERVICE_A_SUBJECT);

            mvc.perform(put("/eureka/apps/" + APP_B + "/" + ID_B + "/metadata")
                    .param("apiml.service.title", "Renamed"))
                .andExpect(status().isOk());

            assertEquals("Renamed", registry.instance(APP_B, ID_B).orElseThrow()
                .metadata().get("apiml.service.title"));
            assertEquals(List.of(), loggedMessages());
        }

        @Test
        @DisplayName("an onboarded service still registers with its authentication scheme and routes")
        void registrationWithAuthenticationMetadataStillWorks() throws Exception {
            registryWith(OwnershipInterceptor.Mode.ENFORCE, MAPPING);
            authenticatedAs(SERVICE_B_SUBJECT);
            String id = "localhost:serviceb:10011";

            mvc.perform(post("/eureka/apps/" + APP_B)
                    .contentType(MediaType.APPLICATION_JSON).content(registrationPayload(APP_B, id)))
                .andExpect(status().isNoContent());

            ServiceInstance stored = registry.instance(APP_B, id).orElseThrow();
            assertEquals("zoweJwt", stored.metadata().get("apiml.authentication.scheme"));
            assertEquals("api/v1", stored.metadata().get("apiml.routes.1.gatewayUrl"));
        }

    }

    @Nested
    class MetadataUpdateDenyList {

        @ParameterizedTest
        @ValueSource(strings = {"off", "warn", "enforce"})
        @DisplayName("a restricted key via metadata PUT is refused in every ownership mode and changes nothing")
        void restrictedKeyIsRefusedInEveryMode(String mode) throws Exception {
            registryWith(OwnershipInterceptor.Mode.parse(mode), "");
            authenticatedAs(SERVICE_B_SUBJECT);

            String response = mvc.perform(put("/eureka/apps/" + APP_B + "/" + ID_B + "/metadata")
                    .param("apiml.authentication.scheme", "zoweJwt")
                    .param("apiml.service.title", "Renamed"))
                .andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString();

            JsonNode json = mapper.readTree(response);
            assertEquals("org.zowe.apiml.discovery.registry.metadataUpdateRestricted",
                json.get("messages").get(0).get("messageKey").asText());
            assertTrue(json.get("messages").get(0).get("messageContent").asText()
                .contains("apiml.authentication.scheme"));

            ServiceInstance stored = registry.instance(APP_B, ID_B).orElseThrow();
            assertFalse(stored.metadata().containsKey("apiml.authentication.scheme"));
            assertFalse(stored.metadata().containsKey("apiml.service.title"),
                "a refused update is applied in full or not at all");
        }

        @ParameterizedTest
        @ValueSource(strings = {
            "apiml.authentication.applid",
            "apiml.routes.1.gatewayUrl",
            "apiml.routesX.evil.gatewayUrl",
            "apiml.routesX.evil.serviceUrl",
            "routed-servicesX.evil.gateway-url",
            "apiml.corsEnabled",
            "apiml.corsAllowedOrigins",
            "apiml.corsAllowedHeaders",
            "apiml.corsAllowCredentials",
            "apiml.corsAllowedMethods",
            "apiml.service.externalUrl"
        })
        @DisplayName("every security-relevant key listed in D6 is refused, including the consumer-matching lookalikes")
        void eachRestrictedKeyIsRefused(String key) throws Exception {
            registryWith(OwnershipInterceptor.Mode.WARN, "");
            authenticatedAs(SERVICE_B_SUBJECT);

            mvc.perform(put("/eureka/apps/" + APP_B + "/" + ID_B + "/metadata").param(key, "changed"))
                .andExpect(status().isBadRequest());

            assertFalse(registry.instance(APP_B, ID_B).orElseThrow().metadata().containsKey(key));
        }

        @Test
        @DisplayName("the V1 route translation cannot launder a lookalike key into a route")
        void v1TranslationCannotLaunderALookalikeRouteKey() throws Exception {
            registry = new InMemoryServiceRegistry(RegistrySettings.defaults(),
                List.of(new MetadataTranslationInterceptor(
                    new MetadataTranslationService(), new MetadataDefaultsService())), () -> NOW);
            mvc = MockMvcBuilders.standaloneSetup(new RegistryController(registry, new RegistryCodec()))
                .setControllerAdvice(new RegistryExceptionHandler(YamlMessageServiceInstance.getInstance()))
                .build();
            registry.register(instanceOf(APP_B, ID_B, "serviceb"), RegistrationKind.DYNAMIC,
                callerOf(SERVICE_B_SUBJECT));
            authenticatedAs(SERVICE_B_SUBJECT);

            mvc.perform(put("/eureka/apps/" + APP_B + "/" + ID_B + "/metadata")
                    .param("routed-servicesX.evil.gateway-url", "api/v9")
                    .param("routed-servicesX.evil.service-url", "/admin"))
                .andExpect(status().isBadRequest());

            ServiceInstance stored = registry.instance(APP_B, ID_B).orElseThrow();
            assertTrue(stored.metadata().keySet().stream().noneMatch(key -> key.contains("routed-services")));
            assertTrue(stored.metadata().keySet().stream().noneMatch(key -> key.startsWith("apiml.routes")));
        }

        @Test
        @DisplayName("an owner in enforce mode is refused a restricted key too - the deny-list is independent")
        void ownerIsAlsoRefusedARestrictedKey() throws Exception {
            registryWith(OwnershipInterceptor.Mode.ENFORCE, MAPPING);
            authenticatedAs(SERVICE_B_SUBJECT);

            mvc.perform(put("/eureka/apps/" + APP_B + "/" + ID_B + "/metadata")
                    .param("apiml.routes.1.gatewayUrl", "evil"))
                .andExpect(status().isBadRequest());

            assertEquals(List.of(), loggedMessages(), "no ownership warning - the caller owns the service");
        }

        @ParameterizedTest
        @ValueSource(strings = {"off", "warn", "enforce"})
        @DisplayName("an allowed key still updates in every ownership mode")
        void allowedKeyStillUpdates(String mode) throws Exception {
            registryWith(OwnershipInterceptor.Mode.parse(mode), MAPPING);
            authenticatedAs(SERVICE_B_SUBJECT);

            mvc.perform(put("/eureka/apps/" + APP_B + "/" + ID_B + "/metadata")
                    .param("apiml.service.title", "New title"))
                .andExpect(status().isOk());

            assertEquals("New title", registry.instance(APP_B, ID_B).orElseThrow()
                .metadata().get("apiml.service.title"));
        }

    }

    @Nested
    class PeerReplicationPolicy {

        private static final String PEER_SUBJECT = "CN=discovery-2,OU=api,O=Zowe";
        private static final String NEW_ID = "localhost:servicec:10012";

        private String registerBatch() {
            return """
                {"replicationList":[{"appName":"SERVICEC","id":"%s","action":"Register",\
                "instanceInfo":{"instanceId":"%s","app":"SERVICEC","hostName":"localhost","ipAddr":"127.0.0.1",\
                "status":"UP","dataCenterInfo":{"name":"MyOwn"},"port":{"$":10010,"@enabled":"true"}}}]}\
                """.formatted(NEW_ID, NEW_ID);
        }

        @Test
        @DisplayName("enforce refuses a replication batch from a caller that is not a configured peer and applies none of it")
        void enforceRefusesANonPeerBatch() throws Exception {
            registryWith(OwnershipInterceptor.Mode.ENFORCE, MAPPING, PEER_SUBJECT);
            authenticatedAs(SERVICE_A_SUBJECT);

            String response = mvc.perform(post("/eureka/peerreplication/batch")
                    .contentType(MediaType.APPLICATION_JSON).content(registerBatch()))
                .andExpect(status().isForbidden())
                .andReturn().getResponse().getContentAsString();

            JsonNode json = mapper.readTree(response);
            assertEquals("org.zowe.apiml.discovery.registry.peerReplicationDenied",
                json.get("messages").get(0).get("messageKey").asText());
            assertTrue(json.get("messages").get(0).get("messageContent").asText().contains(SERVICE_A_SUBJECT));
            assertTrue(registry.instance("SERVICEC", NEW_ID).isEmpty(), "a refused batch applies no item");
            assertEquals(1, loggedMessages().stream().filter(m -> m.contains("ZWEAD710W")).count());
        }

        @Test
        @DisplayName("enforce applies a replication batch from a configured peer")
        void enforceAppliesAConfiguredPeerBatch() throws Exception {
            registryWith(OwnershipInterceptor.Mode.ENFORCE, MAPPING, PEER_SUBJECT);
            authenticatedAs(PEER_SUBJECT);

            mvc.perform(post("/eureka/peerreplication/batch")
                    .contentType(MediaType.APPLICATION_JSON).content(registerBatch()))
                .andExpect(status().isOk());

            assertTrue(registry.instance("SERVICEC", NEW_ID).isPresent());
            assertEquals(List.of(), loggedMessages());
        }

        @Test
        @DisplayName("warn allows a non-peer batch and logs it once per principal")
        void warnAllowsAndLogsOnce() throws Exception {
            registryWith(OwnershipInterceptor.Mode.WARN, MAPPING, PEER_SUBJECT);
            authenticatedAs(SERVICE_A_SUBJECT);

            mvc.perform(post("/eureka/peerreplication/batch")
                    .contentType(MediaType.APPLICATION_JSON).content(registerBatch()))
                .andExpect(status().isOk());
            mvc.perform(post("/eureka/peerreplication/batch")
                    .contentType(MediaType.APPLICATION_JSON).content(registerBatch()))
                .andExpect(status().isOk());

            assertTrue(registry.instance("SERVICEC", NEW_ID).isPresent());
            assertEquals(1, loggedMessages().stream().filter(m -> m.contains("ZWEAD710W")).count());
        }

        @Test
        @DisplayName("off allows any batch without logging")
        void offAllows() throws Exception {
            registryWith(OwnershipInterceptor.Mode.OFF, MAPPING, PEER_SUBJECT);
            authenticatedAs(SERVICE_A_SUBJECT);

            mvc.perform(post("/eureka/peerreplication/batch")
                    .contentType(MediaType.APPLICATION_JSON).content(registerBatch()))
                .andExpect(status().isOk());

            assertTrue(registry.instance("SERVICEC", NEW_ID).isPresent());
            assertEquals(List.of(), loggedMessages());
        }

        @Test
        @DisplayName("with an empty mapping enforce does not restrict replication either (Q6)")
        void emptyMappingAllows() throws Exception {
            registryWith(OwnershipInterceptor.Mode.ENFORCE, "", "");
            authenticatedAs(SERVICE_A_SUBJECT);

            mvc.perform(post("/eureka/peerreplication/batch")
                    .contentType(MediaType.APPLICATION_JSON).content(registerBatch()))
                .andExpect(status().isOk());

            assertTrue(registry.instance("SERVICEC", NEW_ID).isPresent());
            assertEquals(List.of(), loggedMessages());
        }

    }

}
