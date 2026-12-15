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
import org.zowe.apiml.apicatalog.swagger.ApiDocErrorService;
import org.zowe.apiml.apicatalog.swagger.ApiDocService;

import java.net.ConnectException;
import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;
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

}
