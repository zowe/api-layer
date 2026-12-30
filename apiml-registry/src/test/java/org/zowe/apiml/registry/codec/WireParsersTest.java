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

import javax.xml.stream.XMLStreamException;
import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Parser-level edge cases: root JSON arrays, JSON null and scalar roots, XML text split across CDATA and comments,
 * attribute flattening, and malformed payloads.
 */
class WireParsersTest {

    private final WireParsers parsers = new WireParsers();

    @Test
    void parsesAJsonArrayAtTheRootAsUnnamedChildren() throws IOException {
        WireNode root = parsers.parseJson("[{\"instanceId\":\"a\"},{\"instanceId\":\"b\"}]");

        List<WireNode> elements = root.all("");
        assertEquals(2, elements.size(), "an unmatched root array has no field name to key on");
        assertEquals("a", elements.get(0).string("instanceId"));
        assertEquals("b", elements.get(1).string("instanceId"));
        assertNull(root.text());
    }

    @Test
    void parsesJsonNullScalarsAndNestedArrays() throws IOException {
        WireNode nullRoot = parsers.parseJson("null");
        assertNull(nullRoot.text());
        assertTrue(nullRoot.children().isEmpty());

        WireNode scalar = parsers.parseJson("\"plain\"");
        assertEquals("plain", scalar.text());

        WireNode nested = parsers.parseJson("{\"tags\":[\"one\",\"two\"]}");
        List<WireNode> tags = nested.all("tags");
        assertEquals(2, tags.size());
        assertEquals("one", tags.get(0).text());
        assertEquals("two", tags.get(1).text());
    }

    @Test
    void concatenatesXmlTextSplitAcrossCdataCommentsAndElements() throws XMLStreamException {
        WireNode tree = parsers.parseXml("<root>a<![CDATA[b]]><!-- ignored -->c</root>");

        WireNode root = tree.all("root").get(0);
        assertEquals("abc", root.text(), "CDATA and character events are the same text to the mapper");
    }

    @Test
    void flattensXmlAttributesAndIgnoresBlankWhitespace() throws XMLStreamException {
        WireNode tree = parsers.parseXml("<?xml version=\"1.0\"?><root id=\"x\">\n  <child>v</child>\n</root>");

        WireNode root = tree.all("root").get(0);
        assertEquals("x", root.string("id"));
        assertEquals("v", root.all("child").get(0).text());
        assertNull(root.text(), "indentation between elements must not become text content");
    }

    @Test
    void rejectsMalformedJsonAndXmlPayloads() {
        assertThrows(IOException.class, () -> parsers.parseJson("{broken"));
        assertThrows(XMLStreamException.class, () -> parsers.parseXml("<root>"));
    }
}
