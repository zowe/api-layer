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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * YAML loader and validator of the policy file of the embedded policy engine (decision G5 of
 * #5108). Every invalid policy is rejected with a message naming the rule (or its position) and
 * the line; no regular expressions are supported and compared values are capped at 1024
 * characters.
 */
class McpPolicyLoaderTest {

    @Test
    void givenMinimalPolicy_whenLoaded_thenItHasVersionOneDefaultAllowAndNoRules() {
        McpPolicy policy = McpPolicyLoader.load("version: 1\n");

        assertEquals(1, policy.version());
        assertEquals(McpPolicyEffect.ALLOW, policy.defaultEffect());
        assertTrue(policy.rules().isEmpty());
    }

    @Test
    void givenFullPolicy_whenLoaded_thenEveryMatchFieldAndConditionIsKept() {
        McpPolicy policy = McpPolicyLoader.load("""
            version: 1
            defaultEffect: deny
            rules:
              - id: deny-writes
                effect: deny
                match:
                  service: Weather*
                  tool: update?
                  method: tools/call
                  user: ALICE
                  agent: bot*
                when:
                  - pointer: /record/id
                    equals: "42"
                  - pointer: /items/1/name
                    glob: "secret*"
                  - pointer: /command
                    prefix: "DELETE"
                  - pointer: /confirm
                    absent: true
              - id: allow-reads
                effect: allow
                match:
                  tool: read
            """);

        assertEquals(McpPolicyEffect.DENY, policy.defaultEffect());
        assertEquals(2, policy.rules().size());

        McpPolicyRule rule = policy.rules().get(0);
        assertEquals("deny-writes", rule.id());
        assertEquals(McpPolicyEffect.DENY, rule.effect());
        assertEquals("Weather*", rule.match().service());
        assertEquals("update?", rule.match().tool());
        assertEquals("tools/call", rule.match().method());
        assertEquals("ALICE", rule.match().user());
        assertEquals("bot*", rule.match().agent());
        List<McpPolicyCondition> conditions = rule.when();
        assertEquals(4, conditions.size());
        assertEquals(McpPolicyCondition.Operator.EQUALS, conditions.get(0).operator());
        assertEquals("/record/id", conditions.get(0).pointer());
        assertEquals("42", conditions.get(0).value());
        assertEquals(McpPolicyCondition.Operator.GLOB, conditions.get(1).operator());
        assertEquals("/items/1/name", conditions.get(1).pointer());
        assertEquals("secret*", conditions.get(1).value());
        assertEquals(McpPolicyCondition.Operator.PREFIX, conditions.get(2).operator());
        assertEquals("/command", conditions.get(2).pointer());
        assertEquals("DELETE", conditions.get(2).value());
        assertEquals(McpPolicyCondition.Operator.ABSENT, conditions.get(3).operator());
        assertEquals("/confirm", conditions.get(3).pointer());
        assertNull(conditions.get(3).value());
        assertTrue(conditions.get(3).isAbsent());
        assertTrue(rule.hasConditions());
    }

    @Test
    void givenFullPolicy_whenLoaded_thenSecondRuleIsKept() {
        McpPolicy policy = McpPolicyLoader.load("""
            version: 1
            defaultEffect: deny
            rules:
              - id: allow-reads
                effect: allow
                match:
                  tool: read
            """);

        McpPolicyRule second = policy.rules().get(0);
        assertEquals("allow-reads", second.id());
        assertEquals(McpPolicyEffect.ALLOW, second.effect());
        assertEquals("read", second.match().tool());
        assertNull(second.match().service());
        assertFalse(second.hasConditions());
    }

    @Test
    void givenRuleWithoutMatchAndWhen_whenLoaded_thenItMatchesAnyCall() {
        McpPolicy policy = McpPolicyLoader.load("""
            version: 1
            rules:
              - id: everything
                effect: deny
            """);

        McpPolicyRule rule = policy.rules().get(0);
        assertEquals(McpPolicyMatch.ANY, rule.match());
        assertTrue(rule.when().isEmpty());
        assertFalse(rule.hasConditions());
    }

    @Test
    void givenUppercaseEffects_whenLoaded_thenTheyAreAccepted() {
        McpPolicy policy = McpPolicyLoader.load("""
            version: 1
            defaultEffect: DENY
            rules:
              - id: allow-all
                effect: Allow
            """);

        assertEquals(McpPolicyEffect.DENY, policy.defaultEffect());
        assertEquals(McpPolicyEffect.ALLOW, policy.rules().get(0).effect());
    }

    @Test
    void givenEmptyPointer_whenLoaded_thenTheConditionRefersToTheWholeDocument() {
        McpPolicy policy = McpPolicyLoader.load("""
            version: 1
            rules:
              - id: root
                effect: allow
                when:
                  - pointer: ""
                    equals: "hello"
            """);

        assertEquals("", policy.rules().get(0).when().get(0).pointer());
    }

    @Test
    void givenAValueOf1024Characters_whenLoaded_thenItIsAccepted() {
        McpPolicy policy = McpPolicyLoader.load("version: 1\nrules:\n  - id: long\n    effect: deny\n"
            + "    when:\n      - pointer: /a\n        equals: \"" + "a".repeat(1024) + "\"\n");

        assertEquals(1024, policy.rules().get(0).when().get(0).value().length());
    }

    @Test
    void givenAMatchGlobOf1024Characters_whenLoaded_thenItIsAccepted() {
        McpPolicy policy = McpPolicyLoader.load("version: 1\nrules:\n  - id: long\n    effect: deny\n"
            + "    match:\n      tool: \"" + "a".repeat(1024) + "\"\n");

        assertEquals(1024, policy.rules().get(0).match().tool().length());
    }

    static Stream<Arguments> invalidPolicies() {
        return Stream.of(
            Arguments.of("empty content", "   \n", "the policy file is empty"),
            Arguments.of("null content", null, "the policy file is empty"),
            Arguments.of("not a mapping", "- a\n- b\n", "the policy file is not a YAML mapping"),
            Arguments.of("invalid YAML", "version: 1\nrules: [\n", "the policy file is not valid YAML"),
            Arguments.of("two YAML documents", "version: 1\n---\nversion: 1\n",
                "the policy file contains more than one YAML document"),
            Arguments.of("missing version", "defaultEffect: deny\n", "missing field 'version'"),
            Arguments.of("unsupported version", "version: 2\n", "unsupported version '2'"),
            Arguments.of("quoted version", "version: \"1\"\n", "'version' must be the integer 1"),
            Arguments.of("unknown root field", "version: 1\nscope: global\n", "unknown field 'scope'"),
            Arguments.of("duplicate root field", "version: 1\nversion: 1\n", "duplicate field 'version'"),
            Arguments.of("unknown defaultEffect", "version: 1\ndefaultEffect: maybe\n",
                "unknown defaultEffect 'maybe'"),
            Arguments.of("non-string defaultEffect", "version: 1\ndefaultEffect: 1\n",
                "'defaultEffect' must be a string"),
            Arguments.of("rules not a list", "version: 1\nrules: deny\n", "'rules' must be a list of rules"),
            Arguments.of("rule not a mapping", "version: 1\nrules:\n  - deny-all\n",
                "rule #1 (line 3): the rule is not a mapping"),
            Arguments.of("missing id", "version: 1\nrules:\n  - effect: deny\n",
                "rule #1 (line 3): missing field 'id'"),
            Arguments.of("blank id", "version: 1\nrules:\n  - id: \"  \"\n    effect: deny\n",
                "rule #1 (line 3): missing field 'id'"),
            Arguments.of("non-string id", "version: 1\nrules:\n  - id: 7\n    effect: deny\n",
                "rule #1 (line 3): 'id' must be a string"),
            Arguments.of("duplicate id", concat("version: 1\nrules:\n  - id: r1\n    effect: allow\n",
                "  - id: r1\n    effect: deny\n"), "rule 'r1' (line 5): duplicate id 'r1'"),
            Arguments.of("unknown rule field", concat("version: 1\nrules:\n  - id: r1\n    effect: deny\n",
                "    priority: 1\n"), "rule 'r1' (line 3): unknown field 'priority'"),
            Arguments.of("duplicate rule field", concat("version: 1\nrules:\n  - id: r1\n    effect: allow\n",
                "    effect: deny\n"), "rule #1 (line 5): duplicate field 'effect'"),
            Arguments.of("missing effect", "version: 1\nrules:\n  - id: r1\n    match:\n      tool: weather\n",
                "rule 'r1' (line 3): missing field 'effect'"),
            Arguments.of("unknown effect", "version: 1\nrules:\n  - id: r1\n    effect: block\n",
                "rule 'r1' (line 3): unknown effect 'block'"),
            Arguments.of("non-string effect", "version: 1\nrules:\n  - id: r1\n    effect: 1\n",
                "rule 'r1' (line 3): 'effect' must be a string"),
            Arguments.of("match not a mapping", concat("version: 1\nrules:\n  - id: r1\n    effect: deny\n",
                "    match: weather\n"), "rule 'r1' (line 3): 'match' must be a mapping"),
            Arguments.of("unknown match field", concat("version: 1\nrules:\n  - id: r1\n    effect: deny\n",
                "    match:\n      target: weather\n"), "rule 'r1' (line 3): unknown match field 'target'"),
            Arguments.of("non-string match field", concat("version: 1\nrules:\n  - id: r1\n    effect: deny\n",
                "    match:\n      tool: 5\n"), "rule 'r1' (line 3): match field 'tool' must be a string"),
            Arguments.of("long match glob", "version: 1\nrules:\n  - id: r1\n    effect: deny\n"
                + "    match:\n      tool: \"" + "a".repeat(1025) + "\"\n",
                "rule 'r1' (line 3): match field 'tool' is longer than 1024 characters"),
            Arguments.of("when not a list", concat("version: 1\nrules:\n  - id: r1\n    effect: deny\n",
                "    when: {pointer: /a}\n"), "rule 'r1' (line 3): 'when' must be a list of conditions"),
            Arguments.of("condition not a mapping", concat("version: 1\nrules:\n  - id: r1\n    effect: deny\n",
                "    when:\n      - /a\n"), "rule 'r1' (line 3), condition #1: the condition is not a mapping"),
            Arguments.of("unknown condition field", concat("version: 1\nrules:\n  - id: r1\n    effect: deny\n",
                "    when:\n      - pointer: /a\n        regex: \".*\"\n"),
                "rule 'r1' (line 3), condition #1: unknown field 'regex'"),
            Arguments.of("missing pointer", concat("version: 1\nrules:\n  - id: r1\n    effect: deny\n",
                "    when:\n      - equals: x\n"), "rule 'r1' (line 3), condition #1: missing field 'pointer'"),
            Arguments.of("non-string pointer", concat("version: 1\nrules:\n  - id: r1\n    effect: deny\n",
                "    when:\n      - pointer: 5\n        equals: x\n"),
                "rule 'r1' (line 3), condition #1: 'pointer' must be a string"),
            Arguments.of("pointer without a slash", concat("version: 1\nrules:\n  - id: r1\n    effect: deny\n",
                "    when:\n      - pointer: arguments/x\n        equals: x\n"),
                "condition #1: JSON Pointer 'arguments/x' must be empty or start with '/'"),
            Arguments.of("pointer with an invalid escape", concat("version: 1\nrules:\n  - id: r1\n    effect: deny\n",
                "    when:\n      - pointer: /a~2b\n        equals: x\n"),
                "condition #1: JSON Pointer '/a~2b' contains an invalid escape '~2'"),
            Arguments.of("pointer ending with a tilde", concat("version: 1\nrules:\n  - id: r1\n    effect: deny\n",
                "    when:\n      - pointer: /a~\n        equals: x\n"),
                "condition #1: JSON Pointer '/a~' ends with '~'"),
            Arguments.of("condition without an operator", concat("version: 1\nrules:\n  - id: r1\n    effect: deny\n",
                "    when:\n      - pointer: /a\n"),
                "rule 'r1' (line 3), condition #1: exactly one of equals, glob, prefix, absent is required"),
            Arguments.of("condition with two operators", concat("version: 1\nrules:\n  - id: r1\n    effect: deny\n",
                "    when:\n      - pointer: /a\n        equals: x\n        prefix: y\n"),
                "rule 'r1' (line 3), condition #1: exactly one of equals, glob, prefix, absent is required"),
            Arguments.of("non-string condition value", concat("version: 1\nrules:\n  - id: r1\n    effect: deny\n",
                "    when:\n      - pointer: /a\n        equals: 5\n"),
                "rule 'r1' (line 3), condition #1: the value of 'equals' must be a string"),
            Arguments.of("long condition value", "version: 1\nrules:\n  - id: r1\n    effect: deny\n"
                + "    when:\n      - pointer: /a\n        equals: \"" + "a".repeat(1025) + "\"\n",
                "rule 'r1' (line 3), condition #1: 'equals' is longer than 1024 characters"),
            Arguments.of("absent false", concat("version: 1\nrules:\n  - id: r1\n    effect: deny\n",
                "    when:\n      - pointer: /a\n        absent: false\n"),
                "rule 'r1' (line 3), condition #1: 'absent' must be true"),
            Arguments.of("absent not a boolean", concat("version: 1\nrules:\n  - id: r1\n    effect: deny\n",
                "    when:\n      - pointer: /a\n        absent: \"yes\"\n"),
                "rule 'r1' (line 3), condition #1: 'absent' must be true or false")
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidPolicies")
    void givenInvalidPolicy_whenLoaded_thenTheErrorNamesTheRuleAndLine(String name, String content,
                                                                      String expected) {
        McpPolicyException error = assertThrows(McpPolicyException.class, () -> McpPolicyLoader.load(content));

        assertTrue(error.getMessage().contains(expected),
            "expected '" + expected + "' in '" + error.getMessage() + "'");
    }


    private static String concat(String... parts) {
        return String.join("", parts);
    }
}
