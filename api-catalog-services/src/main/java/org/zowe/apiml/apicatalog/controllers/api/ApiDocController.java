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
     * The APIs the registration of a service declares.
     *
     * @param serviceId the service the request named
     * @return the declared APIs, as '{@code <apiId> v<version>}', empty where the service declares none
     * @throws ApiDocNotFoundException when no instance of the service is registered
     */
    private List<String> declaredApis(String serviceId) {
        try {
            return apiDocService.retrieveApiVersions(serviceId);
        } catch (ApiVersionNotFoundException e) {
            throw new ApiDocNotFoundException("No instance of a service '" + serviceId + "' is registered", e);
        }
    }

    /**
     * Reads a requested API id as the registration declares it, before anything is fetched or recorded.
     * <p>
     * The service id and the API id are path segments: a caller is free to put anything in them. What is retrieved
     * and what is reported is therefore named here as the registration names it, so that an incident, with the
     * warning and the entry in {@code ApiDocErrorService} that come with it, can only be raised for a document that
     * exists, and only once per document. Without this a caller could mint one entry and one warning per request by
     * varying the path.
     * <p>
     * A service that declares no API of its own has a single document, generated or taken from a route rather than
     * declared, and answers with it whatever the request asks for. There is no declared id to return for it, and
     * null stands for that one document, which is the same one the default endpoint answers with.
     *
     * @param serviceId the service the request named
     * @param declared  the APIs the service declares
     * @param apiId     the API id the request named
     * @return the declared id matching the request, or null where the service declares no API
     * @throws ApiDocNotFoundException when the service declares APIs and none of them is the one requested
     */
    private String declaredApi(String serviceId, List<String> declared, String apiId) {
        if (declared == null || declared.isEmpty() || apiId == null) {
            return null;
        }

        return declared.stream()
            .filter(candidate -> candidate.equals(apiId) || readsAsTheSameApi(candidate, apiId))
            .findFirst()
            .orElseThrow(() -> new ApiDocNotFoundException("Service '" + serviceId + "' declares no API '" + apiId + "'"));
    }

    /**
     * Whether a declared API and a requested one name the same thing once read the way the retrieval reads them.
     * <p>
     * {@code ApiDocService.findApi} splits an API id on the space and drops 'v' from the version, so '{@code x v1}'
     * and '{@code x 1}' both reach the same API. Comparing the two strings as they are would answer 404 to the
     * second, which the retrieval accepted before this check existed. An API registered without a version is declared
     * as '{@code x vnull}' and requested as '{@code x}', so the version 'null' reads as no version.
     */
    private boolean readsAsTheSameApi(String declared, String requested) {
        return asRetrievalReadsIt(declared).equals(asRetrievalReadsIt(requested));
    }

    private String asRetrievalReadsIt(String apiId) {
        String[] parts = apiId.split(" ");
        String id = parts.length > 0 ? parts[0] : "";
        String version = parts.length > 1 ? parts[1].replace("v", "") : "";
        if ("null".equals(version)) {
            version = "";
        }
        return id + " " + version;
    }

    /**
     * The id under which the diff of two documents is tracked.
     * <p>
     * Both sides are declared ids, or the single document of a service that declares none, so a service can be
     * tracked under the pairs of the versions it declares and under nothing else.
     */
    private String diffId(String firstApi, String secondApi) {
        return nameOfDocument(firstApi) + " / " + nameOfDocument(secondApi);
    }

    private String nameOfDocument(String apiId) {
        return apiId == null ? "default" : apiId;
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
        // The document is named as the registration names it, so that the same document is retrieved, reported and
        // cleared under one id however the request spelled it.
        String documentId = declaredApi(serviceId, declaredApis(serviceId), apiId);
        String requestedApi = documentId != null ? documentId : apiId;

        // Mono.defer because the instance lookup happens before the Mono is returned: without it a service that is
        // not registered, or whose documentation URL is not accepted, throws past this chain and is answered with
        // the text of the exception rather than with the explanation of the cause.
        return Mono.defer(() -> apiDocService.retrieveApiDoc(serviceId, requestedApi))
            .map(apiDoc -> apiDocResponse(serviceId, documentId, apiDoc))
            .onErrorResume(e -> explain(serviceId, documentId, e));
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
        // Only that the service is registered: which APIs it declares does not matter for its default document,
        // and null is the id that document is tracked under.
        declaredApis(serviceId);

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
        var declared = declaredApis(serviceId);
        String firstApi = declaredApi(serviceId, declared, apiId1);
        String secondApi = declaredApi(serviceId, declared, apiId2);

        // A diff is a document of its own: it fails on its own and is reported on its own, so that it neither
        // hides nor is hidden by the failure of a version the user is also looking at. Both sides are named as the
        // registration names them, so a service can be tracked under the pairs of the versions it declares and
        // under nothing else.
        String diffId = diffId(firstApi, secondApi);
        String first = firstApi != null ? firstApi : apiId1;
        String second = secondApi != null ? secondApi : apiId2;

        return Mono.defer(() -> Mono.zip(
            apiDocService.retrieveApiDoc(serviceId, first),
            apiDocService.retrieveApiDoc(serviceId, second)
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
