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

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.registry.model.DataCenterInfo;
import org.zowe.apiml.registry.model.PortInfo;

import java.io.StringWriter;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The JSON writer when driven directly: the empty-metadata marker for a null or empty map, and the borrowed
 * generator mode used by the Jackson module, which must never close the caller's document.
 */
class JsonWireWriterTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void writesTheEmptyMetadataMarkerForNullAndEmptyMetadata() throws Exception {
        JsonWireWriter nullMetadata = new JsonWireWriter(new JsonFactory());
        nullMetadata.beginObject(null);
        nullMetadata.metadata(null);
        nullMetadata.endObject(null);
        String nullJson = nullMetadata.result();
        nullMetadata.close();
        assertEquals("{\"metadata\":{\"@class\":\"java.util.Collections$EmptyMap\"}}", nullJson);

        JsonWireWriter emptyMetadata = new JsonWireWriter(new JsonFactory());
        emptyMetadata.beginObject(null);
        emptyMetadata.metadata(Map.of());
        emptyMetadata.endObject(null);
        assertEquals(nullJson, emptyMetadata.result());
        emptyMetadata.close();

        JsonWireWriter withEntries = new JsonWireWriter(new JsonFactory());
        withEntries.beginObject(null);
        withEntries.metadata(Map.of("k", "v"));
        withEntries.endObject(null);
        JsonNode parsed = mapper.readTree(withEntries.result());
        assertEquals("v", parsed.get("metadata").get("k").asText());
        assertFalse(parsed.get("metadata").has("@class"));
        withEntries.close();
    }

    @Test
    void borrowedWriterRejectsResultButLeavesTheCallersGeneratorOpen() throws Exception {
        StringWriter out = new StringWriter();
        JsonGenerator generator = new JsonFactory().createGenerator(out);
        generator.writeStartObject();
        generator.writeStringField("before", "1");
        JsonWireWriter writer = new JsonWireWriter(generator);

        writer.optionalString("name", "value");
        writer.optionalString("skipped", null);
        writer.number("count", 2);
        writer.bool("flag", true);
        writer.beginObject("nested");
        writer.endObject("nested");
        writer.port("port", new PortInfo(10010, true));
        writer.dataCenterInfo(DataCenterInfo.MY_OWN);
        writer.metadata(Map.of("k", "v"));
        writer.beginArray("items");
        writer.beginArrayElement("items");
        writer.optionalString("item", "x");
        writer.endArrayElement("items");
        writer.endArray();

        IllegalStateException error = assertThrows(IllegalStateException.class, writer::result);
        assertEquals("This writer wraps a caller-owned generator and produces no string", error.getMessage());

        writer.close();
        generator.writeEndObject();
        generator.close();

        JsonNode root = mapper.readTree(out.toString());
        assertEquals("1", root.get("before").asText());
        assertEquals("value", root.get("name").asText());
        assertFalse(root.has("skipped"));
        assertEquals(2, root.get("count").asInt());
        assertTrue(root.get("flag").asBoolean());
        assertTrue(root.get("nested").isObject());
        assertEquals(10010, root.get("port").get("$").asInt());
        assertEquals("true", root.get("port").get("@enabled").asText());
        assertEquals("MyOwn", root.get("dataCenterInfo").get("name").asText());
        assertEquals("v", root.get("metadata").get("k").asText());
        assertEquals(1, root.get("items").size());
        assertEquals("x", root.get("items").get(0).get("item").asText());
    }
}
