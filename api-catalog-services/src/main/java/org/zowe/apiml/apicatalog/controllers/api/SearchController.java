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
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.RestController;
import org.zowe.apiml.apicatalog.search.CatalogSearchService;
import org.zowe.apiml.apicatalog.search.SearchResult;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Searching the catalog from the API Catalog UI.
 * <p>
 * The browser holds what every service registered, and can search that for itself. What it does not hold is the API
 * document of each service, which is where the paths and the operations are - and those are what someone looking
 * for an API knows. Answering that here means reading the documents the Catalog retrieves anyway, rather than
 * sending a browser to fetch one from every service in the installation.
 */
@Slf4j
@Tag(name = "API Catalog")
@RequiredArgsConstructor
public class SearchController {

    private final CatalogSearchService catalogSearchService;

    @GetMapping(value = "/search", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Searches the services and the endpoints they offer",
        description = "Returns the services whose registration or API documentation answers to every word of the " +
            "query, each with the operations that answered, if any.",
        security = {
            @SecurityRequirement(name = "BasicAuthorization"), @SecurityRequirement(name = "CookieAuth")
        })
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200", description = "OK"),
        @ApiResponse(responseCode = "401", description = "Unauthorized"),
        @ApiResponse(responseCode = "403", description = "Forbidden")
    })
    @ResponseBody
    public Mono<ResponseEntity<List<SearchResult>>> search(
        @Parameter(name = "query", description = "What to look for, in the services and in their API documentation",
            example = "certificate")
        @RequestParam(value = "query", required = false) String query) {
        return catalogSearchService.search(query).map(ResponseEntity::ok);
    }

}

@RestController
@RequestMapping("/apicatalog/api/v1/")
@ConditionalOnBean(name = "modulithConfig")
class SearchControllerModulith extends SearchController {

    public SearchControllerModulith(CatalogSearchService catalogSearchService) {
        super(catalogSearchService);
    }

}

@RestController
@RequestMapping("/apicatalog/")
@ConditionalOnMissingBean(name = "modulithConfig")
class SearchControllerMicroservice extends SearchController {

    public SearchControllerMicroservice(CatalogSearchService catalogSearchService) {
        super(catalogSearchService);
    }

}
