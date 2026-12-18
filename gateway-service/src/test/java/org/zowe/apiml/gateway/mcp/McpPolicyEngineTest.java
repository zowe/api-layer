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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.zowe.apiml.message.yaml.YamlMessageService;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Startup of the embedded policy engine (decision G5 of #5108): with the switch off no policy
 * file is read and the evaluator is never consulted; with the switch on an invalid or unreadable
 * policy file is logged as an error and every call is denied (fail closed) while the Gateway
 * still starts.
 */
class McpPolicyEngineTest {

    private static final String POLICY_FILE_INVALID_NUMBER = "ZWEAG741";

    private static final String VALID_POLICY = """
        version: 1
        defaultEffect: allow
        rules:
          - id: deny-weather
            effect: deny
            match:
              tool: weather
        """;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final YamlMessageService messageService = new YamlMessageService("/gateway-log-messages.yml");
    private final List<Path> files = new ArrayList<>();

    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(McpPolicyEngine.class)).addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(McpPolicyEngine.class)).detachAppender(logs);
        for (Path file : files) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                // the temporary policy files are removed on a best effort basis
            }
        }
    }

    private String writePolicyFile(String content) {
        try {
            Path file = Files.createTempFile("mcp-policy", ".yml");
            Files.writeString(file, content);
            files.add(file);
            return file.toString();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private String tempDirectory() {
        try {
            Path directory = Files.createTempDirectory("mcp-policy-dir");
            files.add(directory);
            return directory.toString();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private McpPolicyEngine engine(boolean enabled, String file) {
        return new McpPolicyEngine(new McpPolicyProperties(enabled, file), messageService);
    }

    private List<String> messages(Level level) {
        return logs.list.stream()
            .filter(event -> event.getLevel() == level)
            .map(ILoggingEvent::getFormattedMessage)
            .toList();
    }

    private McpPolicyDecision call(McpPolicyEngine engine, String target) {
        try {
            return engine.evaluate("mcpservice", "tools/call", target, "alice", "bot1",
                objectMapper.readTree("{}"));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void assertDeniedByDefault(McpPolicyDecision decision) {
        assertEquals(McpPolicyEffect.DENY, decision.effect());
        assertNull(decision.ruleId());
        assertTrue(decision.isDeny());
    }

    @Test
    void givenSwitchOff_whenEngineStarts_thenNoEvaluatorIsConfigured() {
        McpPolicyEngine engine = engine(false, null);

        assertFalse(engine.isEnabled());
        assertTrue(engine.evaluator().isEmpty());
        assertTrue(logs.list.isEmpty(), logs.list.toString());
    }

    @Test
    void givenSwitchOffAndAnInvalidPolicyFile_whenEngineStarts_thenTheFileIsNeverRead() {
        McpPolicyEngine engine = engine(false, writePolicyFile("version: 99\nrules: nope\n"));

        assertFalse(engine.isEnabled());
        assertTrue(engine.evaluator().isEmpty());
        assertTrue(logs.list.isEmpty(), logs.list.toString());
    }

    @Test
    void givenSwitchOffAndAMissingPolicyFile_whenEngineStarts_thenNothingIsLogged() {
        McpPolicyEngine engine = engine(false, "/nonexistent/mcp-policy.yml");

        assertFalse(engine.isEnabled());
        assertTrue(engine.evaluator().isEmpty());
        assertTrue(logs.list.isEmpty(), logs.list.toString());
    }

    @Test
    void givenSwitchOff_whenEvaluated_thenTheEvaluatorIsNeverConsulted() {
        McpPolicyEngine engine = engine(false, writePolicyFile(VALID_POLICY));

        assertThrows(IllegalStateException.class, () -> call(engine, "weather"));
        assertTrue(logs.list.isEmpty(), logs.list.toString());
    }

    @Test
    void givenSwitchOnAndAValidPolicy_whenEvaluated_thenTheRuleDecides() {
        McpPolicyEngine engine = engine(true, writePolicyFile(VALID_POLICY));

        assertTrue(engine.isEnabled());
        assertTrue(engine.evaluator().isPresent());
        McpPolicyDecision denied = call(engine, "weather");
        assertEquals(McpPolicyEffect.DENY, denied.effect());
        assertEquals("deny-weather", denied.ruleId());
        McpPolicyDecision allowed = call(engine, "other");
        assertEquals(McpPolicyEffect.ALLOW, allowed.effect());
        assertNull(allowed.ruleId());
        assertTrue(messages(Level.ERROR).isEmpty(), logs.list.toString());
    }

    @Test
    void givenSwitchOnAndAnInvalidPolicy_whenEngineStarts_thenItLogsAnErrorAndDeniesEverything() {
        String file = writePolicyFile("""
            version: 1
            defaultEffect: allow
            rules:
              - id: deny-weather
                effect: block
            """);

        McpPolicyEngine engine = engine(true, file);

        assertTrue(engine.isEnabled());
        assertTrue(engine.evaluator().isPresent());
        List<String> errors = messages(Level.ERROR);
        assertEquals(1, errors.size(), logs.list.toString());
        assertTrue(errors.get(0).contains(POLICY_FILE_INVALID_NUMBER), errors.get(0));
        assertTrue(errors.get(0).contains(file), errors.get(0));
        assertTrue(errors.get(0).contains("rule 'deny-weather' (line 4): unknown effect 'block'"), errors.get(0));
        assertDeniedByDefault(call(engine, "other"));
        assertDeniedByDefault(call(engine, "weather"));
    }

    @Test
    void givenSwitchOnAndAMissingPolicyFile_whenEngineStarts_thenItLogsAnErrorAndDeniesEverything() {
        String file = "/nonexistent/directory/mcp-policy.yml";

        McpPolicyEngine engine = engine(true, file);

        assertTrue(engine.isEnabled());
        List<String> errors = messages(Level.ERROR);
        assertEquals(1, errors.size(), logs.list.toString());
        assertTrue(errors.get(0).contains(POLICY_FILE_INVALID_NUMBER), errors.get(0));
        assertTrue(errors.get(0).contains(file), errors.get(0));
        assertDeniedByDefault(call(engine, "weather"));
    }

    @Test
    void givenSwitchOnAndADirectory_whenEngineStarts_thenItLogsAnErrorAndDeniesEverything() {
        String directory = tempDirectory();

        McpPolicyEngine engine = engine(true, directory);

        assertTrue(engine.isEnabled());
        List<String> errors = messages(Level.ERROR);
        assertEquals(1, errors.size(), logs.list.toString());
        assertTrue(errors.get(0).contains(POLICY_FILE_INVALID_NUMBER), errors.get(0));
        assertTrue(errors.get(0).contains(directory), errors.get(0));
        assertDeniedByDefault(call(engine, "weather"));
    }

    @Test
    void givenSwitchOnAndNoFileConfigured_whenEngineStarts_thenItLogsAnErrorAndDeniesEverything() {
        McpPolicyEngine engine = engine(true, null);

        assertTrue(engine.isEnabled());
        List<String> errors = messages(Level.ERROR);
        assertEquals(1, errors.size(), logs.list.toString());
        assertTrue(errors.get(0).contains(POLICY_FILE_INVALID_NUMBER), errors.get(0));
        assertTrue(errors.get(0).contains("apiml.mcp.policy.file"), errors.get(0));
        assertDeniedByDefault(call(engine, "weather"));
    }

    @Test
    void givenSwitchOnAndAnEmptyPolicyFile_whenEngineStarts_thenItLogsAnErrorAndDeniesEverything() {
        String file = writePolicyFile("  \n");

        McpPolicyEngine engine = engine(true, file);

        assertTrue(engine.isEnabled());
        List<String> errors = messages(Level.ERROR);
        assertEquals(1, errors.size(), logs.list.toString());
        assertTrue(errors.get(0).contains(POLICY_FILE_INVALID_NUMBER), errors.get(0));
        assertTrue(errors.get(0).contains("the policy file is empty"), errors.get(0));
        assertDeniedByDefault(call(engine, "weather"));
    }

}
