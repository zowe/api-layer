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
import org.openapitools.openapidiff.core.OpenApiCompare;
import org.openapitools.openapidiff.core.model.ChangedOpenApi;
import org.openapitools.openapidiff.core.output.HtmlRender;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.zowe.apiml.apicatalog.exceptions.ApiDiffNotAvailableException;
import org.zowe.apiml.apicatalog.exceptions.ApiDocNotFoundException;
import org.zowe.apiml.apicatalog.exceptions.ApiVersionNotFoundException;
import org.zowe.apiml.apicatalog.exceptions.ServiceNotFoundException;
import org.zowe.apiml.apicatalog.swagger.ApiDocErrorService;
import org.zowe.apiml.apicatalog.swagger.ApiDocService;
import reactor.core.publisher.Mono;

import java.io.ByteArrayOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.apache.hc.core5.http.HttpStatus.SC_OK;

/**
 * Main API for handling requests from the API Catalog UI, routed through the gateway
 */
@Slf4j
@Tag(name = "API Documentation")
@RequiredArgsConstructor
public class ApiDocController {

    private final ApiDocService apiDocService;
    private final ApiDocErrorService apiDocErrorService;

    /**
     * Answers a retrieval that failed with the authored explanation of its cause, in the message shape the rest of
     * the API Catalog API uses.
     * <p>
     * The text of the exception is never part of the answer: it can name internal hosts and file paths
     * (BC-004#no-sensitive-information-error-responses, CWE-209). It is written to the log instead, under the
     * message instance id that the body carries, which is what ties the two together.
     *
     * @param serviceId the service whose API documentation was requested
     * @param apiId     the version that was requested, or null for the default document
     * @param error     the failure, as thrown
     * @return the response to send, as a 404 where there is no such document and a 500 for anything else
     */
    private Mono<ResponseEntity<Object>> explain(String serviceId, String apiId, Throwable error) {
        if (error instanceof ServiceNotFoundException) {
            // Answered by CatalogApiDocControllerExceptionHandler, which keeps the status and message of this case.
            return Mono.error(error);
        }

        var status = apiDocErrorService.isNotFound(error) ? HttpStatus.NOT_FOUND : HttpStatus.INTERNAL_SERVER_ERROR;
        return Mono.just(ResponseEntity
            .status(status)
            .contentType(MediaType.APPLICATION_JSON)
            .body(apiDocErrorService.describeAsView(serviceId, apiId, error))
        );
    }

    /**
     * Checks a request against the registration before anything is fetched or recorded.
     * <p>
     * The service id and the API id are path segments: a caller is free to put anything in them. What is retrieved
     * and what is reported is therefore limited here to the documents a registration actually declares, so that an
     * incident, with the warning and the entry in {@code ApiDocErrorService} that come with it, can only be raised
     * for a document that exists. Without this, a request naming a service or a version that was never registered
     * would be reported as a failure of that document, and a caller could mint one entry and one warning per
     * request by varying the path.
     * <p>
     * A service that declares no API of its own is left alone: its document is generated rather than declared, so
     * there is no list to check the request against, and any API id answers with that generated document.
     *
     * @param serviceId the service the request named
     * @param apiIds    the API ids the request named, if any
     * @throws ApiDocNotFoundException when no instance of the service is registered, or the service declares APIs
     *                                 and one of the requested ids is not among them
     */
    private void requireDeclaredDocument(String serviceId, String... apiIds) {
        List<String> declared;
        try {
            declared = apiDocService.retrieveApiVersions(serviceId);
        } catch (ApiVersionNotFoundException e) {
            throw new ApiDocNotFoundException("No instance of a service '" + serviceId + "' is registered", e);
        }

        if (declared == null || declared.isEmpty()) {
            return;
        }

        for (String apiId : apiIds) {
            if (apiId != null && !declared.contains(apiId)) {
                throw new ApiDocNotFoundException("Service '" + serviceId + "' declares no API '" + apiId + "'");
            }
        }
    }

    private ResponseEntity<Object> apiDocResponse(String serviceId, String apiId, String apiDoc) {
        apiDocErrorService.clear(serviceId, apiId);
        return ResponseEntity
            .status(SC_OK)
            .contentType(MediaType.APPLICATION_JSON)
            .body(apiDoc);
    }

    /**
     * Retrieve the api-doc info for this service
     *
     * @param serviceId the eureka id
     * @param apiId     the version of the api
     * @return api-doc info (as JSON)
     */
    @GetMapping(value = "/{serviceId}/{apiId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Retrieves the API documentation for a specific service version",
        description = "Returns the API documentation for a specific service {serviceId} and version {apiId}. " +
            "Answers 404 where no instance of the service is registered, or where the service declares APIs and " +
            "{apiId} is not one of them.",
        security = {
            @SecurityRequirement(name = "BasicAuthorization"), @SecurityRequirement(name = "CookieAuth")
        })
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200", description = "OK"),
        @ApiResponse(responseCode = "401", description = "Unauthorized"),
        @ApiResponse(responseCode = "403", description = "Forbidden"),
        @ApiResponse(responseCode = "404", description = "URI not found"),
        @ApiResponse(responseCode = "500", description = "An unexpected condition occurred"),
    })
    @ResponseBody
    public Mono<ResponseEntity<Object>> getApiDocInfo(
        @Parameter(name = "serviceId", description = "The unique identifier of the registered service", required = true, example = "apicatalog")
        @PathVariable(value = "serviceId") String serviceId,
        @Parameter(name = "apiId", description = "The API ID and version, separated by a space, of the API documentation", required = true, example = "zowe.apiml.apicatalog v1.0.0")
        @PathVariable(value = "apiId") String apiId) {
        requireDeclaredDocument(serviceId, apiId);

        // Mono.defer because the instance lookup happens before the Mono is returned: without it a service that is
        // not registered, or whose documentation URL is not accepted, throws past this chain and is answered with
        // the text of the exception rather than with the explanation of the cause.
        return Mono.defer(() -> apiDocService.retrieveApiDoc(serviceId, apiId))
            .map(apiDoc -> apiDocResponse(serviceId, apiId, apiDoc))
            .onErrorResume(e -> explain(serviceId, apiId, e));
    }

    /**
     * Retrieve the api-doc info for this service's default API
     *
     * @param serviceId the eureka id
     * @return api-doc info (as JSON)
     */
    @GetMapping(value = "/{serviceId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Retrieves the API documentation for the default service version",
        description = "Returns the API documentation for a specific service {serviceId} and its default version.",
        security = {
            @SecurityRequirement(name = "BasicAuthorization"), @SecurityRequirement(name = "CookieAuth")
        })
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200", description = "OK"),
        @ApiResponse(responseCode = "401", description = "Unauthorized"),
        @ApiResponse(responseCode = "403", description = "Forbidden"),
        @ApiResponse(responseCode = "404", description = "URI not found"),
        @ApiResponse(responseCode = "500", description = "An unexpected condition occurred"),
    })
    @ResponseBody
    public Mono<ResponseEntity<Object>> getDefaultApiDocInfo(
        @Parameter(name = "serviceId", description = "The unique identifier of the registered service", required = true, example = "apicatalog")
        @PathVariable(value = "serviceId") String serviceId) {
        requireDeclaredDocument(serviceId);

        return Mono.defer(() -> apiDocService.retrieveDefaultApiDoc(serviceId))
            .map(apiDoc -> apiDocResponse(serviceId, null, apiDoc))
            .onErrorResume(e -> explain(serviceId, null, e));
    }

    @GetMapping(value = "/{serviceId}/{apiId1}/{apiId2}", produces = MediaType.TEXT_HTML_VALUE)
    @Operation(summary = "Retrieve diff of two api versions for a specific service",
        description = "Returns an HTML document which details the difference between two versions of a API service",
        security = {
            @SecurityRequirement(name = "BasicAuthorization"), @SecurityRequirement(name = "CookieAuth")
        })
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200", description = "OK"),
        @ApiResponse(responseCode = "401", description = "Unauthorized"),
        @ApiResponse(responseCode = "403", description = "Forbidden"),
        @ApiResponse(responseCode = "404", description = "URI not found"),
        @ApiResponse(responseCode = "500", description = "An unexpected condition occurred")
    })
    @ResponseBody
    public Mono<ResponseEntity<Object>> getApiDiff(
        @Parameter(name = "serviceId", description = "The unique identifier of the registered service", required = true, example = "apicatalog")
        @PathVariable(value = "serviceId") String serviceId,
        @Parameter(name = "apiId1", description = "The API ID and version, separated by a space, of the API documentation", required = true, example = "zowe.apiml.apicatalog v1.0.0")
        @PathVariable(value = "apiId1") String apiId1,
        @Parameter(name = "apiId2", description = "The API ID and version, separated by a space, of the API documentation", required = true, example = "zowe.apiml.apicatalog v2.0.0")
        @PathVariable(value = "apiId2") String apiId2) {
        requireDeclaredDocument(serviceId, apiId1, apiId2);

        // A diff is a document of its own: it fails on its own and is reported on its own, so that it neither
        // hides nor is hidden by the failure of a version the user is also looking at. Both versions are declared
        // ones, checked above, so the pairs a service can be tracked under are limited to the versions it declares.
        String diffId = apiId1 + " / " + apiId2;

        return Mono.defer(() -> Mono.zip(
            apiDocService.retrieveApiDoc(serviceId, apiId1),
            apiDocService.retrieveApiDoc(serviceId, apiId2)
        )).<ResponseEntity<Object>>flatMap(tuple -> Mono.fromCallable(() -> {
            ChangedOpenApi diff = OpenApiCompare.fromContents(tuple.getT1(), tuple.getT2());
            HtmlRender render = new HtmlRender();

            ByteArrayOutputStream baos = new ByteArrayOutputStream(1024);
            render.render(diff, new OutputStreamWriter(baos));
            String result = new String(baos.toByteArray(), StandardCharsets.UTF_8);

            // Remove external stylesheet
            result = result.replace("<link rel=\"stylesheet\" href=\"http://deepoove.com/swagger-diff/stylesheets/demo.css\">", "");
            apiDocErrorService.clear(serviceId, diffId);
            return ResponseEntity
                .ok()
                .contentType(MediaType.TEXT_HTML)
                .body((Object) result);
            // Comparing the two documents failed, rather than retrieving them: named here so that the log says which
            // request it was, while what the caller is told still comes from the cause.
        }).onErrorMap(e -> new ApiDiffNotAvailableException(
            String.format("Error retrieving API diff for '%s' with versions '%s' and '%s'", serviceId, apiId1, apiId2),
            e
        )))
        .onErrorResume(e -> explain(serviceId, diffId, e));
    }

}

@RestController
@RequestMapping("/apicatalog/api/v1/apidoc")
@ConditionalOnBean(name = "modulithConfig")
class ApiDocControllerModulith extends ApiDocController {

    public ApiDocControllerModulith(ApiDocService apiDocService, ApiDocErrorService apiDocErrorService) {
        super(apiDocService, apiDocErrorService);
    }

}

@RestController
@RequestMapping("/apicatalog/apidoc")
@ConditionalOnMissingBean(name = "modulithConfig")
class ApiDocControllerMicroservice extends ApiDocController {

    public ApiDocControllerMicroservice(ApiDocService apiDocService, ApiDocErrorService apiDocErrorService) {
        super(apiDocService, apiDocErrorService);
    }

}
