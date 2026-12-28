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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The format enum drives both {@code RegistryRepresentation} (the Accept-header negotiation) and the writer
 * selection. Every syntax/compactness combination must resolve to exactly one of the four formats.
 */
class WireFormatTest {

    @Test
    void ofResolvesAllSyntaxAndCompactnessCombinations() {
        assertEquals(WireFormat.JSON_FULL, WireFormat.of(WireFormat.Syntax.JSON, false));
        assertEquals(WireFormat.JSON_COMPACT, WireFormat.of(WireFormat.Syntax.JSON, true));
        assertEquals(WireFormat.XML_FULL, WireFormat.of(WireFormat.Syntax.XML, false));
        assertEquals(WireFormat.XML_COMPACT, WireFormat.of(WireFormat.Syntax.XML, true));
    }

    @Test
    void eachFormatReportsItsSyntaxAndCompactness() {
        assertEquals(WireFormat.Syntax.JSON, WireFormat.JSON_FULL.syntax());
        assertFalse(WireFormat.JSON_FULL.compact());
        assertEquals(WireFormat.Syntax.JSON, WireFormat.JSON_COMPACT.syntax());
        assertTrue(WireFormat.JSON_COMPACT.compact());
        assertEquals(WireFormat.Syntax.XML, WireFormat.XML_FULL.syntax());
        assertFalse(WireFormat.XML_FULL.compact());
        assertEquals(WireFormat.Syntax.XML, WireFormat.XML_COMPACT.syntax());
        assertTrue(WireFormat.XML_COMPACT.compact());
    }
}
