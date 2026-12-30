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

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The syntax-neutral parse tree: child lookup by alternative names, numeric and boolean parsing fallbacks, and the
 * diagnostic toString.
 */
class WireNodeTest {

    private static WireNode child(String name, String text) {
        WireNode node = new WireNode(name);
        node.text(text);
        return node;
    }

    @Test
    void missingChildrenReturnEmptyCollectionsAndNull() {
        WireNode node = new WireNode("root");

        assertTrue(node.all("missing").isEmpty());
        assertFalse(node.hasChildren());
        assertNull(node.child("missing"));
        assertNull(node.string("missing"));
        assertNull(node.valueOrChild("missing"));
        assertEquals("WireNode[root, []]", node.toString());
    }

    @Test
    void childrenAreGroupedByNameAndAlternativeNamesAreTriedInOrder() {
        WireNode node = new WireNode("root");
        node.text("own");
        WireNode first = child("a", "one");
        WireNode second = child("a", "two");
        WireNode other = child("b", "three");
        node.add(first);
        node.add(second);
        node.add(other);

        assertTrue(node.hasChildren());
        assertEquals(List.of(first, second), node.all("a"));
        assertEquals(first, node.child("a"));
        assertEquals(first, node.child("missing", "a", "b"));
        assertEquals(other, node.child("missing", "b"));
        assertNull(node.child("missing", "alsoMissing"));
        assertEquals("three", node.string("missing", "b"));
        assertEquals("own", node.valueOrChild("missing"));
        assertEquals(List.of("a", "b"), List.copyOf(node.children().keySet()));
        assertEquals("WireNode[root=own, [a, b]]", node.toString());
    }

    @Test
    void valueOrChildFallsBackToAChildWhenOwnTextIsAbsent() {
        WireNode node = new WireNode("port");
        node.add(child("$", "8080"));

        assertEquals("8080", node.valueOrChild("$"));
        assertEquals("WireNode[port, [$]]", node.toString());
    }

    @Test
    void numberParsesTrimmedValuesAndFallsBackOnBlankOrInvalidInput() {
        WireNode node = new WireNode("root");
        node.add(child("valid", " 42 "));
        node.add(child("blank", "   "));
        node.add(child("invalid", "not-a-number"));

        assertEquals(42L, node.number(-1L, "valid"));
        assertEquals(-1L, node.number(-1L, "blank"));
        assertEquals(-1L, node.number(-1L, "invalid"));
        assertEquals(-1L, node.number(-1L, "missing"));
    }

    @Test
    void boolParsesTrueAndFalseAndFallsBackOnBlankOrMissingInput() {
        WireNode node = new WireNode("root");
        node.add(child("enabled", " true "));
        node.add(child("disabled", "FALSE"));
        node.add(child("blank", " "));

        assertTrue(node.bool(false, "enabled"));
        assertFalse(node.bool(true, "disabled"));
        assertTrue(node.bool(true, "blank"));
        assertFalse(node.bool(false, "missing"));
    }
}
