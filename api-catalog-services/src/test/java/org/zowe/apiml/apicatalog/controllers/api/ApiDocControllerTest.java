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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.openapitools.openapidiff.core.OpenApiCompare;
import org.openapitools.openapidiff.core.compare.OpenApiDiffOptions;
import org.openapitools.openapidiff.core.model.ChangedOpenApi;
import org.springframework.http.HttpStatus;
import org.zowe.apiml.apicatalog.exceptions.ApiDocNotFoundException;
import org.zowe.apiml.apicatalog.swagger.ApiDocErrorService;
import org.zowe.apiml.apicatalog.swagger.ApiDocService;
import org.zowe.apiml.message.api.ApiMessage;
import org.zowe.apiml.message.api.ApiMessageView;
import org.zowe.apiml.message.core.MessageType;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ApiDocControllerTest {

    private static final String API_DOC = "Some API Doc";
    private static final String API_V1 = "zowe.apiml.service v1.0.0";
    private static final String API_V2 = "zowe.apiml.service v2.0.0";

    private ApiDocService mockApiDocService;
    private ApiDocErrorService mockApiDocErrorService;
    private ApiDocController underTest;

    private static ApiMessageView explanation() {
        return new ApiMessageView(List.of(new ApiMessage(
            "org.zowe.apiml.apicatalog.apiDocRetrievalFailed", MessageType.WARNING, "ZWEAC112W",
            "API Documentation for service 'service' was not retrieved", "action", "reason")));
    }

    @BeforeEach
    void setup() {
        mockApiDocService = mock(ApiDocService.class);
        mockApiDocErrorService = mock(ApiDocErrorService.class);
        underTest = new ApiDocController(mockApiDocService, mockApiDocErrorService);

        // The controller reads the registration of the service before it retrieves anything, and names the document
        // as the registration names it. These are the APIs this service declares, and the ones the requests ask for.
        when(mockApiDocService.retrieveApiVersions("service")).thenReturn(List.of(API_V1, API_V2));
    }

    @Test
    void whenCreateController_thenItIsInstantiated() {
        assertNotNull(underTest);
    }

    @Nested
    class GivenService {

        @Nested
        class WhenGetApiDocByVersion {

            @Test
            void givenApiDoc_thenReturnApiDoc() {
                when(mockApiDocService.retrieveApiDoc("service", API_V1)).thenReturn(Mono.just(API_DOC));

                var elapsed = StepVerifier.create(underTest.getApiDocInfo("service", API_V1))
                    .assertNext(res -> {
                        assertNotNull(res);
                        assertEquals(API_DOC, res.getBody());
                    })
                    .verifyComplete();
                assertEquals(0L, elapsed.getSeconds());
            }

            @Test
            void givenNoApiDoc_thenExplainWhyWithoutTheException() {
                when(mockApiDocService.retrieveApiDoc("service", API_V1)).thenThrow(new ApiDocNotFoundException("error"));
                when(mockApiDocErrorService.isNotFound(any())).thenReturn(true);
                when(mockApiDocErrorService.describeAsView(eq("service"), eq(API_V1), any())).thenReturn(explanation());

                var elapsed = StepVerifier.create(underTest.getApiDocInfo("service", API_V1))
                    .assertNext(res -> {
                        assertEquals(HttpStatus.NOT_FOUND, res.getStatusCode());
                        assertTrue(res.getBody() instanceof ApiMessageView);
                    })
                    .verifyComplete();
                assertEquals(0L, elapsed.toSeconds());
            }

            @ParameterizedTest
            @ValueSource(strings = {"ibm.zosmf", "ibm.zosmf null", "ibm.zosmf vnull"})
            void givenApiWithoutVersion_thenReturnApiDoc(String requested) {
                when(mockApiDocService.retrieveApiVersions("ibmzosmf")).thenReturn(List.of("ibm.zosmf vnull"));
                when(mockApiDocService.retrieveApiDoc("ibmzosmf", "ibm.zosmf vnull")).thenReturn(Mono.just(API_DOC));

                StepVerifier.create(underTest.getApiDocInfo("ibmzosmf", requested))
                    .assertNext(res -> assertEquals(API_DOC, res.getBody()))
                    .verifyComplete();
            }

            @Test
            void givenApiWithVersion_whenRequestedWithoutVersion_thenNotFound() {
                assertThrows(ApiDocNotFoundException.class, () -> underTest.getApiDocInfo("service", "zowe.apiml.service"));
            }

        }

        @Nested
        class WhenGetApiDocVersionDefault {

            @Test
            void givenApiDocExists_thenReturnIt() {
                when(mockApiDocService.retrieveDefaultApiDoc("service")).thenReturn(Mono.just(API_DOC));

                var elapsed = StepVerifier.create(underTest.getDefaultApiDocInfo("service"))
                    .assertNext(res -> {
                        assertNotNull(res);
                        assertEquals(API_DOC, res.getBody());
                    })
                    .verifyComplete();
                assertEquals(0L, elapsed.getSeconds());
            }

            @Test
            void givenNoApiDocExists_thenExplainWhyWithoutTheException() {
                when(mockApiDocService.retrieveDefaultApiDoc("service")).thenThrow(new ApiDocNotFoundException("error"));
                when(mockApiDocErrorService.isNotFound(any())).thenReturn(true);
                when(mockApiDocErrorService.describeAsView(eq("service"), eq(null), any())).thenReturn(explanation());

                var elapsed = StepVerifier.create(underTest.getDefaultApiDocInfo("service"))
                    .assertNext(res -> {
                        assertEquals(HttpStatus.NOT_FOUND, res.getStatusCode());
                        assertTrue(res.getBody() instanceof ApiMessageView);
                    })
                    .verifyComplete();
                assertEquals(0L, elapsed.toSeconds());
            }

            @Test
            void givenTheServiceCannotBeReached_thenExplainWhyWithA500() {
                when(mockApiDocService.retrieveDefaultApiDoc("service"))
                    .thenReturn(Mono.error(new IllegalStateException("Connection refused: internal-host/10.1.2.3:14080")));
                when(mockApiDocErrorService.isNotFound(any())).thenReturn(false);
                when(mockApiDocErrorService.describeAsView(eq("service"), eq(null), any())).thenReturn(explanation());

                StepVerifier.create(underTest.getDefaultApiDocInfo("service"))
                    .assertNext(res -> {
                        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, res.getStatusCode());
                        assertTrue(res.getBody() instanceof ApiMessageView);
                    })
                    .verifyComplete();
            }

        }

        @Test
        void whenGetApiDiff_thenReturnApiDiffHtml() {
            ChangedOpenApi changedOpenApi = new ChangedOpenApi(OpenApiDiffOptions.builder().build());
            changedOpenApi.setChangedOperations(Collections.emptyList());
            changedOpenApi.setMissingEndpoints(Collections.emptyList());
            changedOpenApi.setNewEndpoints(Collections.emptyList());
            doReturn(Mono.just("doc1")).when(mockApiDocService).retrieveApiDoc("service", API_V1);
            doReturn(Mono.just("doc2")).when(mockApiDocService).retrieveApiDoc("service", API_V2);

            try (MockedStatic<OpenApiCompare> openApiCompare = Mockito.mockStatic(OpenApiCompare.class)) {
                openApiCompare.when(() -> OpenApiCompare.fromContents("doc1", "doc2")).thenReturn(changedOpenApi);
                var elapsed = StepVerifier.create(underTest.getApiDiff("service", API_V1, API_V2))
                    .assertNext(res -> {
                        assertNotNull(res);
                        assertTrue(String.valueOf(res.getBody()).contains("<title>Api Change Log</title>"));
                    })
                    .verifyComplete();
                // CI load can push the diff rendering over one second; only guard against blocking.
                assertTrue(elapsed.toSeconds() < 1L);
            }

        }

    }

}
