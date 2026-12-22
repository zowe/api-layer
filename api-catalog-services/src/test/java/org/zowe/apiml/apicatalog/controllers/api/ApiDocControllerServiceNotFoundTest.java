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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.security.autoconfigure.web.reactive.ReactiveWebSecurityAutoConfiguration;
import org.springframework.boot.webflux.test.autoconfigure.WebFluxTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.zowe.apiml.apicatalog.config.BeanConfig;
import org.zowe.apiml.apicatalog.controllers.handlers.CatalogApiDocControllerExceptionHandler;
import org.zowe.apiml.apicatalog.exceptions.ServiceNotFoundException;
import org.zowe.apiml.apicatalog.swagger.ApiDocErrorService;
import org.zowe.apiml.apicatalog.swagger.ApiDocService;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@WebFluxTest(controllers = ApiDocControllerMicroservice.class, excludeAutoConfiguration = ReactiveWebSecurityAutoConfiguration.class)
@ContextConfiguration(classes = {
    ApiDocControllerMicroservice.class,
    CatalogApiDocControllerExceptionHandler.class,
    ApiDocErrorService.class,
    BeanConfig.class
})
class ApiDocControllerServiceNotFoundTest {

    @Autowired
    private WebTestClient webTestClient;

    @MockitoBean
    private ApiDocService apiDocService;

    // Stubbed before every test rather than once for the class: the mock of a @MockitoBean is reset after each
    // test method, so stubbing it once would leave every test but the first one with a mock that answers null.
    @BeforeEach
    void initApiDocRetrievalService() {
        when(apiDocService.retrieveApiDoc("service1", "v1"))
            .thenThrow(new ServiceNotFoundException("API Documentation not retrieved, The service is running."));
    }

    @Test
    void getApiDocForServiceDown() {
        // The answer names the request that failed, not the exception: see CatalogApiDocControllerExceptionHandler.
        webTestClient.get().uri("/apicatalog/apidoc/service1/v1").exchange()
            .expectStatus().isNotFound()
            .expectBody().jsonPath("$.messages[?(@.messageNumber == 'ZWEAC706E')].messageContent")
                .value(List.class, contents -> assertThat(contents).contains("Service not located, /apicatalog/apidoc/service1/v1"));
    }

    @Test
    void getApiDocForServiceDownAndDoNotReturnTheException() {
        webTestClient.get().uri("/apicatalog/apidoc/service1/v1").exchange()
            .expectBody(String.class)
            .value(body -> assertThat(body).doesNotContain("The service is running."));
    }

}
