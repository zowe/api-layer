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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.security.autoconfigure.web.reactive.ReactiveWebSecurityAutoConfiguration;
import org.springframework.boot.webflux.test.autoconfigure.WebFluxTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.zowe.apiml.apicatalog.config.BeanConfig;
import org.zowe.apiml.apicatalog.controllers.handlers.CatalogApiDocControllerExceptionHandler;
import org.zowe.apiml.apicatalog.exceptions.ApiDocNotFoundException;
import org.zowe.apiml.apicatalog.exceptions.ApiDocUrlNotRegisteredException;
import org.zowe.apiml.apicatalog.exceptions.ApiVersionNotFoundException;
import org.zowe.apiml.apicatalog.swagger.ApiDocErrorService;
import org.zowe.apiml.apicatalog.swagger.ApiDocService;
import reactor.core.publisher.Mono;

import java.net.ConnectException;
import java.net.URI;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * What the /apidoc endpoints answer when the document cannot be retrieved.
 * <p>
 * Two things are asserted of every failure: that the caller is told which of the documented causes it was, and that
 * the text of the exception is not part of the answer. The exceptions used here carry an internal host name on
 * purpose, because that is what an unreachable service and a refused address really carry
 * (BC-004#no-sensitive-information-error-responses, CWE-209).
 */
@ContextConfiguration(classes = {
    ApiDocControllerMicroservice.class,
    CatalogApiDocControllerExceptionHandler.class,
    ApiDocErrorService.class,
    BeanConfig.class
})
@WebFluxTest(controllers = ApiDocControllerMicroservice.class, excludeAutoConfiguration = ReactiveWebSecurityAutoConfiguration.class)
class ApiDocControllerApiDocNotFoundTest {

    private static final String INTERNAL_HOST = "internal-host.example.org";
    private static final String INTERNAL_ADDRESS = INTERNAL_HOST + "/10.1.2.3:14080";
    private static final String DECLARED_API = "zowe.apiml.declaring v1.0.0";
    private static final String UNDECLARED_API = "zowe.apiml.invented v9.9.9";
    private static final String INSTANCE_ID_FIELD = "\"messageInstanceId\":\"";

    @Autowired
    private WebTestClient webTestClient;

    @MockitoBean
    private ApiDocService apiDocService;

    // Stubbed before every test rather than once for the class: the mock of a @MockitoBean is reset after each
    // test method, so stubbing it once would leave every test but the first one with a mock that answers null.
    @BeforeEach
    void initApiDocRetrievalService() {
        when(apiDocService.retrieveApiDoc("service2", "v1"))
            .thenThrow(new ApiDocNotFoundException("Really bad stuff happened"));
        when(apiDocService.retrieveDefaultApiDoc("service2"))
            .thenThrow(new ApiDocNotFoundException("Really bad stuff happened"));

        // Thrown while looking the instance up, before the Mono is returned, and carrying the Eureka instance id,
        // which is built out of the host of the service.
        when(apiDocService.retrieveApiDoc("notregistered", "v1"))
            .thenThrow(new ApiDocUrlNotRegisteredException("URLs not allowed found for instance " + INTERNAL_HOST + ":notregistered:14080"));
        when(apiDocService.retrieveDefaultApiDoc("notregistered"))
            .thenThrow(new ApiDocUrlNotRegisteredException("URLs not allowed found for instance " + INTERNAL_HOST + ":notregistered:14080"));

        var refused = new WebClientRequestException(
            new ConnectException("Connection refused: " + INTERNAL_ADDRESS),
            HttpMethod.GET, URI.create("https://" + INTERNAL_HOST + ":14080/apidoc"), new HttpHeaders());
        when(apiDocService.retrieveApiDoc("down", "v1")).thenThrow(refused);
        when(apiDocService.retrieveDefaultApiDoc("down")).thenThrow(refused);

        // No instance of this one is registered, which is what retrieveApiVersions reports by throwing.
        when(apiDocService.retrieveApiVersions("ghost"))
            .thenThrow(new ApiVersionNotFoundException("Could not load instance information for service ghost."));

        // Registered, and declares one API. The services above leave retrieveApiVersions unstubbed, so for them it
        // answers an empty list, which stands for a service that declares none: those requests go through to the
        // retrieval, which is the behaviour the rest of this class is about.
        when(apiDocService.retrieveApiVersions("declaring")).thenReturn(List.of(DECLARED_API));

        // Registered, declares no API of its own, and cannot be reached: one document, however it is asked for.
        when(apiDocService.retrieveApiVersions("legacy")).thenReturn(List.of());
        when(apiDocService.retrieveApiDoc(eq("legacy"), any())).thenThrow(refused);
        when(apiDocService.retrieveDefaultApiDoc("legacy")).thenThrow(refused);
    }

    @Nested
    class WhenTheDocumentIsNotFound {

        @Test
        void givenAVersion_thenAnswerWithTheDocumentedCause() {
            webTestClient.get().uri("/apicatalog/apidoc/service2/v1").exchange()
                .expectStatus().isNotFound()
                .expectBody()
                .jsonPath("$.messages[0].messageNumber").isEqualTo("ZWEAC112W")
                .jsonPath("$.messages[0].messageInstanceId").isNotEmpty();
        }

        @Test
        void givenTheDefault_thenAnswerWithTheDocumentedCause() {
            webTestClient.get().uri("/apicatalog/apidoc/service2").exchange()
                .expectStatus().isNotFound()
                .expectBody()
                .jsonPath("$.messages[0].messageNumber").isEqualTo("ZWEAC112W");
        }

        @Test
        void thenTheExceptionIsNotPartOfTheAnswer() {
            webTestClient.get().uri("/apicatalog/apidoc/service2/v1").exchange()
                .expectBody(String.class)
                .value(body -> assertThat(body).doesNotContain("Really bad stuff happened"));
        }

    }

    @Nested
    class WhenTheAddressOfTheDocumentIsNotAccepted {

        @ParameterizedTest
        @ValueSource(strings = {"/apicatalog/apidoc/notregistered/v1", "/apicatalog/apidoc/notregistered"})
        void thenAnswerWithTheDocumentedCauseAndWithoutTheHost(String uri) {
            webTestClient.get().uri(uri).exchange()
                .expectStatus().isNotFound()
                .expectBody(String.class)
                .value(body -> assertThat(body).contains("ZWEAC110W").doesNotContain(INTERNAL_HOST));
        }

    }

    @Nested
    class WhenTheServiceCannotBeReached {

        @ParameterizedTest
        @ValueSource(strings = {"/apicatalog/apidoc/down/v1", "/apicatalog/apidoc/down"})
        void thenAnswerWithTheDocumentedCauseAndWithoutTheAddress(String uri) {
            webTestClient.get().uri(uri).exchange()
                .expectStatus().is5xxServerError()
                .expectBody(String.class)
                .value(body -> assertThat(body)
                    .contains("ZWEAC108W")
                    .doesNotContain(INTERNAL_HOST, "10.1.2.3", "Connection refused"));
        }

        @Test
        void thenTheSameFailureKeepsOneInstanceId() {
            String first = requestDown();
            String second = requestDown();

            // The instance id is the only part of this answer that could differ between two requests: while the
            // failure lasts it stays the same, so what the browser shows matches one entry in the log.
            assertThat(second).isEqualTo(first);
        }

        private String requestDown() {
            return webTestClient.get().uri("/apicatalog/apidoc/down/v1").exchange()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
        }

    }

    /**
     * A request naming a document that no registration declares.
     * <p>
     * The service id and the API id are path segments, so these are the requests a caller can invent at will. They
     * are answered without reaching the retrieval and without an explanation from ApiDocErrorService: a document
     * that was never registered has no cause to explain, and reporting one would let a caller fill the incidents
     * of ApiDocErrorService, and the log, one invented path at a time.
     * <p>
     * That nothing was reported is asserted through the answer: ZWEAC103E rather than ZWEAC107W-ZWEAC112W, and no
     * message instance id, which is the part ApiDocErrorService adds when it records an incident.
     */
    @Nested
    class WhenTheRequestNamesNoRegisteredDocument {

        @ParameterizedTest
        @ValueSource(strings = {"/apicatalog/apidoc/ghost/v1", "/apicatalog/apidoc/ghost"})
        void givenNoInstanceOfTheService_thenAnswerWithoutReportingIt(String uri) {
            webTestClient.get().uri(uri).exchange()
                .expectStatus().isNotFound()
                .expectBody()
                .jsonPath("$.messages[0].messageNumber").isEqualTo("ZWEAC103E")
                .jsonPath("$.messages[0].messageInstanceId").doesNotExist();

            verify(apiDocService, never()).retrieveApiDoc(eq("ghost"), any());
            verify(apiDocService, never()).retrieveDefaultApiDoc("ghost");
        }

        @Test
        void givenAnApiTheServiceDoesNotDeclare_thenAnswerWithoutReportingIt() {
            webTestClient.get().uri("/apicatalog/apidoc/declaring/{apiId}", UNDECLARED_API).exchange()
                .expectStatus().isNotFound()
                .expectBody()
                .jsonPath("$.messages[0].messageNumber").isEqualTo("ZWEAC103E")
                .jsonPath("$.messages[0].messageInstanceId").doesNotExist();

            verify(apiDocService, never()).retrieveApiDoc(eq("declaring"), any());
        }

        @Test
        void givenADiffOfAnApiTheServiceDoesNotDeclare_thenAnswerWithoutReportingIt() {
            webTestClient.get().uri("/apicatalog/apidoc/declaring/{apiId1}/{apiId2}", DECLARED_API, UNDECLARED_API).exchange()
                .expectStatus().isNotFound()
                .expectBody()
                .jsonPath("$.messages[0].messageNumber").isEqualTo("ZWEAC103E");

            verify(apiDocService, never()).retrieveApiDoc(eq("declaring"), any());
        }

        @Test
        void givenAnApiTheServiceDeclares_thenTheDocumentIsRetrieved() {
            when(apiDocService.retrieveApiDoc("declaring", DECLARED_API)).thenReturn(Mono.just("{\"openapi\":\"3.0.0\"}"));

            webTestClient.get().uri("/apicatalog/apidoc/declaring/{apiId}", DECLARED_API).exchange()
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo("{\"openapi\":\"3.0.0\"}");
        }

        /**
         * The retrieval reads '{@code x v1}' and '{@code x 1}' as the same API, so a client that wrote the version
         * without the prefix was answered before this check existed and is answered still. What is retrieved is
         * the API as the registration declares it.
         */
        @Test
        void givenADeclaredApiWrittenWithoutThePrefix_thenTheDeclaredOneIsRetrieved() {
            when(apiDocService.retrieveApiDoc("declaring", DECLARED_API)).thenReturn(Mono.just("{\"openapi\":\"3.0.0\"}"));

            webTestClient.get().uri("/apicatalog/apidoc/declaring/{apiId}", "zowe.apiml.declaring 1.0.0").exchange()
                .expectStatus().isOk();

            verify(apiDocService).retrieveApiDoc("declaring", DECLARED_API);
        }

    }

    /**
     * A service that declares no API of its own has one document, generated or taken from a route, and answers
     * with it whatever version the request asks for. It is therefore tracked as one document: the API id of the
     * request names nothing of its own, and keying by it would let a caller hold one registered service in as
     * many failures as it cares to invent.
     */
    @Nested
    class WhenTheServiceDeclaresNoApi {

        @Test
        void thenEveryRequestForItIsTheSameIncident() {
            String invented = idOf(request("/apicatalog/apidoc/legacy/{apiId}", "invented v1.0.0"));
            String another = idOf(request("/apicatalog/apidoc/legacy/{apiId}", "invented v2.0.0"));
            String theDefault = idOf(request("/apicatalog/apidoc/legacy"));

            assertThat(another).isEqualTo(invented);
            assertThat(theDefault).isEqualTo(invented);
        }

        private String request(String uri, Object... variables) {
            return webTestClient.get().uri(uri, variables).exchange()
                .expectStatus().is5xxServerError()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
        }

        private String idOf(String body) {
            assertThat(body).contains("ZWEAC108W").contains(INSTANCE_ID_FIELD);

            int from = body.indexOf(INSTANCE_ID_FIELD) + INSTANCE_ID_FIELD.length();
            return body.substring(from, body.indexOf('"', from));
        }

    }

}
