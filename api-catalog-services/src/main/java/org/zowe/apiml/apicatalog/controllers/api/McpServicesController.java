/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.controllers.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.zowe.apiml.apicatalog.mcp.McpToolsService;
import reactor.core.publisher.Mono;

/**
 * Main API for handling MCP tool requests from the API Catalog UI, routed through the Gateway.
 */
@Slf4j
@Tag(name = "API Catalog")
@RequiredArgsConstructor
public class McpServicesController {

    private final McpToolsService mcpToolsService;

    /**
     * Get the MCP tools of a service
     *
     * @param serviceId ID of the service
     * @param headers   headers of the request (credentials are forwarded to the Gateway when discovery is off)
     * @return the MCP tools of the service and their source
     */
    @GetMapping(value = "/services/{serviceId}/tools", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Returns the MCP tools of a service",
        description = "Returns the MCP tools of an MCP-enabled service. When the API Catalog discovers tools itself, "
            + "the tools are discovered and cached with a technical user; otherwise the Gateway MCP tools registry is proxied. "
            + "Unknown and non-MCP services are answered with 404.",
        security = {
            @SecurityRequirement(name = "BasicAuthorization"), @SecurityRequirement(name = "CookieAuth")
        }
    )
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200", description = "OK"),
        @ApiResponse(responseCode = "401", description = "Unauthorized"),
        @ApiResponse(responseCode = "403", description = "Forbidden"),
        @ApiResponse(responseCode = "404", description = "Service not found or not MCP-enabled"),
        @ApiResponse(responseCode = "502", description = "MCP tools could not be retrieved")
    })
    public Mono<ResponseEntity<Object>> getServiceTools(
        @PathVariable(value = "serviceId") String serviceId,
        @RequestHeader HttpHeaders headers
    ) {
        return mcpToolsService.getServiceTools(serviceId, headers);
    }

}

@RestController
@RequestMapping("/apicatalog/api/v1/mcp")
@ConditionalOnBean(name = "modulithConfig")
class McpServicesControllerModulith extends McpServicesController {

    public McpServicesControllerModulith(McpToolsService mcpToolsService) {
        super(mcpToolsService);
    }

}

@RestController
@RequestMapping("/apicatalog/mcp")
@ConditionalOnMissingBean(name = "modulithConfig")
class McpServicesControllerMicroservice extends McpServicesController {

    public McpServicesControllerMicroservice(McpToolsService mcpToolsService) {
        super(mcpToolsService);
    }

}
