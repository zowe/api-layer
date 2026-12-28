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

import org.junit.jupiter.api.Test;
import org.zowe.apiml.registry.model.DataCenterInfo;
import org.zowe.apiml.registry.model.PortInfo;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The XML writer's own edge cases: empty metadata, legal XML names generated from hostile keys, escaping and the
 * XML 1.0 character filter, and the flat document structure.
 */
class XmlWireWriterTest {

    @Test
    void writesEmptyMetadataElementForNullAndEmptyMetadata() {
        XmlWireWriter nullMetadata = new XmlWireWriter();
        nullMetadata.metadata(null);
        assertEquals("<metadata/>", nullMetadata.result());

        XmlWireWriter emptyMetadata = new XmlWireWriter();
        emptyMetadata.metadata(Map.of());
        assertEquals("<metadata/>", emptyMetadata.result());
    }

    @Test
    void encodesMetadataKeysIntoLegalXmlNames() {
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put(null, "null-key");
        metadata.put("", "empty-key");
        metadata.put("valid.name-key", "valid-key");
        metadata.put("_under", "under-key");
        metadata.put("a\u00B7b", "middle-dot");
        metadata.put("a b", "space-key");
        metadata.put("1digit", "digit-key");

        XmlWireWriter writer = new XmlWireWriter();
        writer.metadata(metadata);
        String xml = writer.result();

        assertTrue(xml.contains("<_x0_>null-key</_x0_>"), xml);
        assertTrue(xml.contains("<_x0_>empty-key</_x0_>"), xml);
        assertTrue(xml.contains("<valid.name-key>valid-key</valid.name-key>"), xml);
        assertTrue(xml.contains("<_under>under-key</_under>"), xml);
        assertTrue(xml.contains("<a\u00B7b>middle-dot</a\u00B7b>"), xml);
        assertTrue(xml.contains("<a_x20_b>space-key</a_x20_b>"), xml);
        assertTrue(xml.contains("<_x31_digit>digit-key</_x31_digit>"), xml);
    }

    @Test
    void escapesXmlSpecialCharactersInElementValues() {
        XmlWireWriter writer = new XmlWireWriter();
        writer.optionalString("note", "a&b<c>d\"e'f\nline");

        assertEquals("<note>a&amp;b&lt;c&gt;d&quot;e&apos;f\nline</note>", writer.result());
    }

    @Test
    void dropsCharactersThatAreNotLegalInXml10AndKeepsSupplementaryCodePoints() {
        StringBuilder input = new StringBuilder();
        input.appendCodePoint(0x9).appendCodePoint(0xA).appendCodePoint(0xD)
            .append('A').appendCodePoint(0xD7FF).appendCodePoint(0xE000).appendCodePoint(0xFFFD)
            .appendCodePoint(0x1F600);
        input.appendCodePoint(0x0).appendCodePoint(0x8).appendCodePoint(0xB).appendCodePoint(0xC)
            .appendCodePoint(0x1F).appendCodePoint(0xD800).appendCodePoint(0xFFFE).appendCodePoint(0xFFFF);

        XmlWireWriter writer = new XmlWireWriter();
        writer.optionalString("v", input.toString());
        String xml = writer.result();

        String expectedAllowed = "\t\n\rA\uD7FF\uE000\uFFFD" + new String(Character.toChars(0x1F600));
        assertEquals("<v>" + expectedAllowed + "</v>", xml);
        assertFalse(xml.contains("\u0000"));
        assertFalse(xml.contains("\uD800"));
    }

    @Test
    void writesTheFlatStructureAndIgnoresNullWrappers() {
        XmlWireWriter writer = new XmlWireWriter();
        assertTrue(writer.metadataBeforeTimestamps());

        writer.beginObject(null);
        writer.beginObject("root");
        writer.optionalString("present", "value");
        writer.optionalString("absent", null);
        writer.number("count", 5);
        writer.bool("flag", true);
        writer.port("port", new PortInfo(10010, true));
        writer.dataCenterInfo(DataCenterInfo.MY_OWN);
        writer.metadata(Map.of("k", "v"));
        writer.beginArray("items");
        writer.beginArrayElement("item");
        writer.endArrayElement("item");
        writer.endArray();
        writer.endObject("root");
        writer.endObject(null);
        writer.close();

        String expected = "<root><present>value</present><count>5</count><flag>true</flag>"
            + "<port enabled=\"true\">10010</port>"
            + "<dataCenterInfo class=\"com.netflix.appinfo.InstanceInfo$DefaultDataCenterInfo\">"
            + "<name>MyOwn</name></dataCenterInfo>"
            + "<metadata><k>v</k></metadata><item></item></root>";
        assertEquals(expected, writer.result());
    }
}
