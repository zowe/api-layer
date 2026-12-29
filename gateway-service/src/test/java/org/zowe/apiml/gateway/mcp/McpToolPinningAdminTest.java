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
import org.zowe.apiml.gateway.mcp.McpToolPinning.Pin;
import org.zowe.apiml.gateway.mcp.McpToolPinning.PinChange;
import org.zowe.apiml.gateway.mcp.McpToolPinning.PinChange.Outcome;
import org.zowe.apiml.gateway.mcp.McpToolPinning.PinStatus;
import org.zowe.apiml.message.yaml.YamlMessageService;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins admin API of the pinning of the MCP tool definitions (decision H2 of #5108): approving a
 * definition hash that matches the current definition, refusing any other hash, removing a pin,
 * listing the pins with their status and rewriting the pin file atomically, with the memory-only
 * fallback when no file is configured or the file cannot be written.
 */
class McpToolPinningAdminTest {

    private static final String SERVICE_ID = "mcpservice";
    private static final String TOOL = "weather";
    private static final String OTHER_TOOL = "admin";
    private static final String OTHER_HASH = "0".repeat(64);
    private static final String PIN_FILE_ERROR_NUMBER = "ZWEAG747";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final McpToolRegistry registry = new McpToolRegistry(objectMapper);
    private final YamlMessageService messageService = new YamlMessageService("/gateway-log-messages.yml");
    private final List<Path> files = new ArrayList<>();

    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(McpToolPinning.class)).addAppender(logs);
        recordTools();
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(McpToolPinning.class)).detachAppender(logs);
        for (Path file : files) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                // the temporary pin files are removed on a best effort basis
            }
        }
    }

    private void recordTools() {
        try {
            registry.recordPage(SERVICE_ID, null, objectMapper.readTree("{\"tools\":["
                + "{\"name\":\"" + TOOL + "\",\"title\":\"Weather\",\"description\":\"Forecast\","
                + "\"inputSchema\":{\"type\":\"object\"}},"
                + "{\"name\":\"" + OTHER_TOOL + "\",\"title\":\"Administration\",\"description\":\"Admin tool\","
                + "\"inputSchema\":{\"type\":\"object\"}}]}"));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private String hash(String tool) {
        McpTool recorded = registry.getTools(SERVICE_ID).get(tool);
        assertNotNull(recorded, "the tool must be recorded");
        return recorded.definitionHash();
    }

    private String pinFile(String content) {
        try {
            Path file = Files.createTempFile("mcp-pins", ".json");
            Files.writeString(file, content);
            files.add(file);
            return file.toString();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private McpToolPinning pinning(String mode, String file, boolean trustOnFirstUse) {
        return new McpToolPinning(new McpPinningProperties(mode, file, trustOnFirstUse), registry, objectMapper,
            messageService);
    }

    private List<String> messages(Level level) {
        return logs.list.stream()
            .filter(event -> event.getLevel() == level)
            .map(ILoggingEvent::getFormattedMessage)
            .toList();
    }

    private Pin pin(List<Pin> pins, String serviceId, String tool) {
        return pins.stream()
            .filter(entry -> serviceId.equals(entry.serviceId()) && tool.equals(entry.tool()))
            .findFirst()
            .orElseThrow(() -> new AssertionError("no pin of " + tool + " in " + pins));
    }

    @Test
    void givenChangedTool_whenApproveCurrentHash_thenPinMatchesAndStatusIsPinned() {
        McpToolPinning pinning = pinning("enforce", null, false);

        PinChange change = pinning.approve(SERVICE_ID, TOOL, hash(TOOL));

        assertEquals(Outcome.APPROVED, change.outcome());
        assertFalse(change.persisted(), "no pin file is configured");
        assertNull(change.oldSha256());
        assertEquals(hash(TOOL), change.newSha256());
        assertEquals(PinStatus.PINNED, pinning.statusOfCall(SERVICE_ID, TOOL));
        assertTrue(pinning.isPinned(SERVICE_ID, TOOL));
        assertEquals(hash(TOOL), change.pin().pinnedSha256());
        assertEquals(hash(TOOL), change.pin().currentSha256());
        assertEquals("pinned", change.pin().status());
    }

    @Test
    void givenChangedTool_whenApproveHashOfAnotherDefinition_thenRefusedAndPinUnchanged() {
        String pins = pinFile("{\"" + SERVICE_ID + "\": {\"" + TOOL + "\": \"" + OTHER_HASH + "\"}}");
        McpToolPinning pinning = pinning("enforce", pins, false);

        PinChange change = pinning.approve(SERVICE_ID, TOOL, OTHER_HASH);

        assertEquals(Outcome.HASH_MISMATCH, change.outcome());
        assertFalse(change.persisted());
        assertEquals(OTHER_HASH, change.oldSha256());
        assertNull(change.newSha256());
        assertNull(change.pin());
        assertEquals(PinStatus.CHANGED, pinning.statusOfCall(SERVICE_ID, TOOL));
        assertEquals("{\"" + SERVICE_ID + "\": {\"" + TOOL + "\": \"" + OTHER_HASH + "\"}}",
            readFile(Path.of(pins)), "the pin file must be unchanged");
    }

    @Test
    void givenChangedTool_whenApproveBlankOrMissingHash_thenRefused() {
        McpToolPinning pinning = pinning("enforce", null, false);

        assertEquals(Outcome.HASH_MISMATCH, pinning.approve(SERVICE_ID, TOOL, null).outcome());
        assertEquals(Outcome.HASH_MISMATCH, pinning.approve(SERVICE_ID, TOOL, "  ").outcome());
        assertEquals(Outcome.HASH_MISMATCH, pinning.approve(SERVICE_ID, TOOL, "not-a-hash").outcome());
        assertEquals(PinStatus.UNPINNED, pinning.statusOfCall(SERVICE_ID, TOOL));
    }

    @Test
    void givenUnknownTool_whenApproveOrRemove_thenNotListed() {
        McpToolPinning pinning = pinning("enforce", null, false);

        assertEquals(Outcome.NOT_LISTED, pinning.approve(SERVICE_ID, "unknown", hash(TOOL)).outcome());
        assertEquals(Outcome.NOT_LISTED, pinning.remove(SERVICE_ID, "unknown").outcome());
        assertEquals(Outcome.NOT_LISTED, pinning.approve("otherservice", TOOL, hash(TOOL)).outcome());
        assertEquals(Outcome.NOT_LISTED, pinning.remove("otherservice", TOOL).outcome());
    }

    @Test
    void givenPinnedTool_whenRemove_thenToolIsUnpinnedAndPinFileRewritten() {
        String pins = pinFile("{\"" + SERVICE_ID + "\": {\"" + TOOL + "\": \"" + hash(TOOL) + "\", \""
            + OTHER_TOOL + "\": \"" + OTHER_HASH + "\"}}");
        McpToolPinning pinning = pinning("enforce", pins, false);
        assertEquals(PinStatus.PINNED, pinning.statusOfCall(SERVICE_ID, TOOL));

        PinChange change = pinning.remove(SERVICE_ID, TOOL);

        assertEquals(Outcome.REMOVED, change.outcome());
        assertTrue(change.persisted());
        assertEquals(hash(TOOL), change.oldSha256());
        assertNull(change.newSha256());
        assertNull(change.pin().pinnedSha256());
        assertEquals(hash(TOOL), change.pin().currentSha256());
        assertEquals("unpinned", change.pin().status());
        assertEquals(PinStatus.UNPINNED, pinning.statusOfCall(SERVICE_ID, TOOL));
        assertEquals("{" + System.lineSeparator()
            + "  \"" + SERVICE_ID + "\" : {" + System.lineSeparator()
            + "    \"" + OTHER_TOOL + "\" : \"" + OTHER_HASH + "\"" + System.lineSeparator()
            + "  }" + System.lineSeparator()
            + "}" + System.lineSeparator(), readFile(Path.of(pins)));
    }

    @Test
    void givenNoPinOfAKnownTool_whenRemove_thenNothingIsWritten() {
        String content = "{\"" + SERVICE_ID + "\": {\"" + TOOL + "\": \"" + hash(TOOL) + "\"}}";
        String pins = pinFile(content);
        McpToolPinning pinning = pinning("enforce", pins, false);

        PinChange change = pinning.remove(SERVICE_ID, OTHER_TOOL);

        assertEquals(Outcome.REMOVED, change.outcome());
        assertFalse(change.persisted());
        assertNull(change.oldSha256());
        assertEquals("unpinned", change.pin().status());
        assertEquals(content, readFile(Path.of(pins)));
    }

    @Test
    void givenPinFile_whenApprove_thenFileIsRewrittenWithExactContent() {
        String pins = pinFile("{\"" + SERVICE_ID + "\": {\"" + OTHER_TOOL + "\": \"" + OTHER_HASH + "\"}}");
        McpToolPinning pinning = pinning("enforce", pins, false);

        PinChange change = pinning.approve(SERVICE_ID, TOOL, hash(TOOL));

        assertEquals(Outcome.APPROVED, change.outcome());
        assertTrue(change.persisted());
        assertEquals("{" + System.lineSeparator()
            + "  \"" + SERVICE_ID + "\" : {" + System.lineSeparator()
            + "    \"" + OTHER_TOOL + "\" : \"" + OTHER_HASH + "\"," + System.lineSeparator()
            + "    \"" + TOOL + "\" : \"" + hash(TOOL) + "\"" + System.lineSeparator()
            + "  }" + System.lineSeparator()
            + "}" + System.lineSeparator(), readFile(Path.of(pins)));
        assertEquals(List.of(), messages(Level.ERROR), "a written pin file logs no error");
        try (var siblings = Files.list(Path.of(pins).getParent())) {
            assertEquals(List.of(),
                siblings.filter(path -> path.getFileName().toString().startsWith(".mcp-pins-")).toList(),
                "no temporary pin file is left behind");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void givenApprovedPinFile_whenReadByANewInstance_thenTheToolIsPinned() {
        String pins = pinFile("{}");
        McpToolPinning pinning = pinning("enforce", pins, false);
        pinning.approve(SERVICE_ID, TOOL, hash(TOOL));

        McpToolPinning restarted = pinning("enforce", pins, false);

        assertEquals(PinStatus.PINNED, restarted.statusOfCall(SERVICE_ID, TOOL));
        assertEquals(hash(TOOL), pin(restarted.list(), SERVICE_ID, TOOL).pinnedSha256());
    }

    @Test
    void givenUnwritablePinFile_whenApprove_thenPinChangedInMemoryAndErrorLogged() throws IOException {
        Path directory = Files.createTempDirectory("mcp-pins-dir");
        Path file = directory.resolve("pins.json");
        Files.writeString(file, "{}");
        McpToolPinning pinning = pinning("enforce", file.toString(), false);
        Files.delete(file);
        Files.delete(directory);

        PinChange change = pinning.approve(SERVICE_ID, TOOL, hash(TOOL));

        assertEquals(Outcome.APPROVED, change.outcome());
        assertFalse(change.persisted());
        assertEquals("pinned", change.pin().status());
        assertEquals(PinStatus.PINNED, pinning.statusOfCall(SERVICE_ID, TOOL));
        List<String> errors = messages(Level.ERROR);
        assertEquals(1, errors.size(), errors.toString());
        assertTrue(errors.get(0).contains(PIN_FILE_ERROR_NUMBER), errors.toString());
        assertTrue(errors.get(0).contains(file.toString()), errors.toString());
        assertTrue(errors.get(0).contains("NoSuchFileException"), errors.toString());
    }

    @Test
    void givenInvalidPinFileAtStartup_whenApprove_thenPinChangedInMemoryAndFileNotOverwritten() {
        String content = "{\"" + SERVICE_ID + "\": {\"" + TOOL + "\": \"not-a-hash\"}}";
        String pins = pinFile(content);
        McpToolPinning pinning = pinning("enforce", pins, false);

        PinChange change = pinning.approve(SERVICE_ID, TOOL, hash(TOOL));

        assertEquals(Outcome.APPROVED, change.outcome());
        assertFalse(change.persisted());
        assertEquals("pinned", change.pin().status());
        assertEquals(content, readFile(Path.of(pins)));
        List<String> errors = messages(Level.ERROR);
        assertEquals(2, errors.size(), errors.toString());
        assertTrue(errors.get(1).contains(PIN_FILE_ERROR_NUMBER), errors.toString());
    }

    @Test
    void givenFirstSightPin_whenApprove_thenPinIsSetExplicitlyAndSurvivesRestart() {
        String pins = pinFile("{}");
        McpToolPinning pinning = pinning("warn", pins, true);
        assertEquals(PinStatus.PINNED, pinning.statusOfCall(SERVICE_ID, TOOL));

        PinChange change = pinning.approve(SERVICE_ID, TOOL, hash(TOOL));

        assertEquals(Outcome.APPROVED, change.outcome());
        assertTrue(change.persisted());
        assertEquals(hash(TOOL), change.oldSha256());
        McpToolPinning restarted = pinning("enforce", pins, false);
        assertEquals(PinStatus.PINNED, restarted.statusOfCall(SERVICE_ID, TOOL));
    }

    @Test
    void givenFirstSightPin_whenRemove_thenPinIsGoneAndToolIsPinnedOnFirstSightAgain() {
        McpToolPinning pinning = pinning("warn", null, true);
        assertEquals(PinStatus.PINNED, pinning.statusOfCall(SERVICE_ID, TOOL));

        PinChange change = pinning.remove(SERVICE_ID, TOOL);

        assertEquals(Outcome.REMOVED, change.outcome());
        assertFalse(change.persisted());
        assertEquals("unpinned", change.pin().status());
        assertEquals("unpinned", pin(pinning.list(), SERVICE_ID, TOOL).status());
        assertEquals(PinStatus.PINNED, pinning.statusOfCall(SERVICE_ID, TOOL));
    }

    @Test
    void givenPinsAndTools_whenList_thenStatusesAndOrderAreReported() {
        String pins = pinFile("{\"" + SERVICE_ID + "\": {\"" + OTHER_TOOL + "\": \"" + OTHER_HASH + "\","
            + " \"gone\": \"" + OTHER_HASH + "\"}}");
        McpToolPinning pinning = pinning("enforce", pins, false);
        pinning.approve(SERVICE_ID, TOOL, hash(TOOL));

        List<Pin> listed = pinning.list();

        assertEquals(3, listed.size(), listed.toString());
        assertEquals(OTHER_TOOL, listed.get(0).tool());
        assertEquals("changed", listed.get(0).status());
        assertEquals(OTHER_HASH, listed.get(0).pinnedSha256());
        assertEquals(hash(OTHER_TOOL), listed.get(0).currentSha256());
        assertEquals("gone", listed.get(1).tool());
        assertEquals("changed", listed.get(1).status());
        assertEquals(OTHER_HASH, listed.get(1).pinnedSha256());
        assertNull(listed.get(1).currentSha256());
        assertEquals(TOOL, listed.get(2).tool());
        assertEquals("pinned", listed.get(2).status());
        assertEquals(hash(TOOL), listed.get(2).pinnedSha256());
        assertEquals(hash(TOOL), listed.get(2).currentSha256());
    }

    @Test
    void givenTrustOnFirstUseOff_whenList_thenToolsWithoutPinAreUnpinnedAndNotPinned() {
        McpToolPinning pinning = pinning("enforce", null, false);

        List<Pin> listed = pinning.list();

        assertEquals(2, listed.size(), listed.toString());
        assertEquals("unpinned", listed.get(0).status());
        assertNull(listed.get(0).pinnedSha256());
        assertNotNull(listed.get(0).currentSha256());
        assertEquals("unpinned", listed.get(1).status());
        assertEquals(PinStatus.UNPINNED, pinning.statusOfCall(SERVICE_ID, TOOL));
    }

    @Test
    void givenPinningOff_whenListApproveOrRemove_thenNothingIsListedOrChanged() {
        String pins = pinFile("{\"" + SERVICE_ID + "\": {\"" + TOOL + "\": \"" + OTHER_HASH + "\"}}");
        McpToolPinning pinning = pinning("off", pins, true);

        assertEquals("off", pinning.mode());
        assertEquals(List.of(), pinning.list());
        assertEquals(Outcome.MODE_OFF, pinning.approve(SERVICE_ID, TOOL, hash(TOOL)).outcome());
        assertEquals(Outcome.MODE_OFF, pinning.remove(SERVICE_ID, TOOL).outcome());
        assertEquals("{\"" + SERVICE_ID + "\": {\"" + TOOL + "\": \"" + OTHER_HASH + "\"}}",
            readFile(Path.of(pins)));
    }

    @Test
    void givenServiceIdInUpperCase_whenApprove_thenPinIsStoredInLowerCase() {
        McpToolPinning pinning = pinning("enforce", null, false);

        PinChange change = pinning.approve(SERVICE_ID.toUpperCase(Locale.ROOT), TOOL, hash(TOOL));

        assertEquals(Outcome.APPROVED, change.outcome());
        assertEquals(SERVICE_ID, change.pin().serviceId());
        assertEquals(PinStatus.PINNED, pinning.statusOfCall(SERVICE_ID, TOOL));
        assertEquals(hash(TOOL), pin(pinning.list(), SERVICE_ID, TOOL).pinnedSha256());
    }

    private static String readFile(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

}
