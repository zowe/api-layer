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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.registry.InMemoryServiceRegistry;
import org.zowe.apiml.registry.RegistrationKind;
import org.zowe.apiml.registry.RegistrySettings;
import org.zowe.apiml.registry.codec.RegistryCodec;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.ServiceInstance;
import org.zowe.apiml.registry.spi.RegistryCaller;

import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The remaining {@code /eureka} branches: the delta endpoint, the per-instance lookups that hit, the lease-less
 * status row, and every peer replication action and refusal.
 */
class RegistryControllerBranchesTest {

    private static final long NOW = 1_700_000_000_000L;

    private InMemoryServiceRegistry registry;
    private MockMvc mvc;
    private RegistryCodec codec;

    @BeforeEach
    void setUp() {
        registry = new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), () -> NOW);
        codec = new RegistryCodec();
        mvc = MockMvcBuilders.standaloneSetup(new RegistryController(registry, codec))
            .setControllerAdvice(new RegistryExceptionHandler(mock(MessageService.class)))
            .build();
        registry.register(discoverableClient(), RegistrationKind.DYNAMIC);
    }

    private static ServiceInstance discoverableClient() {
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
            .lastDirtyTimestamp(1000L)
            .build();
    }

    // ---------------------------------------------------------------------------------------------------------
    // Reads that hit
    // ---------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("GET /eureka/apps/delta answers the delta representation with the negotiated content type")
    void deltaIsServedInBothSyntaxes() throws Exception {
        mvc.perform(get("/eureka/apps/delta").header("Accept", "application/json"))
            .andExpect(status().isOk())
            .andExpect(content().contentType("application/json"))
            .andExpect(content().string(containsString("DISCOVERABLECLIENT")));

        mvc.perform(get("/eureka/apps/delta"))
            .andExpect(status().isOk())
            .andExpect(content().contentType("application/xml"))
            .andExpect(content().string(containsString("<applications>")));
    }

    @Test
    @DisplayName("a known application, instance and instance id are each served as 200 with the instance")
    void knownLookupsReturnTheInstance() throws Exception {
        for (String path : List.of(
            "/eureka/apps/DISCOVERABLECLIENT",
            "/eureka/apps/DISCOVERABLECLIENT/localhost:discoverableclient:10012",
            "/eureka/instances/localhost:discoverableclient:10012"
        )) {
            mvc.perform(get(path).header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/json"))
                .andExpect(content().string(containsString("localhost:discoverableclient:10012")));
        }
    }

    @Test
    @DisplayName("a register without a path app id stores the instance under its own app name")
    void registerWithoutPathAppIdUsesTheBodyAppName() {
        var endpoints = new RegistryEndpoints(registry, codec);
        String payload = """
            {"instance":{"instanceId":"localhost:nopath:10093","app":"NOPATH",\
            "hostName":"localhost","ipAddr":"127.0.0.1","status":"UP",\
            "dataCenterInfo":{"name":"MyOwn"},"port":{"$":10093,"@enabled":"true"}}}""";

        RegistryEndpoints.Result result = endpoints.register(null, payload, RegistryCaller.UNIDENTIFIED);

        assertEquals(204, result.status());
        assertTrue(registry.instance("NOPATH", "localhost:nopath:10093").isPresent());
    }

    @Test
    @DisplayName("a registered instance without a lease is reported with -1 secondsSinceRenewal and no permanent lease")
    void statusHandlesAnInstanceWithoutALease() throws Exception {
        var leaseLess = new RegistryEndpoints(
            registryWithLeaseLessInstance(), codec);

        RegistryEndpoints.Result result = leaseLess.status(NOW);

        assertEquals(200, result.status());
        JsonNode json = new ObjectMapper().readTree(result.body());
        JsonNode instance = json.get("applications").get(0).get("instances").get(0);
        assertFalse(instance.get("permanentLease").asBoolean());
        assertEquals(-1, instance.get("secondsSinceRenewal").asInt());
    }

    private static org.zowe.apiml.registry.ServiceRegistry registryWithLeaseLessInstance() {
        ServiceInstance noLease = ServiceInstance.builder()
            .instanceId("localhost:nolease:10091")
            .appName("NOLEASE")
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(10091, true)
            .status(InstanceStatus.UP)
            .build();
        org.zowe.apiml.registry.ServiceRegistry stub = mock(org.zowe.apiml.registry.ServiceRegistry.class);
        when(stub.applications()).thenReturn(
            new org.zowe.apiml.registry.model.Applications(
                List.of(new org.zowe.apiml.registry.model.Application("NOLEASE", List.of(noLease))),
                1L, "UP_1_"));
        when(stub.size()).thenReturn(1);
        when(stub.evictionAllowed()).thenReturn(true);
        return stub;
    }

    // ---------------------------------------------------------------------------------------------------------
    // Peer replication: every action and the refusal paths
    // ---------------------------------------------------------------------------------------------------------

    private int replicateStatus(String batch) throws Exception {
        String response = mvc.perform(post("/eureka/peerreplication/batch")
                .contentType("application/json")
                .content(batch))
            .andExpect(status().isOk())
            .andExpect(content().contentType("application/json"))
            .andReturn().getResponse().getContentAsString();
        var decoded = codec.decodeReplicationResponse(response);
        return decoded.items().get(0).statusCode();
    }

    @Test
    @DisplayName("a replicated item without an action is refused on its own with 400")
    void replicateWithoutActionAnswers400() throws Exception {
        assertEquals(400, replicateStatus("""
            {"replicationList":[{"appName":"DISCOVERABLECLIENT","id":"localhost:discoverableclient:10012"}]}"""));
    }

    @Test
    @DisplayName("a replicated registration without an instance body answers 404, so the sender resends it")
    void replicateRegisterWithoutInstanceAnswers404() throws Exception {
        assertEquals(404, replicateStatus("""
            {"replicationList":[{"appName":"DISCOVERABLECLIENT","id":"localhost:discoverableclient:10012",\
            "action":"Register"}]}"""));
    }

    @Test
    @DisplayName("a replicated cancel removes the instance and a cancel of an unknown one answers 404")
    void replicateCancel() throws Exception {
        assertEquals(200, replicateStatus("""
            {"replicationList":[{"appName":"DISCOVERABLECLIENT","id":"localhost:discoverableclient:10012",\
            "action":"Cancel"}]}"""));
        assertTrue(registry.instance("DISCOVERABLECLIENT", "localhost:discoverableclient:10012").isEmpty());
        assertEquals(404, replicateStatus("""
            {"replicationList":[{"appName":"DISCOVERABLECLIENT","id":"localhost:discoverableclient:10012",\
            "action":"Cancel"}]}"""));
    }

    @Test
    @DisplayName("a replicated status update applies a newer override and reports 404 for an unknown instance")
    void replicateStatusUpdate() throws Exception {
        assertEquals(200, replicateStatus("""
            {"replicationList":[{"appName":"DISCOVERABLECLIENT","id":"localhost:discoverableclient:10012",\
            "action":"StatusUpdate","status":"OUT_OF_SERVICE","lastDirtyTimestamp":5000}]}"""));
        assertEquals(InstanceStatus.OUT_OF_SERVICE,
            registry.instance("DISCOVERABLECLIENT", "localhost:discoverableclient:10012")
                .orElseThrow().effectiveStatus());

        assertEquals(404, replicateStatus("""
            {"replicationList":[{"appName":"GHOST","id":"localhost:ghost:1",\
            "action":"StatusUpdate","status":"DOWN"}]}"""));
    }

    @Test
    @DisplayName("a stale replicated status update is acknowledged with 200 without overriding the newer status")
    void staleStatusUpdateIsAcknowledgedButNotApplied() throws Exception {
        assertEquals(200, replicateStatus("""
            {"replicationList":[{"appName":"DISCOVERABLECLIENT","id":"localhost:discoverableclient:10012",\
            "action":"StatusUpdate","status":"OUT_OF_SERVICE","lastDirtyTimestamp":500}]}"""));

        assertEquals(InstanceStatus.UP,
            registry.instance("DISCOVERABLECLIENT", "localhost:discoverableclient:10012")
                .orElseThrow().effectiveStatus());
    }

    @Test
    @DisplayName("a status override with a newer timestamp than the stored registration is applied, not considered stale")
    void statusUpdateWithNewerTimestampApplies() throws Exception {
        assertEquals(200, replicateStatus("""
            {"replicationList":[{"appName":"DISCOVERABLECLIENT","id":"localhost:discoverableclient:10012",\
            "action":"StatusUpdate","status":"DOWN","lastDirtyTimestamp":9000}]}"""));

        assertEquals(InstanceStatus.DOWN,
            registry.instance("DISCOVERABLECLIENT", "localhost:discoverableclient:10012")
                .orElseThrow().effectiveStatus());
        assertEquals(9000L, registry.instance("DISCOVERABLECLIENT", "localhost:discoverableclient:10012")
            .orElseThrow().lastDirtyTimestamp(),
            "the timestamp carried by the replicated status update is recorded, as Eureka did");
    }

    @Test
    @DisplayName("PUT /status carries the lastDirtyTimestamp query parameter through to the registry")
    void putStatusForwardsTheDirtyTimestamp() throws Exception {
        mvc.perform(put("/eureka/apps/DISCOVERABLECLIENT/localhost:discoverableclient:10012/status")
                .param("value", "OUT_OF_SERVICE")
                .param("lastDirtyTimestamp", "9000"))
            .andExpect(status().isOk());

        ServiceInstance stored = registry.instance("DISCOVERABLECLIENT", "localhost:discoverableclient:10012")
            .orElseThrow();
        assertEquals(InstanceStatus.OUT_OF_SERVICE, stored.effectiveStatus());
        assertEquals(9000L, stored.lastDirtyTimestamp());
    }

    @Test
    @DisplayName("a replicated override clear reverts to the reported status; unknown instances answer 404")
    void replicateClearStatusOverride() throws Exception {
        registry.overrideStatus("DISCOVERABLECLIENT", "localhost:discoverableclient:10012",
            InstanceStatus.OUT_OF_SERVICE, false);

        assertEquals(200, replicateStatus("""
            {"replicationList":[{"appName":"DISCOVERABLECLIENT","id":"localhost:discoverableclient:10012",\
            "action":"DeleteStatusOverride","status":"UP"}]}"""));

        var stored = registry.instance("DISCOVERABLECLIENT", "localhost:discoverableclient:10012").orElseThrow();
        assertEquals(InstanceStatus.UP, stored.effectiveStatus());
        assertNotNull(stored);

        assertEquals(404, replicateStatus("""
            {"replicationList":[{"appName":"GHOST","id":"localhost:ghost:1",\
            "action":"DeleteStatusOverride","status":"UP"}]}"""));
    }

    @Test
    @DisplayName("a stale replicated override clear is acknowledged with 200 and leaves the override in place")
    void staleClearStatusOverrideIsNotApplied() throws Exception {
        registry.overrideStatus("DISCOVERABLECLIENT", "localhost:discoverableclient:10012",
            InstanceStatus.OUT_OF_SERVICE, false);

        assertEquals(200, replicateStatus("""
            {"replicationList":[{"appName":"DISCOVERABLECLIENT","id":"localhost:discoverableclient:10012",\
            "action":"DeleteStatusOverride","status":"UP","lastDirtyTimestamp":500}]}"""));

        assertEquals(InstanceStatus.OUT_OF_SERVICE,
            registry.instance("DISCOVERABLECLIENT", "localhost:discoverableclient:10012")
                .orElseThrow().effectiveStatus());
    }

    @Test
    @DisplayName("an applied replicated change adopts the origin's version so the nodes converge")
    void replicatedChangeAdoptsTheOriginVersion() throws Exception {
        long before = registry.version();
        assertEquals(200, replicateStatus("""
            {"replicationList":[{"appName":"DISCOVERABLECLIENT","id":"localhost:discoverableclient:10012",\
            "action":"Heartbeat","version":4242}]}"""));

        assertEquals(4242L, registry.version());
        assertTrue(before < 4242L);
    }


    @Test
    @DisplayName("a replicated version above the ceiling is ignored while the item itself is applied")
    void implausibleReplicatedVersionIsNotAdopted() throws Exception {
        long local = registry.version();

        assertEquals(200, replicateStatus("""
            {"replicationList":[{"appName":"DISCOVERABLECLIENT","id":"localhost:discoverableclient:10012",\
            "action":"Heartbeat","version":%d}]}""".formatted(Long.MAX_VALUE)));

        // Long.MAX_VALUE is above the adoption ceiling (Long.MAX_VALUE >> 1); a plausible peer version is below it.
        assertEquals(local, registry.version(), "a version above the ceiling is not a real one");

        assertEquals(200, replicateStatus("""
            {"replicationList":[{"appName":"DISCOVERABLECLIENT","id":"localhost:discoverableclient:10012",\
            "action":"Heartbeat","version":%d}]}""".formatted(local + 50_000L)));

        assertEquals(local + 50_000L, registry.version(),
            "a cold node still catches up with a peer that has been up longer than a window would allow");
    }

    @Test
    @DisplayName("the above-ceiling warning is logged once and strips line breaks from the identifiers")
    void implausibleVersionWarningIsLoggedOnceWithSanitizedIds() {
        // Captured on the root logger: the registry and the endpoint are both on this path, and one refused
        // version must produce one WARN line in the process, not one from each logger.
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        root.addAppender(appender);
        try {
            var endpoints = new RegistryEndpoints(registry, codec);
            String payload = """
                {"replicationList":[{"appName":"DISCOVERABLECLIENT\\nforged",\
                "id":"localhost:discoverableclient:10012\\nforged","action":"Register","version":%d,\
                "instanceInfo":{"instanceId":"localhost:discoverableclient:10012","app":"DISCOVERABLECLIENT",\
                "hostName":"localhost","ipAddr":"127.0.0.1","status":"UP","dataCenterInfo":{"name":"MyOwn"},\
                "port":{"$":10012,"@enabled":"true"}}}]}""".formatted(Long.MAX_VALUE);

            endpoints.replicate(payload, RegistryCaller.UNIDENTIFIED);
            endpoints.replicate(payload, RegistryCaller.UNIDENTIFIED);

            List<ILoggingEvent> warnings = appender.list.stream()
                .filter(event -> event.getLevel() == Level.WARN)
                .filter(event -> event.getLoggerName().startsWith("org.zowe.apiml"))
                .toList();
            assertEquals(1, warnings.size(),
                "one WARN per process for one refused version - the registry must not add a second line");
            assertEquals(RegistryEndpoints.class.getName(), warnings.get(0).getLoggerName(),
                "the endpoint knows the item's identifiers, so it owns the WARN");
            String message = warnings.get(0).getFormattedMessage();
            assertTrue(message.contains("DISCOVERABLECLIENT forged"), "the identifier is still there to correlate");
            assertFalse(message.contains("\n"), "a line break from the request must not reach the log");
        } finally {
            root.detachAppender(appender);
            appender.stop();
        }
    }

}
