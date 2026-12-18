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

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.discovery.ReactiveDiscoveryClient;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;
import org.zowe.apiml.mcp.McpServiceMetadata;
import org.zowe.apiml.message.api.ApiMessageView;
import org.zowe.apiml.message.core.Message;
import org.zowe.apiml.message.core.MessageService;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.function.Function;

/**
 * Admin endpoint of the pins of the MCP tool definitions (decision H2 of #5108): lists the tools
 * and pins of this Gateway instance, approves a reviewed definition hash and removes a pin.
 * <p>
 * The endpoint is protected by the SAF profile {@code <resourceNamePrefix>MCP.PINS} (default
 * {@code APIML.MCP.PINS}) in the class {@code apiml.security.authorization.resourceClass}: READ
 * access to list the pins, UPDATE access to approve or remove a pin. A caller without a z/OS
 * user ID (a certificate-only caller) cannot change a pin, so that every change is attributed;
 * such a caller is answered with HTTP 403.
 * <p>
 * Approving pins exactly the given hash, which must equal the definition the Gateway currently
 * knows for the tool (else HTTP 409), so that a definition nobody reviewed cannot be approved.
 * Removing the pin makes the tool unpinned (pinned on first sight again when
 * {@code apiml.mcp.pinning.trustOnFirstUse} is on). Both changes rewrite the pin file atomically
 * when {@code apiml.mcp.pinning.file} is set; the response carries {@code persisted: false} when
 * no file is configured or the file could not be written (the change is then kept in memory of
 * this instance only). With {@code apiml.mcp.pinning.mode=off} the list is empty and every
 * change is answered with HTTP 409. An unknown service or tool is answered with HTTP 404. Every
 * change writes one INFO audit line (user, service, tool, old hash, new hash).
 */
@Slf4j
@RestController
@Tag(name = "MCP")
@RequestMapping(McpPinsController.MCP_PINS_URL)
@PreAuthorize("@mcpPinsAuthorizer.hasAccess('READ', #root)")
public class McpPinsController {

    /**
     * Gateway URL path of the MCP tool definition pins endpoint.
     */
    public static final String MCP_PINS_URL = "/gateway/api/v1/mcp/pins";

    /**
     * Message key of the 404 answer for an unknown tool.
     */
    public static final String TOOL_NOT_FOUND_KEY = "org.zowe.apiml.gateway.mcp.toolNotFound";

    /**
     * Message key of the 409 answer for a definition hash that does not match the current definition.
     */
    public static final String HASH_MISMATCH_KEY = "org.zowe.apiml.gateway.mcp.pinHashMismatch";

    /**
     * Message key of the 409 answer when the pinning is off.
     */
    public static final String PINNING_OFF_KEY = "org.zowe.apiml.gateway.mcp.pinningDisabled";

    /**
     * Message key of the 403 answer for a caller without a z/OS user ID.
     */
    public static final String USER_REQUIRED_KEY = "org.zowe.apiml.gateway.mcp.pinsUserRequired";

    /**
     * Message key of the INFO audit line logged when a pin is approved.
     */
    public static final String PIN_APPROVED_KEY = "org.zowe.apiml.gateway.mcp.pinApproved";

    /**
     * Message key of the INFO audit line logged when a pin is removed.
     */
    public static final String PIN_REMOVED_KEY = "org.zowe.apiml.gateway.mcp.pinRemoved";

    private static final String NO_HASH = "none";

    private final ReactiveDiscoveryClient discoveryClient;
    private final McpToolPinning pinning;
    private final MessageService messageService;
    private final String instanceId;

    public McpPinsController(
        ReactiveDiscoveryClient discoveryClient,
        McpToolPinning pinning,
        MessageService messageService,
        @Value("${eureka.instance.instanceId:${apiml.service.hostname:localhost}:${apiml.service.id:gateway}:${apiml.service.port:0}}") String instanceId
    ) {
        this.discoveryClient = discoveryClient;
        this.pinning = pinning;
        this.messageService = messageService;
        this.instanceId = instanceId;
    }

    @GetMapping
    @ResponseBody
    @Operation(summary = "Lists the MCP tool definition pins of this Gateway instance",
        operationId = "getMcpToolPins",
        description = "Use this endpoint to obtain the MCP tools and tool definition pins known to this Gateway instance. " +
            "Each entry carries the pin ('pinnedSha256'), the definition the Gateway currently knows ('currentSha256') and the status of the pin ('pinned', 'changed' or 'unpinned'). " +
            "Pins are kept per Gateway instance ('instanceId'); an administrator approves a pin on each instance or shares the pin file and restarts the Gateways. " +
            "With 'apiml.mcp.pinning.mode' set to 'off' the mode is 'off' and the list is empty. " +
            "This endpoint is protected by the 'APIML.MCP.PINS' resource in the 'ZOWE' class. At least 'READ' access is required.",
        security = {
            @SecurityRequirement(name = "ClientCert"),
            @SecurityRequirement(name = "CookieAuth"),
            @SecurityRequirement(name = "Bearer")
        }
    )
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200", description = "Successful obtaining of the MCP tool definition pins",
            content = @Content(
                mediaType = MediaType.APPLICATION_JSON_VALUE,
                schema = @Schema(implementation = McpPinsResponse.class)
            )
        )
    })
    public Mono<ResponseEntity<Object>> getPins() {
        return Mono.fromCallable(() -> json(HttpStatus.OK, new McpPinsResponse(
            pinning.mode(),
            instanceId,
            pinning.list().stream().map(McpPinResponse::of).toList()
        )));
    }

    @PostMapping("/{serviceId}/{tool}/approve")
    @ResponseBody
    @PreAuthorize("@mcpPinsAuthorizer.hasAccess('UPDATE', #root)")
    @Operation(summary = "Approves the definition hash of an MCP tool and pins it",
        operationId = "approveMcpToolPin",
        description = "Use this endpoint to pin the definition of an MCP tool to exactly the given hash. " +
            "The hash must equal the definition the Gateway currently knows for the tool ('currentSha256' of this endpoint or 'definitionSha256' of the tools endpoint), else the request is answered with HTTP 409. " +
            "When 'apiml.mcp.pinning.file' is set the pin file is rewritten atomically; the response carries 'persisted: false' when the file could not be written (the pin is then kept in memory of this instance only). " +
            "With 'apiml.mcp.pinning.mode' set to 'off' the request is answered with HTTP 409. An unknown service or tool is answered with HTTP 404. " +
            "This endpoint is protected by the 'APIML.MCP.PINS' resource in the 'ZOWE' class. 'UPDATE' access and a z/OS user ID are required; a certificate-only caller is answered with HTTP 403.",
        security = {
            @SecurityRequirement(name = "ClientCert"),
            @SecurityRequirement(name = "CookieAuth"),
            @SecurityRequirement(name = "Bearer")
        }
    )
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200", description = "The pin was approved",
            content = @Content(
                mediaType = MediaType.APPLICATION_JSON_VALUE,
                schema = @Schema(implementation = McpPinChangeResponse.class)
            )
        ),
        @ApiResponse(responseCode = "403", description = "The caller is not allowed to change the pin", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = ApiMessageView.class)
        )),
        @ApiResponse(responseCode = "404", description = "The service or the tool is unknown", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = ApiMessageView.class)
        )),
        @ApiResponse(responseCode = "409", description = "The hash does not match the current definition, or the pinning is off", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = ApiMessageView.class)
        ))
    })
    public Mono<ResponseEntity<Object>> approve(
        @Parameter(in = ParameterIn.PATH, description = "Service ID of the MCP-enabled service", required = true) @PathVariable String serviceId,
        @Parameter(in = ParameterIn.PATH, description = "Name of the tool", required = true) @PathVariable String tool,
        @RequestBody(required = false) McpPinApproveRequest request
    ) {
        String hash = (request == null) ? null : request.definitionSha256();
        return change(serviceId, userId -> approve(serviceId, tool, userId, hash));
    }

    @DeleteMapping("/{serviceId}/{tool}")
    @ResponseBody
    @PreAuthorize("@mcpPinsAuthorizer.hasAccess('UPDATE', #root)")
    @Operation(summary = "Removes the definition pin of an MCP tool",
        operationId = "removeMcpToolPin",
        description = "Use this endpoint to remove the pin of the definition of an MCP tool: the tool becomes unpinned and, with 'apiml.mcp.pinning.trustOnFirstUse' on, is pinned again when the Gateway lists it for the first time. " +
            "When 'apiml.mcp.pinning.file' is set the pin file is rewritten atomically; the response carries 'persisted: false' when the file could not be written (the pin is then removed in memory of this instance only). " +
            "With 'apiml.mcp.pinning.mode' set to 'off' the request is answered with HTTP 409. An unknown service or tool is answered with HTTP 404. " +
            "This endpoint is protected by the 'APIML.MCP.PINS' resource in the 'ZOWE' class. 'UPDATE' access and a z/OS user ID are required; a certificate-only caller is answered with HTTP 403.",
        security = {
            @SecurityRequirement(name = "ClientCert"),
            @SecurityRequirement(name = "CookieAuth"),
            @SecurityRequirement(name = "Bearer")
        }
    )
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200", description = "The pin was removed",
            content = @Content(
                mediaType = MediaType.APPLICATION_JSON_VALUE,
                schema = @Schema(implementation = McpPinChangeResponse.class)
            )
        ),
        @ApiResponse(responseCode = "403", description = "The caller is not allowed to change the pin", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = ApiMessageView.class)
        )),
        @ApiResponse(responseCode = "404", description = "The service or the tool is unknown", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = ApiMessageView.class)
        )),
        @ApiResponse(responseCode = "409", description = "The pinning is off", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = ApiMessageView.class)
        ))
    })
    public Mono<ResponseEntity<Object>> remove(
        @Parameter(in = ParameterIn.PATH, description = "Service ID of the MCP-enabled service", required = true) @PathVariable String serviceId,
        @Parameter(in = ParameterIn.PATH, description = "Name of the tool", required = true) @PathVariable String tool
    ) {
        return change(serviceId, userId -> remove(serviceId, tool, userId));
    }

    /**
     * Runs a change of a pin: resolves the caller, refuses a caller without a z/OS user ID and
     * every change while the pinning is off, and verifies that the service is a registered
     * MCP-enabled service.
     */
    private Mono<ResponseEntity<Object>> change(String serviceId, Function<String, ResponseEntity<Object>> change) {
        return ReactiveSecurityContextHolder.getContext()
            .map(SecurityContext::getAuthentication)
            .map(authentication -> StringUtils.defaultString(userIdOf(authentication)))
            .defaultIfEmpty("")
            .flatMap(userId -> {
                if (StringUtils.isBlank(userId)) {
                    return Mono.just(json(HttpStatus.FORBIDDEN,
                        messageService.createMessage(USER_REQUIRED_KEY).mapToView()));
                }
                if (!pinning.isActive()) {
                    return Mono.just(pinningOff());
                }
                return mcpService(serviceId).flatMap(found -> found
                    ? Mono.fromCallable(() -> change.apply(userId)).subscribeOn(Schedulers.boundedElastic())
                    : Mono.just(serviceNotFound(serviceId)));
            });
    }

    private Mono<Boolean> mcpService(String serviceId) {
        return discoveryClient.getInstances(serviceId)
            .filter(McpServiceMetadata::isMcpEnabled)
            .hasElements();
    }

    private ResponseEntity<Object> approve(String serviceId, String tool, String userId, String hash) {
        McpToolPinning.PinChange change = pinning.approve(serviceId, tool, hash);
        switch (change.outcome()) {
            case MODE_OFF:
                return pinningOff();
            case NOT_LISTED:
                return toolNotFound(serviceId, tool);
            case HASH_MISMATCH:
                return hashMismatch(serviceId, tool, hash);
            case APPROVED:
                audit(PIN_APPROVED_KEY, auditText(tool), auditText(serviceId), auditText(userId),
                    auditText(change.newSha256()), auditText(change.oldSha256()));
                return json(HttpStatus.OK, McpPinChangeResponse.of(change));
            default:
                throw new IllegalStateException("Unexpected outcome of an approved pin: " + change.outcome());
        }
    }

    private ResponseEntity<Object> remove(String serviceId, String tool, String userId) {
        McpToolPinning.PinChange change = pinning.remove(serviceId, tool);
        switch (change.outcome()) {
            case MODE_OFF:
                return pinningOff();
            case NOT_LISTED:
                return toolNotFound(serviceId, tool);
            case REMOVED:
                audit(PIN_REMOVED_KEY, auditText(tool), auditText(serviceId), auditText(userId),
                    auditText(change.oldSha256()));
                return json(HttpStatus.OK, McpPinChangeResponse.of(change));
            default:
                throw new IllegalStateException("Unexpected outcome of a removed pin: " + change.outcome());
        }
    }

    private void audit(String key, String... arguments) {
        Message message = messageService.createMessage(key, (Object[]) arguments);
        log.info(HtmlUtils.htmlUnescape(message.mapToLogMessage()));
    }

    private ResponseEntity<Object> pinningOff() {
        return json(HttpStatus.CONFLICT,
            messageService.createMessage(PINNING_OFF_KEY, pinning.mode()).mapToView());
    }

    private ResponseEntity<Object> serviceNotFound(String serviceId) {
        return json(HttpStatus.NOT_FOUND,
            messageService.createMessage(McpToolsController.SERVICE_NOT_FOUND_KEY, serviceId).mapToView());
    }

    private ResponseEntity<Object> toolNotFound(String serviceId, String tool) {
        return json(HttpStatus.NOT_FOUND,
            messageService.createMessage(TOOL_NOT_FOUND_KEY, tool, serviceId).mapToView());
    }

    private ResponseEntity<Object> hashMismatch(String serviceId, String tool, String hash) {
        return json(HttpStatus.CONFLICT,
            messageService.createMessage(HASH_MISMATCH_KEY, StringUtils.defaultString(hash), tool, serviceId)
                .mapToView());
    }

    private static ResponseEntity<Object> json(HttpStatus status, Object body) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(body);
    }

    private static String userIdOf(Authentication authentication) {
        if ((authentication == null) || !authentication.isAuthenticated()) {
            return null;
        }
        Object principal = authentication.getPrincipal();
        if (principal == null) {
            return null;
        }
        String userId = principal.toString();
        return StringUtils.isBlank(userId) ? null : userId;
    }

    private static String auditText(String value) {
        return StringUtils.defaultIfBlank(value, NO_HASH).replace('\r', '_').replace('\n', '_');
    }

}
