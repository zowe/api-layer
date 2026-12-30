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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;
import org.zowe.apiml.message.core.MessageService;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Pinning of the definitions of the MCP tools (decision G2 of #5108): one shared component used
 * by the route filters of the MCP-enabled services (the {@code tools/list} response and the
 * {@code tools/call} request) and by the tools endpoint of the Gateway.
 * <p>
 * A pin is the SHA-256 hex digest of the canonical JSON of the tool definition
 * (see {@link McpTool#definitionHash()}). The pins come from the optional pin file
 * ({@code apiml.mcp.pinning.file}, a JSON object {@code {"<serviceId>": {"<tool>": "<sha256>"}}}
 * read at startup) and, for tools without a file pin, from the first sight of the tool on this
 * Gateway instance when {@code apiml.mcp.pinning.trustOnFirstUse} is true. A pin file the Gateway
 * cannot read or validate is logged as an error and makes every tool unpinned (fail closed).
 * <p>
 * The status of a tool is {@link PinStatus#PINNED} when its definition matches its pin,
 * {@link PinStatus#CHANGED} when the definition differs from its pin, {@link PinStatus#UNPINNED}
 * when the tool has no pin and trust on first use is off, and {@link PinStatus#NEVER_LISTED} when
 * the Gateway never saw the tool in a {@code tools/list} response (a call of such a tool fails
 * closed). Every changed or unpinned evaluation logs one warning per service, tool and new hash;
 * no tool argument, result or credential is ever logged.
 * <p>
 * The pins admin endpoint (decision H2 of #5108) lists the tools and pins of this instance
 * ({@link #list()}), pins a reviewed definition hash ({@link #approve(String, String, String)})
 * and removes a pin ({@link #remove(String, String)}); both changes rewrite the pin file
 * atomically when one is configured.
 */
@Slf4j
@Component
public class McpToolPinning {

    /**
     * Message key of the error logged when the pin file cannot be read or is not valid.
     */
    public static final String PIN_FILE_INVALID_KEY = "org.zowe.apiml.gateway.mcp.pinFileInvalid";

    /**
     * Message key of the warning logged for a changed or unpinned tool definition.
     */
    public static final String PIN_MISMATCH_KEY = "org.zowe.apiml.gateway.mcp.pinMismatch";

    /**
     * Message key of the error logged when the pin file cannot be written.
     */
    public static final String PIN_FILE_WRITE_FAILED_KEY = "org.zowe.apiml.gateway.mcp.pinFileWriteFailed";

    /**
     * Pin status reported for a tool when the pinning is off ({@value McpPinningProperties#MODE_OFF}).
     */
    public static final String STATUS_OFF = "off";

    private static final Pattern SHA256_HEX = Pattern.compile("[0-9a-fA-F]{64}");

    private final McpPinningProperties properties;
    private final McpToolRegistry registry;
    private final ObjectMapper objectMapper;
    private final MessageService messageService;

    /**
     * Pins set explicitly: read from the pin file and changed by the pins admin endpoint
     * (decision H2 of #5108); lower-case service id to tool name to lower-case SHA-256 hex. This
     * is the content the pin file is rewritten with.
     */
    private final Map<String, Map<String, String>> pins;

    /**
     * {@code true} when the pin file is absent or was read and validated.
     */
    private final boolean pinsUsable;

    /**
     * Pins recorded on the first sight of a tool: lower-case service id to tool name to SHA-256 hex.
     */
    private final Map<String, Map<String, String>> firstSightPins = new HashMap<>();

    /**
     * Service, tool and new hash already reported, so that a mismatch is warned about once.
     */
    private final Set<String> warned = new HashSet<>();

    public McpToolPinning(
        McpPinningProperties properties,
        McpToolRegistry registry,
        ObjectMapper objectMapper,
        MessageService messageService
    ) {
        this.properties = properties;
        this.registry = registry;
        this.objectMapper = objectMapper;
        this.messageService = messageService;

        Map<String, Map<String, String>> loaded = new HashMap<>();
        boolean usable = true;
        String file = properties.getFile();
        if (file != null) {
            try {
                loaded = load(file, objectMapper);
            } catch (IOException | RuntimeException e) {
                usable = false;
                loaded = Map.of();
                log.error(messageService.createMessage(PIN_FILE_INVALID_KEY, auditText(file),
                    auditText(reasonOf(e))).mapToLogMessage());
            }
        }
        this.pins = new HashMap<>(loaded);
        this.pinsUsable = usable;
    }

    private static Map<String, Map<String, String>> load(String file, ObjectMapper objectMapper)
        throws IOException {
        JsonNode root = objectMapper.readTree(Files.readAllBytes(Path.of(file)));
        if ((root == null) || !root.isObject()) {
            throw new InvalidPinFileException("the content is not a JSON object of services");
        }
        Map<String, Map<String, String>> pins = new HashMap<>();
        Iterator<Map.Entry<String, JsonNode>> services = root.fields();
        while (services.hasNext()) {
            Map.Entry<String, JsonNode> service = services.next();
            if (StringUtils.isBlank(service.getKey()) || !service.getValue().isObject()) {
                throw new InvalidPinFileException("the pins of service '" + service.getKey()
                    + "' are not a JSON object of tools");
            }
            Map<String, String> tools = new HashMap<>();
            Iterator<Map.Entry<String, JsonNode>> entries = service.getValue().fields();
            while (entries.hasNext()) {
                Map.Entry<String, JsonNode> tool = entries.next();
                if (StringUtils.isBlank(tool.getKey()) || !tool.getValue().isTextual()
                    || !SHA256_HEX.matcher(tool.getValue().asText()).matches()) {
                    throw new InvalidPinFileException("the pin of tool '" + tool.getKey()
                        + "' of service '" + service.getKey() + "' is not a SHA-256 hex digest");
                }
                tools.put(tool.getKey(), tool.getValue().asText().toLowerCase(Locale.ROOT));
            }
            pins.put(service.getKey().toLowerCase(Locale.ROOT), tools);
        }
        return pins;
    }

    /**
     * @return {@code true} when the Gateway pins the definitions of the MCP tools
     */
    public boolean isActive() {
        return properties.isActive();
    }

    /**
     * @return {@code true} when the Gateway hides changed or unpinned tools and denies their calls
     */
    public boolean isEnforce() {
        return properties.isEnforce();
    }

    /**
     * @return mode of the pinning: {@value McpPinningProperties#MODE_OFF},
     *     {@value McpPinningProperties#MODE_WARN} or {@value McpPinningProperties#MODE_ENFORCE}
     */
    public String mode() {
        return properties.getMode();
    }

    /**
     * Evaluates the pin status of every tool a {@code tools/list} response listed, recording the
     * tools without a pin on first sight and warning about every changed or unpinned tool. Does
     * nothing when the pinning is off.
     *
     * @param serviceId ID of the MCP-enabled service
     * @param tools     tools of the service as recorded from the response, keyed by tool name
     */
    public synchronized void evaluate(String serviceId, Map<String, McpTool> tools) {
        if (!properties.isActive() || StringUtils.isBlank(serviceId) || (tools == null)) {
            return;
        }
        for (McpTool tool : tools.values()) {
            statusOf(serviceId, tool);
        }
    }

    /**
     * Evaluates the pin status of the tool a {@code tools/call} request targets.
     *
     * @param serviceId ID of the MCP-enabled service
     * @param toolName  name of the called tool
     * @return status of the tool, {@link PinStatus#NEVER_LISTED} when the Gateway never saw the
     *     tool in a {@code tools/list} response (fail closed)
     */
    public synchronized PinStatus statusOfCall(String serviceId, String toolName) {
        if (!properties.isActive()) {
            return PinStatus.UNPINNED;
        }
        McpTool tool = (StringUtils.isBlank(toolName)) ? null : registry.getTools(serviceId).get(toolName);
        if (tool == null) {
            return PinStatus.NEVER_LISTED;
        }
        return statusOf(serviceId, tool);
    }

    /**
     * Evaluates the pin status of a tool the Gateway knows from a {@code tools/list} response. A
     * tool without a pin is pinned to its current definition hash on first sight when
     * {@code apiml.mcp.pinning.trustOnFirstUse} is true; a tool without a pin stays unpinned when
     * it is false, when the pin file is invalid or when the pinning is off.
     *
     * @param serviceId ID of the MCP-enabled service the tool belongs to
     * @param tool      tool as recorded from the {@code tools/list} response
     * @return status of the tool
     */
    public synchronized PinStatus statusOf(String serviceId, McpTool tool) {
        if (!properties.isActive() || StringUtils.isBlank(serviceId) || (tool == null)
            || StringUtils.isBlank(tool.name()) || StringUtils.isBlank(tool.definitionHash())) {
            return PinStatus.UNPINNED;
        }
        String service = serviceId.toLowerCase(Locale.ROOT);
        String pin = pinnedHash(service, tool.name());
        PinStatus status;
        if (pin != null) {
            status = pin.equalsIgnoreCase(tool.definitionHash()) ? PinStatus.PINNED : PinStatus.CHANGED;
        } else if (pinsUsable && properties.isTrustOnFirstUse()) {
            firstSightPins.computeIfAbsent(service, key -> new HashMap<>())
                .put(tool.name(), tool.definitionHash());
            status = PinStatus.PINNED;
        } else {
            status = PinStatus.UNPINNED;
        }
        if (status != PinStatus.PINNED) {
            warnOnce(service, tool.name(), tool.definitionHash(), status);
        }
        return status;
    }

    /**
     * @param serviceId ID of the MCP-enabled service
     * @param toolName  name of the called tool
     * @return {@code true} when the tool is listed, pinned and its definition matches its pin
     */
    public synchronized boolean isPinned(String serviceId, String toolName) {
        return statusOfCall(serviceId, toolName) == PinStatus.PINNED;
    }

    /**
     * @param serviceId ID of the MCP-enabled service
     * @param tool      tool as recorded from the {@code tools/list} response
     * @return label of the pin status reported by the tools endpoint: {@value #STATUS_OFF} when the
     *     pinning is off, otherwise the label of the status of the tool
     */
    public String statusLabel(String serviceId, McpTool tool) {
        return properties.isActive() ? statusOf(serviceId, tool).label() : STATUS_OFF;
    }

    /**
     * Lists every tool and pin known to this Gateway instance (decision H2 of #5108). The list has
     * one entry for every tool of the registry, for every pin of the pin file and for every pin
     * recorded on first sight, ordered by service ID and tool name. Listing never records a pin
     * on first sight: a tool without a pin is reported as {@link PinStatus#UNPINNED}. A pin of a
     * tool the Gateway never saw in a {@code tools/list} response cannot be verified against a
     * current definition and is reported as {@link PinStatus#CHANGED} with a {@code null} current
     * hash. With the pinning off the list is empty.
     *
     * @return snapshot of the tools and pins of this instance
     */
    public synchronized List<Pin> list() {
        if (!properties.isActive()) {
            return List.of();
        }
        Map<String, Pin> entries = new TreeMap<>();
        for (Map<String, Map<String, String>> source : List.of(pins, firstSightPins)) {
            for (Map.Entry<String, Map<String, String>> service : source.entrySet()) {
                for (String tool : service.getValue().keySet()) {
                    addEntry(entries, service.getKey(), tool);
                }
            }
        }
        for (Map.Entry<String, Map<String, McpTool>> service : registry.getServices().entrySet()) {
            for (String tool : service.getValue().keySet()) {
                addEntry(entries, service.getKey(), tool);
            }
        }
        return List.copyOf(entries.values());
    }

    private void addEntry(Map<String, Pin> entries, String service, String tool) {
        entries.putIfAbsent(service + '\n' + tool, pinOf(service, tool));
    }

    private Pin pinOf(String service, String tool) {
        McpTool current = registry.getTools(service).get(tool);
        String currentHash = (current == null) ? null : current.definitionHash();
        String pin = pinnedHash(service, tool);
        PinStatus status;
        if (pin == null) {
            status = PinStatus.UNPINNED;
        } else {
            status = pin.equalsIgnoreCase(currentHash) ? PinStatus.PINNED : PinStatus.CHANGED;
        }
        return new Pin(service, tool, pin, currentHash, status.label());
    }

    /**
     * Pins the definition of a tool to exactly the given hash (decision H2 of #5108). The hash
     * must equal the definition the Gateway currently knows for the tool, so that a definition
     * nobody reviewed cannot be approved. The approved pin replaces the pin of the tool (a pin
     * recorded on first sight included) and is written to the pin file when one is configured; a
     * pin file that cannot be written leaves the pin changed in memory only
     * ({@link PinChange#persisted()} is false).
     *
     * @param serviceId    ID of the MCP-enabled service
     * @param toolName     name of the tool
     * @param expectedHash SHA-256 hex of the definition to pin
     * @return outcome of the change: {@link Outcome#NOT_LISTED} when the Gateway never saw the
     *     tool in a {@code tools/list} response, {@link Outcome#HASH_MISMATCH} when the hash does
     *     not equal the current definition, {@link Outcome#MODE_OFF} when the pinning is off
     */
    public synchronized PinChange approve(String serviceId, String toolName, String expectedHash) {
        if (!properties.isActive()) {
            return new PinChange(PinChange.Outcome.MODE_OFF, false, null, null, null);
        }
        McpTool current = currentTool(serviceId, toolName);
        if (current == null) {
            return new PinChange(PinChange.Outcome.NOT_LISTED, false, null, null, null);
        }
        String service = serviceId.toLowerCase(Locale.ROOT);
        String oldHash = pinnedHash(service, toolName);
        String newHash = StringUtils.trimToNull(expectedHash);
        if ((newHash == null) || !newHash.equalsIgnoreCase(current.definitionHash())) {
            return new PinChange(PinChange.Outcome.HASH_MISMATCH, false, oldHash, null, null);
        }
        newHash = newHash.toLowerCase(Locale.ROOT);
        pins.computeIfAbsent(service, key -> new HashMap<>()).put(toolName, newHash);
        removeFirstSight(service, toolName);
        boolean persisted = persistPins();
        return new PinChange(PinChange.Outcome.APPROVED, persisted, oldHash, newHash, pinOf(service, toolName));
    }

    /**
     * Removes the pin of a tool (decision H2 of #5108): the tool is unpinned and pinned on first
     * sight again when {@code apiml.mcp.pinning.trustOnFirstUse} is on. The pin file is rewritten
     * when a pin was removed and one is configured. A tool without a pin is not an error: the
     * change reports {@link Outcome#REMOVED} with a {@code null} old hash and nothing is written.
     *
     * @param serviceId ID of the MCP-enabled service
     * @param toolName  name of the tool
     * @return outcome of the change: {@link Outcome#NOT_LISTED} when the Gateway knows neither a
     *     tool of that name nor a pin of it, {@link Outcome#MODE_OFF} when the pinning is off
     */
    public synchronized PinChange remove(String serviceId, String toolName) {
        if (!properties.isActive()) {
            return new PinChange(PinChange.Outcome.MODE_OFF, false, null, null, null);
        }
        String service = StringUtils.defaultString(serviceId).toLowerCase(Locale.ROOT);
        String oldHash = pinnedHash(service, toolName);
        if ((oldHash == null) && (currentTool(serviceId, toolName) == null)) {
            return new PinChange(PinChange.Outcome.NOT_LISTED, false, null, null, null);
        }
        boolean removed = false;
        Map<String, String> servicePins = pins.get(service);
        if ((servicePins != null) && (servicePins.remove(toolName) != null)) {
            removed = true;
            if (servicePins.isEmpty()) {
                pins.remove(service);
            }
        }
        if (removeFirstSight(service, toolName)) {
            removed = true;
        }
        boolean persisted = removed && persistPins();
        return new PinChange(PinChange.Outcome.REMOVED, persisted, oldHash, null, pinOf(service, toolName));
    }

    private McpTool currentTool(String serviceId, String toolName) {
        return StringUtils.isBlank(toolName) ? null : registry.getTools(serviceId).get(toolName);
    }

    private boolean removeFirstSight(String service, String toolName) {
        Map<String, String> firstSight = firstSightPins.get(service);
        if (firstSight == null) {
            return false;
        }
        boolean removed = firstSight.remove(toolName) != null;
        if (firstSight.isEmpty()) {
            firstSightPins.remove(service);
        }
        return removed;
    }

    /**
     * Writes the pins of this instance to the pin file when one is configured: the content is
     * written to a temporary file in the directory of the pin file and renamed over it, so a
     * failure never leaves a partial pin file. The file holds the pins set explicitly (read from
     * the file and changed through the pins endpoint); pins recorded on first sight stay in memory
     * of this instance.
     *
     * @return {@code true} only when the pin file was written; {@code false} when no file is
     *     configured, the file could not be read at startup or the write failed (the pins are
     *     changed in memory either way)
     */
    private boolean persistPins() {
        String file = properties.getFile();
        if (file == null) {
            return false;
        }
        if (!pinsUsable) {
            logWriteFailed(file, "the pin file could not be read at startup and is not overwritten");
            return false;
        }
        Path target = Path.of(file).toAbsolutePath();
        Path temporary = null;
        try {
            temporary = Files.createTempFile(target.getParent(), ".mcp-pins-", ".tmp");
            Files.writeString(temporary, formatPins(), StandardCharsets.UTF_8);
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            temporary = null;
            return true;
        } catch (IOException | RuntimeException e) {
            logWriteFailed(file, reasonOf(e));
            return false;
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException e) {
                    log.debug("Temporary MCP pin file '{}' could not be removed", temporary);
                }
            }
        }
    }

    private void logWriteFailed(String file, String reason) {
        log.error(messageService.createMessage(PIN_FILE_WRITE_FAILED_KEY, auditText(file),
            auditText(reason)).mapToLogMessage());
    }

    private String formatPins() throws JsonProcessingException {
        Map<String, Map<String, String>> sorted = new TreeMap<>();
        for (Map.Entry<String, Map<String, String>> service : pins.entrySet()) {
            if (!service.getValue().isEmpty()) {
                sorted.put(service.getKey(), new TreeMap<>(service.getValue()));
            }
        }
        return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(sorted) + "\n";
    }

    private String pinnedHash(String service, String tool) {
        Map<String, String> servicePins = pins.get(service);
        if ((servicePins != null) && servicePins.containsKey(tool)) {
            return servicePins.get(tool);
        }
        Map<String, String> firstSight = firstSightPins.get(service);
        return (firstSight == null) ? null : firstSight.get(tool);
    }

    private void warnOnce(String service, String tool, String hash, PinStatus status) {
        if (!warned.add(service + '\n' + tool + '\n' + hash)) {
            return;
        }
        log.warn(messageService.createMessage(PIN_MISMATCH_KEY, auditText(tool), auditText(service),
            auditText(status.reason()), auditText(hash)).mapToLogMessage());
    }

    private static String reasonOf(Exception e) {
        String message = e.getMessage();
        return e.getClass().getSimpleName() + ((message == null) ? "" : ": " + message);
    }

    private static String auditText(String value) {
        return StringUtils.defaultString(value).replace('\r', '_').replace('\n', '_');
    }

    /**
     * Status of the definition of an MCP tool against its pin.
     */
    public enum PinStatus {

        /**
         * The definition of the tool matches its pin.
         */
        PINNED("pinned", null),

        /**
         * The definition of the tool differs from its pin.
         */
        CHANGED("changed", "tool definition changed since it was pinned"),

        /**
         * The tool has no pin and is not pinned on first sight.
         */
        UNPINNED("unpinned", "tool definition is not pinned"),

        /**
         * The Gateway never saw the tool in a {@code tools/list} response, so its definition cannot
         * be pinned: a call fails closed.
         */
        NEVER_LISTED("never_listed", "list tools first");

        private final String label;
        private final String reason;

        PinStatus(String label, String reason) {
            this.label = label;
            this.reason = reason;
        }

        /**
         * @return label of the status in the OTel attributes and the tools endpoint
         */
        public String label() {
            return label;
        }

        /**
         * @return message of the denial and the audit line of the status, {@code null} for
         *     {@link #PINNED}
         */
        public String reason() {
            return reason;
        }

    }

    /**
     * One tool or pin of this Gateway instance as reported by the pins admin endpoint (decision
     * H2 of #5108).
     *
     * @param serviceId     ID of the MCP-enabled service in lower case
     * @param tool          name of the tool
     * @param pinnedSha256  SHA-256 hex of the pinned definition, {@code null} when the tool has no pin
     * @param currentSha256 SHA-256 hex of the definition the Gateway currently knows, {@code null}
     *                      when the Gateway never saw the tool in a {@code tools/list} response
     * @param status        label of the pin status: {@code pinned}, {@code changed} or {@code unpinned}
     */
    public record Pin(String serviceId, String tool, String pinnedSha256, String currentSha256, String status) {
    }

    /**
     * Outcome of a change of a pin through the pins admin endpoint (decision H2 of #5108).
     *
     * @param outcome   what happened to the pin
     * @param persisted {@code true} only when the pin file was written
     * @param oldSha256 the pin before the change, {@code null} when the tool had no pin
     * @param newSha256 the approved pin, {@code null} for a removal
     * @param pin       the pin of the tool after the change, {@code null} when the change did not happen
     */
    public record PinChange(Outcome outcome, boolean persisted, String oldSha256, String newSha256, Pin pin) {

        /**
         * Outcome of a change of a pin.
         */
        public enum Outcome {

            /**
             * The definition hash was approved and pinned.
             */
            APPROVED,

            /**
             * The pin was removed (or the tool had no pin).
             */
            REMOVED,

            /**
             * The approved hash does not equal the definition the Gateway currently knows.
             */
            HASH_MISMATCH,

            /**
             * The Gateway knows neither a tool of that name nor a pin of it.
             */
            NOT_LISTED,

            /**
             * The pinning is off, so no pin can be changed.
             */
            MODE_OFF

        }

    }

    /**
     * The content of the pin file is not the JSON object of services and tools the Gateway needs.
     */
    static class InvalidPinFileException extends RuntimeException {

        InvalidPinFileException(String message) {
            super(message);
        }

    }

}
