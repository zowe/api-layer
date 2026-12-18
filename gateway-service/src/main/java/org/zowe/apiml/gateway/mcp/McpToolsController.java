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

import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.ReactiveDiscoveryClient;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.mcp.McpServiceMetadata;
import org.zowe.apiml.message.api.ApiMessageView;
import org.zowe.apiml.message.core.MessageService;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Returns the MCP tools the Gateway recorded from the {@code tools/list} responses of an
 * MCP-enabled service.
 * <p>
 * The endpoint is protected like {@code ServicesInfoController} (client certificate with
 * {@code TRUSTED_CERTIFICATE} or SAF {@code APIML.SERVICES} READ). Unknown and non-MCP services
 * are answered with 404 and an {@link ApiMessageView}. When
 * {@code apiml.mcp.authorization.enabled} is on, the tools are filtered with the same
 * {@link McpAuthorizer} and SAF profile as MCP requests; a certificate caller without a user id
 * receives the unfiltered list and every SAF failure omits the tool (fail closed). When
 * {@code apiml.mcp.policy.enabled} is on, a tool the embedded policy engine hides from a tool
 * list (decision G6 of #5108) is omitted as well, for every caller.
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@Tag(name = "MCP")
@RequestMapping(McpToolsController.MCP_SERVICES_URL)
@PreAuthorize("hasAuthority('TRUSTED_CERTIFICATE') or @safMethodSecurityExpressionRoot.hasSafServiceResourceAccess('SERVICES', 'READ',#root)")
public class McpToolsController {

    /**
     * Gateway URL path of the MCP services tools endpoint.
     */
    public static final String MCP_SERVICES_URL = "/gateway/api/v1/mcp/services";

    /**
     * Source of the tools returned by the endpoint.
     */
    public static final String SOURCE_GATEWAY_REGISTRY = "gateway-registry";

    /**
     * Message key of the 404 answer for unknown and non-MCP services.
     */
    public static final String SERVICE_NOT_FOUND_KEY = "org.zowe.apiml.gateway.mcp.serviceNotFound";

    private final ReactiveDiscoveryClient discoveryClient;
    private final McpToolRegistry toolRegistry;
    private final ObjectMapper objectMapper;
    private final McpAuthorizer authorizer;
    private final McpAuthorizationProperties authorizationProperties;
    private final McpToolPinning pinning;
    private final McpPolicyEnforcement policy;
    private final MessageService messageService;

    private static final String TRUSTED_CERTIFICATE_AUTHORITY = "TRUSTED_CERTIFICATE";

    @GetMapping("/{serviceId}/tools")
    @ResponseBody
    @Operation(summary = "Returns the MCP tools known to the Gateway for the requested service",
        operationId = "getMcpServiceTools",
        description = "Use this endpoint to obtain the tools the Gateway recorded from the successful tools/list responses of an MCP-enabled service. " +
            "When 'apiml.mcp.authorization.enabled' is on, tools the caller is not allowed to access are omitted. " +
            "When 'apiml.mcp.policy.enabled' is on, tools the embedded policy engine denies without an argument condition are omitted. " +
            "Each tool carries the SHA-256 of its definition ('definitionSha256') and the pin status of that definition ('pinStatus': 'pinned', 'changed', 'unpinned', or 'off' when 'apiml.mcp.pinning.mode' is off). " +
            "This endpoint is protected by the 'APIML.SERVICES' resource in the 'ZOWE' class. At least 'READ' access is required.",
        security = {
            @SecurityRequirement(name = "ClientCert"),
            @SecurityRequirement(name = "CookieAuth"),
            @SecurityRequirement(name = "Bearer")
        }
    )
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200", description = "Successful obtaining of the MCP tools",
            content = @Content(
                mediaType = MediaType.APPLICATION_JSON_VALUE,
                schema = @Schema(implementation = McpServiceToolsResponse.class)
            )
        ),
        @ApiResponse(responseCode = "404", description = "The service is unknown or not MCP-enabled", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = ApiMessageView.class)
        ))
    })
    public Mono<ResponseEntity<Object>> getTools(
        @Parameter(in = ParameterIn.PATH, description = "Service ID of the MCP-enabled service", required = true) @PathVariable String serviceId,
        ServerWebExchange exchange
    ) {
        String agentId = McpAgentIdentity.recorded(exchange);
        return discoveryClient.getInstances(serviceId)
            .filter(McpServiceMetadata::isMcpEnabled)
            .next()
            .flatMap(instance -> toolsResponse(instance, serviceId, agentId))
            .switchIfEmpty(Mono.defer(() -> Mono.just(notFound(serviceId))));
    }

    private Mono<ResponseEntity<Object>> toolsResponse(ServiceInstance instance, String serviceId, String agentId) {
        String mcpPath = McpServiceMetadata.getMcpPath(instance);
        return ReactiveSecurityContextHolder.getContext()
            .map(SecurityContext::getAuthentication)
            .map(Caller::of)
            .defaultIfEmpty(Caller.ANONYMOUS)
            .flatMap(caller -> Mono.fromCallable(() -> buildResponse(serviceId, mcpPath, caller, agentId))
                .subscribeOn(Schedulers.boundedElastic()));
    }

    private ResponseEntity<Object> buildResponse(String serviceId, String mcpPath, Caller caller, String agentId) {
        Map<String, McpTool> tools = toolRegistry.getTools(serviceId);
        boolean filter = authorizationProperties.isEnabled();
        boolean unfiltered = !filter || caller.certificateCaller();
        List<McpToolResponse> views = new ArrayList<>(tools.size());
        for (McpTool tool : tools.values()) {
            if ((unfiltered || isAllowed(serviceId, tool.name(), caller.userId()))
                && !isHiddenByPolicy(serviceId, tool.name(), caller.userId(), agentId)) {
                views.add(McpToolResponse.of(tool, objectMapper, pinning.statusLabel(serviceId, tool)));
            }
        }
        McpServiceToolsResponse body = new McpServiceToolsResponse(
            serviceId, mcpPath, SOURCE_GATEWAY_REGISTRY, List.copyOf(views));
        return ResponseEntity.status(HttpStatus.OK)
            .contentType(MediaType.APPLICATION_JSON)
            .body((Object) body);
    }

    private boolean isAllowed(String serviceId, String toolName, String userId) {
        try {
            return authorizer.isAllowed(serviceId, McpSafProfile.Kind.TOOL, toolName, userId);
        } catch (RuntimeException e) {
            log.debug("SAF authorization of MCP tool '{}' of service '{}' failed closed: {}",
                toolName, serviceId, e.getClass().getName());
            return false;
        }
    }

    private boolean isHiddenByPolicy(String serviceId, String toolName, String userId, String agentId) {
        return policy.isEnabled() && policy.isHidden(serviceId, toolName, userId, agentId);
    }

    private ResponseEntity<Object> notFound(String serviceId) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
            .contentType(MediaType.APPLICATION_JSON)
            .body(messageService.createMessage(SERVICE_NOT_FOUND_KEY, serviceId).mapToView());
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

    private static boolean isCertificateCaller(Authentication authentication) {
        return (authentication != null) && authentication.getAuthorities().stream()
            .anyMatch(authority -> TRUSTED_CERTIFICATE_AUTHORITY.equals(authority.getAuthority()));
    }

    /**
     * Authenticated caller of a request: its user id and whether it was authenticated by a trusted
     * client certificate without a user id.
     */
    private record Caller(String userId, boolean certificateCaller) {

        private static final Caller ANONYMOUS = new Caller(null, false);

        private static Caller of(Authentication authentication) {
            String userId = userIdOf(authentication);
            boolean certificateCaller = (userId == null) && isCertificateCaller(authentication);
            return new Caller(userId, certificateCaller);
        }

    }

}
