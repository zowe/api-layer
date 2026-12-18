/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.mcp;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case-insensitive globs of the embedded policy engine (decision G5 of #5108): {@code *} matches
 * any sequence, {@code ?} matches exactly one character, every other character is literal (no
 * regular expressions) and compared values are capped at 1024 characters.
 */
class McpPolicyGlobTest {

    @Test
    void givenStarAlone_whenMatched_thenAnyValueMatches() {
        assertTrue(McpPolicyGlob.matches("*", "mcpservice"));
        assertTrue(McpPolicyGlob.matches("*", ""));
        assertTrue(McpPolicyGlob.matches("*", "a b c"));
        assertTrue(McpPolicyGlob.matches("*", null));
    }

    @Test
    void givenEmptyPattern_whenMatched_thenOnlyAnEmptyValueMatches() {
        assertTrue(McpPolicyGlob.matches("", ""));
        assertTrue(McpPolicyGlob.matches("", null));
        assertFalse(McpPolicyGlob.matches("", "a"));
    }

    @Test
    void givenQuestionMark_whenMatched_thenItMatchesExactlyOneCharacter() {
        assertTrue(McpPolicyGlob.matches("bot?", "bot1"));
        assertTrue(McpPolicyGlob.matches("?", "x"));
        assertFalse(McpPolicyGlob.matches("bot?", "bot"));
        assertFalse(McpPolicyGlob.matches("bot?", "bot12"));
        assertFalse(McpPolicyGlob.matches("?", ""));
    }

    @Test
    void givenDifferentCase_whenMatched_thenTheGlobIsCaseInsensitive() {
        assertTrue(McpPolicyGlob.matches("MCP*", "mcpservice"));
        assertTrue(McpPolicyGlob.matches("weather", "WeAtHeR"));
        assertTrue(McpPolicyGlob.matches("b?t", "BOT"));
        assertFalse(McpPolicyGlob.matches("b?t", "BO"));
    }

    @Test
    void givenStarsAndLiterals_whenMatched_thenTheOrderAndTheLiteralPartsAreKept() {
        assertTrue(McpPolicyGlob.matches("tools/*/call", "tools/weather/call"));
        assertTrue(McpPolicyGlob.matches("tools/*/call", "tools//call"));
        assertFalse(McpPolicyGlob.matches("tools/*/call", "tools/weather/calls"));
        assertTrue(McpPolicyGlob.matches("a*b*c", "aXXbYYc"));
        assertFalse(McpPolicyGlob.matches("a*b*c", "aXXbYY"));
        assertTrue(McpPolicyGlob.matches("**", "anything"));
    }

    @Test
    void givenRegexMetacharacters_whenMatched_thenTheyAreLiteralCharacters() {
        assertFalse(McpPolicyGlob.matches("a.c", "abc"));
        assertTrue(McpPolicyGlob.matches("a.c", "a.c"));
        assertFalse(McpPolicyGlob.matches("[ab]", "a"));
        assertTrue(McpPolicyGlob.matches("[ab]", "[ab]"));
        assertFalse(McpPolicyGlob.matches("a+", "aa"));
        assertTrue(McpPolicyGlob.matches("a+", "a+"));
        assertFalse(McpPolicyGlob.matches("(a|b)", "a"));
        assertTrue(McpPolicyGlob.matches("(a|b)", "(a|b)"));
    }

    @Test
    void givenAValueLongerThanTheCap_whenMatched_thenOnlyTheFirst1024CharactersAreCompared() {
        assertEquals(1024, McpPolicyGlob.limit("a".repeat(2000)).length());
        assertEquals("abc", McpPolicyGlob.limit("abc"));
        assertEquals("", McpPolicyGlob.limit(null));

        assertTrue(McpPolicyGlob.matches("a".repeat(1024), "a".repeat(1500)));
        assertTrue(McpPolicyGlob.matches("a".repeat(1024), "a".repeat(1024) + "b"));
        assertFalse(McpPolicyGlob.matches("a".repeat(1023) + "b", "a".repeat(1024) + "b"));
        assertTrue(McpPolicyGlob.matches("a*", "a".repeat(5000)));
    }

}
