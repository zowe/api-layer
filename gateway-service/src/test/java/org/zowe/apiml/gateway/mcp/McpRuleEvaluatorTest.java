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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Evaluator of the embedded policy engine (decision G5 of #5108): the first matching rule wins,
 * no match falls back to the default effect, every match field is a case-insensitive glob, the
 * agent {@code -} matches calls without an agent id and every {@code when} condition must hold on
 * its JSON Pointer into the arguments (or params) of the call.
 */
class McpRuleEvaluatorTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final String SERVICE = "mcpservice";
    private static final String METHOD = "tools/call";
    private static final String TOOL = "weather";
    private static final String USER = "alice";
    private static final String AGENT = "bot1";

    private static JsonNode json(String content) {
        if (content == null) {
            return null;
        }
        try {
            return OBJECT_MAPPER.readTree(content);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static McpPolicyDecision evaluate(String policy, String serviceId, String method, String target,
                                              String userId, String agentId, String argumentsJson) {
        return new McpRuleEvaluator(McpPolicyLoader.load(policy))
            .evaluate(serviceId, method, target, userId, agentId, json(argumentsJson));
    }

    private static McpPolicyDecision evaluate(String policy, String argumentsJson) {
        return evaluate(policy, SERVICE, METHOD, TOOL, USER, AGENT, argumentsJson);
    }

    @Test
    void givenTwoMatchingRules_whenEvaluated_thenTheFirstRuleWins() {
        String policy = """
            version: 1
            defaultEffect: allow
            rules:
              - id: first
                effect: deny
                match:
                  tool: "*"
              - id: second
                effect: allow
                match:
                  tool: "*"
            """;

        McpPolicyDecision decision = evaluate(policy, "{}");

        assertEquals(McpPolicyEffect.DENY, decision.effect());
        assertEquals("first", decision.ruleId());
    }

    @Test
    void givenNoMatchingRule_whenDefaultAllow_thenTheCallIsAllowedByDefault() {
        String policy = """
            version: 1
            rules:
              - id: deny-writes
                effect: deny
                match:
                  tool: write
            """;

        McpPolicyDecision decision = evaluate(policy, "{}");

        assertEquals(McpPolicyEffect.ALLOW, decision.effect());
        assertNull(decision.ruleId());
    }

    @Test
    void givenNoMatchingRule_whenDefaultDeny_thenTheCallIsDeniedByDefault() {
        String policy = """
            version: 1
            defaultEffect: deny
            rules:
              - id: allow-reads
                effect: allow
                match:
                  tool: read
            """;

        McpPolicyDecision decision = evaluate(policy, "{}");

        assertEquals(McpPolicyEffect.DENY, decision.effect());
        assertNull(decision.ruleId());
    }

    @Test
    void givenRuleMatchingOnlyTheService_whenEvaluated_thenOnlyThatServiceMatches() {
        String policy = """
            version: 1
            defaultEffect: deny
            rules:
              - id: by-service
                effect: allow
                match:
                  service: MCP*
            """;

        assertEquals(McpPolicyEffect.ALLOW,
            evaluate(policy, SERVICE, METHOD, TOOL, USER, AGENT, "{}").effect());
        assertEquals("by-service",
            evaluate(policy, SERVICE, METHOD, TOOL, USER, AGENT, "{}").ruleId());
        assertEquals(McpPolicyEffect.DENY, evaluate(policy, "other", METHOD, TOOL, USER, AGENT, "{}").effect());
    }

    @Test
    void givenRuleMatchingOnlyTheTool_whenEvaluated_thenOnlyThatToolMatches() {
        String policy = """
            version: 1
            defaultEffect: deny
            rules:
              - id: by-tool
                effect: allow
                match:
                  tool: WEATHER
            """;

        assertEquals("by-tool", evaluate(policy, SERVICE, METHOD, TOOL, USER, AGENT, "{}").ruleId());
        assertEquals(McpPolicyEffect.DENY, evaluate(policy, SERVICE, METHOD, "other", USER, AGENT, "{}").effect());
        assertEquals(McpPolicyEffect.DENY, evaluate(policy, SERVICE, METHOD, null, USER, AGENT, "{}").effect());
    }

    @Test
    void givenRuleMatchingOnlyTheMethod_whenEvaluated_thenOnlyThatMethodMatches() {
        String policy = """
            version: 1
            defaultEffect: deny
            rules:
              - id: by-method
                effect: allow
                match:
                  method: tools/call
            """;

        assertEquals("by-method", evaluate(policy, SERVICE, METHOD, TOOL, USER, AGENT, "{}").ruleId());
        assertEquals(McpPolicyEffect.DENY, evaluate(policy, SERVICE, "tools/list", TOOL, USER, AGENT, "{}").effect());
    }

    @Test
    void givenRuleMatchingOnlyTheUser_whenEvaluated_thenOnlyThatUserMatches() {
        String policy = """
            version: 1
            defaultEffect: deny
            rules:
              - id: by-user
                effect: allow
                match:
                  user: Alice
            """;

        assertEquals("by-user", evaluate(policy, SERVICE, METHOD, TOOL, USER, AGENT, "{}").ruleId());
        assertEquals(McpPolicyEffect.DENY, evaluate(policy, SERVICE, METHOD, TOOL, "bob", AGENT, "{}").effect());
        assertEquals(McpPolicyEffect.DENY, evaluate(policy, SERVICE, METHOD, TOOL, null, AGENT, "{}").effect());
    }

    @Test
    void givenRuleMatchingOnlyTheAgent_whenEvaluated_thenOnlyThatAgentMatches() {
        String policy = """
            version: 1
            defaultEffect: deny
            rules:
              - id: by-agent
                effect: allow
                match:
                  agent: BOT?
            """;

        assertEquals("by-agent", evaluate(policy, SERVICE, METHOD, TOOL, USER, AGENT, "{}").ruleId());
        assertEquals(McpPolicyEffect.DENY, evaluate(policy, SERVICE, METHOD, TOOL, USER, "bot12", "{}").effect());
        assertEquals(McpPolicyEffect.DENY, evaluate(policy, SERVICE, METHOD, TOOL, USER, null, "{}").effect());
    }

    @Test
    void givenRuleWithOnlyAnId_whenEvaluated_thenItMatchesEveryCallEvenWithoutUserAgentOrTool() {
        String policy = """
            version: 1
            rules:
              - id: everything
                effect: deny
            """;

        McpPolicyDecision decision = evaluate(policy, null, null, null, null, null, null);

        assertEquals(McpPolicyEffect.DENY, decision.effect());
        assertEquals("everything", decision.ruleId());
    }

    @Test
    void givenRuleWithTheToolGlobAlone_whenTheCallHasNoTool_thenTheRuleDoesNotMatch() {
        String policy = """
            version: 1
            defaultEffect: allow
            rules:
              - id: any-tool
                effect: deny
                match:
                  tool: "*"
            """;

        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, SERVICE, METHOD, null, USER, AGENT, "{}").effect());
        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, SERVICE, METHOD, "", USER, AGENT, "{}").effect());
        assertEquals(McpPolicyEffect.DENY, evaluate(policy, SERVICE, METHOD, TOOL, USER, AGENT, "{}").effect());
    }

    @Test
    void givenAgentDash_whenTheCallHasNoAgent_thenTheRuleMatchesOnlySuchCalls() {
        String policy = """
            version: 1
            defaultEffect: allow
            rules:
              - id: no-agent
                effect: deny
                match:
                  agent: "-"
            """;

        McpPolicyDecision noAgent = evaluate(policy, SERVICE, METHOD, TOOL, USER, null, "{}");
        assertEquals(McpPolicyEffect.DENY, noAgent.effect());
        assertEquals("no-agent", noAgent.ruleId());
        assertEquals("no-agent", evaluate(policy, SERVICE, METHOD, TOOL, USER, "", "{}").ruleId());
        assertNull(evaluate(policy, SERVICE, METHOD, TOOL, USER, AGENT, "{}").ruleId());
        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, SERVICE, METHOD, TOOL, USER, AGENT, "{}").effect());
    }

    @Test
    void givenAgentStar_whenTheCallHasNoAgent_thenTheRuleDoesNotMatch() {
        String policy = """
            version: 1
            defaultEffect: allow
            rules:
              - id: any-agent
                effect: deny
                match:
                  agent: "*"
            """;

        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, SERVICE, METHOD, TOOL, USER, null, "{}").effect());
        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, SERVICE, METHOD, TOOL, USER, "", "{}").effect());
        assertEquals(McpPolicyEffect.DENY, evaluate(policy, SERVICE, METHOD, TOOL, USER, AGENT, "{}").effect());
    }

    @Test
    void givenWhenEqualsOnANestedPointer_whenTheValueMatches_thenTheRuleApplies() {
        String policy = """
            version: 1
            defaultEffect: allow
            rules:
              - id: deny-admin
                effect: deny
                when:
                  - pointer: /options/mode
                    equals: admin
            """;

        assertEquals("deny-admin", evaluate(policy, "{\"options\":{\"mode\":\"admin\"}}").ruleId());
        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, "{\"options\":{\"mode\":\"user\"}}").effect());
        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, "{\"options\":{}}").effect());
        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, "{}").effect());
    }

    @Test
    void givenWhenEquals_whenTheValueDiffersOnlyInCase_thenTheRuleDoesNotApply() {
        String policy = """
            version: 1
            defaultEffect: allow
            rules:
              - id: deny-admin
                effect: deny
                when:
                  - pointer: /mode
                    equals: admin
            """;

        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, "{\"mode\":\"ADMIN\"}").effect());
        assertEquals(McpPolicyEffect.DENY, evaluate(policy, "{\"mode\":\"admin\"}").effect());
    }

    @Test
    void givenWhenGlob_whenTheValueMatchesIgnoringCase_thenTheRuleApplies() {
        String policy = """
            version: 1
            defaultEffect: allow
            rules:
              - id: deny-temp
                effect: deny
                when:
                  - pointer: /table
                    glob: "TEMP_*"
            """;

        assertEquals("deny-temp", evaluate(policy, "{\"table\":\"temp_users\"}").ruleId());
        assertEquals("deny-temp", evaluate(policy, "{\"table\":\"Temp_\"}").ruleId());
        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, "{\"table\":\"prod_users\"}").effect());
    }

    @Test
    void givenWhenGlobWithAQuestionMark_whenTheValueHasTheWrongLength_thenTheRuleDoesNotApply() {
        String policy = """
            version: 1
            defaultEffect: allow
            rules:
              - id: deny-two
                effect: deny
                when:
                  - pointer: /region
                    glob: "r?"
            """;

        assertEquals(McpPolicyEffect.DENY, evaluate(policy, "{\"region\":\"r1\"}").effect());
        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, "{\"region\":\"r10\"}").effect());
        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, "{\"region\":\"r\"}").effect());
    }

    @Test
    void givenWhenPrefix_whenTheValueStartsWithThePrefix_thenTheRuleApplies() {
        String policy = """
            version: 1
            defaultEffect: allow
            rules:
              - id: deny-delete
                effect: deny
                when:
                  - pointer: /command
                    prefix: "DELETE "
            """;

        assertEquals("deny-delete", evaluate(policy, "{\"command\":\"DELETE FROM users\"}").ruleId());
        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, "{\"command\":\"delete FROM users\"}").effect());
        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, "{\"command\":\"SELECT 1\"}").effect());
        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, "{}").effect());
    }

    @Test
    void givenWhenAbsent_whenThePointerIsMissing_thenTheRuleApplies() {
        String policy = """
            version: 1
            defaultEffect: allow
            rules:
              - id: deny-without-confirmation
                effect: deny
                when:
                  - pointer: /confirm
                    absent: true
            """;

        assertEquals("deny-without-confirmation", evaluate(policy, "{\"name\":\"x\"}").ruleId());
        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, "{\"confirm\":true}").effect());
        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, "{\"confirm\":false}").effect());
        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, "{\"confirm\":\"\"}").effect());
    }

    @Test
    void givenWhenAbsent_whenTheParentIsMissingOrTheValueIsNull_thenThePointerCountsAsAbsent() {
        String policy = """
            version: 1
            defaultEffect: allow
            rules:
              - id: no-options
                effect: deny
                when:
                  - pointer: /options/deep/value
                    absent: true
            """;

        assertEquals(McpPolicyEffect.DENY, evaluate(policy, "{}").effect());
        assertEquals(McpPolicyEffect.DENY, evaluate(policy, "{\"options\":{}}").effect());
        assertEquals(McpPolicyEffect.DENY, evaluate(policy, "{\"options\":\"text\"}").effect());
        assertEquals(McpPolicyEffect.DENY, evaluate(policy, "{\"options\":{\"deep\":{\"value\":null}}}").effect());
        assertEquals(McpPolicyEffect.ALLOW,
            evaluate(policy, "{\"options\":{\"deep\":{\"value\":\"x\"}}}").effect());
    }

    @Test
    void givenWhenConditionsOnAnArrayIndex_whenTheElementMatches_thenTheRuleApplies() {
        String policy = """
            version: 1
            defaultEffect: allow
            rules:
              - id: deny-secret-item
                effect: deny
                when:
                  - pointer: /items/1/name
                    glob: "secret*"
            """;

        assertEquals("deny-secret-item",
            evaluate(policy, "{\"items\":[{\"name\":\"public\"},{\"name\":\"secret.txt\"}]}").ruleId());
        assertEquals(McpPolicyEffect.ALLOW,
            evaluate(policy, "{\"items\":[{\"name\":\"secret.txt\"},{\"name\":\"public\"}]}").effect());
    }

    @Test
    void givenAnArrayPointer_whenTheIndexIsOutOfRangeOrNotACanonicalIndex_thenThePointerIsMissing() {
        String policy = """
            version: 1
            defaultEffect: allow
            rules:
              - id: missing
                effect: deny
                when:
                  - pointer: /items/1/name
                    absent: true
            """;

        assertEquals(McpPolicyEffect.DENY, evaluate(policy, "{\"items\":[{\"name\":\"a\"}]}").effect());
        assertEquals(McpPolicyEffect.DENY, evaluate(policy, "{\"items\":[]}").effect());
        assertEquals(McpPolicyEffect.DENY, evaluate(policy, "{\"items\":\"text\"}").effect());
        assertEquals(McpPolicyEffect.ALLOW,
            evaluate(policy, "{\"items\":[{\"name\":\"a\"},{\"name\":\"b\"}]}").effect());

        String zeroPrefixed = """
            version: 1
            defaultEffect: allow
            rules:
              - id: missing
                effect: deny
                when:
                  - pointer: /items/01/name
                    absent: true
              - id: dash
                effect: deny
                when:
                  - pointer: /items/-/name
                    absent: true
            """;

        assertEquals(McpPolicyEffect.DENY,
            evaluate(zeroPrefixed, "{\"items\":[{\"name\":\"a\"},{\"name\":\"b\"}]}").effect());
    }

    @Test
    void givenPointerEscapes_whenTheKeysContainSlashOrTilde_thenTheKeyIsResolved() {
        String policy = """
            version: 1
            defaultEffect: allow
            rules:
              - id: slash
                effect: deny
                when:
                  - pointer: /a~1b
                    equals: "1"
              - id: tilde
                effect: deny
                when:
                  - pointer: /a~0b
                    equals: "2"
            """;

        assertEquals("slash", evaluate(policy, "{\"a/b\":\"1\"}").ruleId());
        assertEquals("tilde", evaluate(policy, "{\"a~b\":\"2\"}").ruleId());
        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, "{\"a~1b\":\"1\"}").effect());
    }

    @Test
    void givenWhichHandlesAWholeDocument_whenTheDocumentIsTextual_thenEqualsComparesIt() {
        String policy = """
            version: 1
            defaultEffect: allow
            rules:
              - id: plain
                effect: deny
                when:
                  - pointer: ""
                    equals: hello
            """;

        assertEquals("plain", evaluate(policy, "\"hello\"").ruleId());
        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, "\"world\"").effect());
        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, "{\"a\":\"hello\"}").effect());
    }

    @Test
    void givenWhenEquals_whenTheValueIsANumberOrBoolean_thenItIsComparedAsText() {
        String policy = """
            version: 1
            defaultEffect: allow
            rules:
              - id: five
                effect: deny
                when:
                  - pointer: /count
                    equals: "5"
              - id: flag-true
                effect: deny
                when:
                  - pointer: /flag
                    equals: "true"
            """;

        assertEquals("five", evaluate(policy, "{\"count\":5}").ruleId());
        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, "{\"count\":6}").effect());
        assertEquals("flag-true", evaluate(policy, "{\"flag\":true}").ruleId());
        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, "{\"flag\":\"false\"}").effect());
    }

    @Test
    void givenWhenConditionsOnAnObjectOrArray_whenComparedWithEquals_thenTheyNeverMatch() {
        String policy = """
            version: 1
            defaultEffect: allow
            rules:
              - id: object
                effect: deny
                when:
                  - pointer: /obj
                    equals: "x"
              - id: array
                effect: deny
                when:
                  - pointer: /arr
                    prefix: "x"
              - id: missing
                effect: deny
                when:
                  - pointer: /obj
                    absent: true
            """;

        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, "{\"obj\":{\"a\":1},\"arr\":[\"x\"]}").effect());
    }

    @Test
    void givenSeveralWhenConditions_whenOneOfThemDoesNotHold_thenTheRuleDoesNotApply() {
        String policy = """
            version: 1
            defaultEffect: allow
            rules:
              - id: deny-combo
                effect: deny
                when:
                  - pointer: /tool
                    equals: sql
                  - pointer: /mode
                    equals: write
            """;

        assertEquals("deny-combo", evaluate(policy, "{\"tool\":\"sql\",\"mode\":\"write\"}").ruleId());
        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, "{\"tool\":\"sql\",\"mode\":\"read\"}").effect());
        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, "{\"tool\":\"sql\"}").effect());
    }

    @Test
    void givenARuleWhoseMatchHoldsButWhoseConditionFails_whenEvaluated_thenTheNextRuleIsConsidered() {
        String policy = """
            version: 1
            defaultEffect: deny
            rules:
              - id: deny-write-admin
                effect: deny
                match:
                  tool: weather
                when:
                  - pointer: /mode
                    equals: write
              - id: allow-weather
                effect: allow
                match:
                  tool: weather
            """;

        assertEquals("deny-write-admin", evaluate(policy, "{\"mode\":\"write\"}").ruleId());
        McpPolicyDecision decision = evaluate(policy, "{\"mode\":\"read\"}");
        assertEquals(McpPolicyEffect.ALLOW, decision.effect());
        assertEquals("allow-weather", decision.ruleId());
    }

    @Test
    void givenWhenConditions_whenThereAreNoArguments_thenOnlyAbsentHolds() {
        String policy = """
            version: 1
            defaultEffect: allow
            rules:
              - id: absent
                effect: deny
                when:
                  - pointer: /a
                    absent: true
              - id: equals
                effect: deny
                when:
                  - pointer: /a
                    equals: x
            """;

        assertEquals("absent", evaluate(policy, null).ruleId());
    }

    @Test
    void givenWhenEquals_whenTheValueIsLongerThan1024Characters_thenOnlyTheFirst1024AreCompared() {
        String policy = "version: 1\ndefaultEffect: allow\nrules:\n  - id: cap\n    effect: deny\n"
            + "    when:\n      - pointer: /code\n        equals: \"" + "a".repeat(1024) + "\"\n";

        assertEquals("cap", evaluate(policy, "{\"code\":\"" + "a".repeat(1024) + "b\"}").ruleId());
        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, "{\"code\":\"" + "a".repeat(1023) + "b\"}").effect());
    }

    @Test
    void givenWhenGlob_whenTheValueIsLongerThan1024Characters_thenOnlyTheFirst1024AreCompared() {
        String policy = "version: 1\ndefaultEffect: allow\nrules:\n  - id: cap\n    effect: deny\n"
            + "    when:\n      - pointer: /code\n        glob: \"" + "a".repeat(1024) + "\"\n";

        assertEquals("cap", evaluate(policy, "{\"code\":\"" + "a".repeat(2000) + "\"}").ruleId());
        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, "{\"code\":\"" + "a".repeat(1023) + "b\"}").effect());
    }

    @Test
    void givenWhenEquals_whenTheValueAtThePointerIsMissing_thenTheRuleDoesNotApply() {
        String policy = """
            version: 1
            defaultEffect: allow
            rules:
              - id: deny-x
                effect: deny
                when:
                  - pointer: /a
                    equals: x
              - id: deny-null
                effect: deny
                when:
                  - pointer: /b
                    prefix: ""
            """;

        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, "{}").effect());
        assertEquals(McpPolicyEffect.ALLOW, evaluate(policy, "{\"a\":null,\"b\":null}").effect());
    }

}
