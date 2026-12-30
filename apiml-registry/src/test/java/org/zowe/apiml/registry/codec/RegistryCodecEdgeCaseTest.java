/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.registry.codec;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.registry.model.Application;
import org.zowe.apiml.registry.model.Applications;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.ServiceInstance;
import org.zowe.apiml.registry.replication.ReplicationAction;
import org.zowe.apiml.registry.replication.ReplicationBatch;
import org.zowe.apiml.registry.replication.ReplicationItem;
import org.zowe.apiml.registry.replication.ReplicationResponse;

import javax.xml.stream.XMLStreamException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Codec branches outside the captured Eureka contract: null and malformed payloads, unwrapped application roots,
 * absent optional fields on both encode and decode, and the XML escaping of metadata values end to end.
 */
class RegistryCodecEdgeCaseTest {

    private final RegistryCodec codec = new RegistryCodec();
    private final ObjectMapper mapper = new ObjectMapper();

    private static ServiceInstance instance(String id) {
        return ServiceInstance.builder()
            .instanceId(id)
            .appName("APP")
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .build();
    }

    @Test
    void everyDecodeMethodRejectsANullPayloadWithTheSameClearMessage() {
        List<Function<String, ?>> decoders = List.of(
            codec::decodeInstance,
            codec::decodeApplication,
            codec::decodeApplications,
            codec::decodeReplicationBatch,
            codec::decodeReplicationResponse
        );

        for (Function<String, ?> decoder : decoders) {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> decoder.apply(null));
            assertTrue(error.getMessage().contains("Cannot decode a null registry payload"));
        }
    }

    @Test
    void malformedJsonBecomesAnUncheckedIoExceptionAndMalformedXmlAnIllegalArgumentException() {
        UncheckedIOException json = assertThrows(UncheckedIOException.class,
            () -> codec.decodeInstance("{not json"));
        assertEquals("Malformed registry payload", json.getMessage());
        assertTrue(json.getCause() instanceof IOException);

        IllegalArgumentException xml = assertThrows(IllegalArgumentException.class,
            () -> codec.decodeInstance("<instance><broken>"));
        assertEquals("Malformed XML registry payload", xml.getMessage());
        assertTrue(xml.getCause() instanceof XMLStreamException);
    }

    @Test
    void decodesApplicationAndApplicationsWithOrWithoutTheirRootWrapper() {
        String wrappedApplication = """
            {"application":{"name":"APP","instance":{"instanceId":"i1","app":"APP"}}}""";
        String bareApplication = """
            {"name":"APP","instance":{"instanceId":"i1","app":"APP"}}""";

        Application wrapped = codec.decodeApplication(wrappedApplication);
        Application bare = codec.decodeApplication(bareApplication);
        assertEquals("APP", wrapped.name());
        assertEquals("APP", bare.name());
        assertEquals(1, wrapped.instances().size());
        assertEquals("i1", bare.instances().get(0).instanceId());

        String wrappedApplications = """
            {"applications":{"application":{"name":"APP","instance":{"instanceId":"i1","app":"APP"}},
             "versions__delta":"3","apps__hashcode":"UP_1_"}}""";
        String bareApplications = """
            {"application":{"name":"APP","instance":{"instanceId":"i1","app":"APP"}},
             "versions__delta":"3","apps__hashcode":"UP_1_"}""";

        Applications fromWrapped = codec.decodeApplications(wrappedApplications);
        Applications fromBare = codec.decodeApplications(bareApplications);
        for (Applications applications : List.of(fromWrapped, fromBare)) {
            assertEquals(3L, applications.version());
            assertEquals("UP_1_", applications.appsHashCode());
            assertEquals(1, applications.applications().size());
            assertEquals("APP", applications.applications().get(0).name());
            assertEquals("i1", applications.applications().get(0).instances().get(0).instanceId());
        }
    }

    @Test
    void encodesApplicationsWithoutVersionOrHashCode() throws IOException {
        Applications applications = new Applications(
            List.of(new Application("APP", List.of(instance("i1")))), null, null);

        JsonNode json = mapper.readTree(codec.encode(applications, WireFormat.JSON_FULL)).get("applications");

        assertFalse(json.has("versions__delta"), "an absent version is omitted rather than written as null");
        assertEquals("", json.get("apps__hashcode").asText(),
            "the hash code field is always present on the wire, empty when unknown");
    }

    @Test
    void omitsOptionalInstanceFieldsWhenTheyAreNull() throws IOException {
        ServiceInstance sparse = ServiceInstance.builder()
            .instanceId("sparse:1")
            .appName("SPARSE")
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .dataCenterInfo(null)
            .status(null)
            .overriddenStatus(null)
            .lease(null)
            .build();

        JsonNode json = mapper.readTree(codec.encode(sparse, WireFormat.JSON_FULL)).get("instance");
        assertEquals("sparse:1", json.get("instanceId").asText());
        assertFalse(json.has("dataCenterInfo"));
        assertFalse(json.has("status"));
        assertFalse(json.has("overriddenStatus"));
        assertFalse(json.has("leaseInfo"));
        assertFalse(json.has("actionType"));

        String xml = codec.encode(sparse, WireFormat.XML_FULL);
        assertFalse(xml.contains("<dataCenterInfo"));
        assertFalse(xml.contains("<status>"));
        assertFalse(xml.contains("<overriddenStatus>"));
        assertFalse(xml.contains("<leaseInfo"));
    }

    @Test
    void encodesAReplicationItemWithANullActionAndNoOptionalTimestampOrInstance() throws IOException {
        ReplicationItem bare = new ReplicationItem(null, "APP", "id", null, null, null, null, null);

        JsonNode item = mapper.readTree(codec.encode(new ReplicationBatch(List.of(bare))))
            .get("replicationList").get(0);

        assertEquals("APP", item.get("appName").asText());
        assertEquals("id", item.get("id").asText());
        assertFalse(item.has("action"));
        assertFalse(item.has("lastDirtyTimestamp"));
        assertFalse(item.has("instanceInfo"));
        assertFalse(item.has("version"));
    }

    @Test
    void decodesReplicationBatchWithAndWithoutOptionalFields() {
        String payload = """
            {"replicationList":[
              {"appName":"APP","id":"i1"},
              {"appName":"APP","id":"i2","action":"Register","lastDirtyTimestamp":"42","status":"UP",
               "overriddenStatus":"UNKNOWN","version":"9",
               "instanceInfo":{"instanceId":"i2","app":"APP"}}
            ]}""";

        ReplicationBatch batch = codec.decodeReplicationBatch(payload);

        assertEquals(2, batch.size());
        ReplicationItem bare = batch.items().get(0);
        assertNull(bare.action());
        assertEquals("i1", bare.id());
        assertNull(bare.lastDirtyTimestamp());
        assertNull(bare.version());
        assertNull(bare.instance());
        assertNull(bare.status());

        ReplicationItem full = batch.items().get(1);
        assertEquals(ReplicationAction.REGISTER, full.action());
        assertEquals(42L, full.lastDirtyTimestamp());
        assertEquals(9L, full.version());
        assertEquals("UP", full.status());
        assertEquals("UNKNOWN", full.overriddenStatus());
        assertEquals("i2", full.instance().instanceId());
    }

    @Test
    void decodesReplicationResponseWithAndWithoutAResponseEntity() {
        String payload = """
            {"responseList":[
              {"statusCode":"200"},
              {"statusCode":"404","responseEntity":{"instanceId":"i2","app":"APP"}}
            ]}""";

        ReplicationResponse response = codec.decodeReplicationResponse(payload);

        assertEquals(2, response.items().size());
        assertEquals(200, response.items().get(0).statusCode());
        assertNull(response.items().get(0).responseEntity());
        assertEquals(404, response.items().get(1).statusCode());
        assertEquals("i2", response.items().get(1).responseEntity().instanceId());
    }

    @Test
    void escapesMetadataValuesOnTheXmlWireAndDecodesThemBack() {
        String value = "A & B <C> \"D\" 'E'\nnewline";
        ServiceInstance instance = instance("i1").toBuilder()
            .status(InstanceStatus.UP)
            .metadata(Map.of("note", value))
            .build();

        String xml = codec.encode(instance, WireFormat.XML_FULL);
        assertTrue(xml.contains(
            "<note>A &amp; B &lt;C&gt; &quot;D&quot; &apos;E&apos;\nnewline</note>"), xml);

        assertEquals(value, codec.decodeInstance(xml).metadata().get("note"));
    }
}
