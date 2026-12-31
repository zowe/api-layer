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

import org.zowe.apiml.apicatalog.config.CatalogTestMessageConfig;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.security.autoconfigure.web.reactive.ReactiveWebSecurityAutoConfiguration;
import org.springframework.boot.webflux.test.autoconfigure.WebFluxTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.zowe.apiml.apicatalog.config.BeanConfig;
import org.zowe.apiml.apicatalog.controllers.handlers.ApiCatalogControllerExceptionHandler;
import org.zowe.apiml.apicatalog.swagger.ApiDocService;
import org.zowe.apiml.apicatalog.swagger.ContainerService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ContextConfiguration(classes = {
    ServicesController.class,
    ApiCatalogControllerExceptionHandler.class,
    BeanConfig.class,
    CatalogTestMessageConfig.class
})
@WebFluxTest(controllers = ServicesController.class, excludeAutoConfiguration = ReactiveWebSecurityAutoConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ServicesControllerContainerRetrievalTest {

    @Autowired
    private WebTestClient webTestClient;

    @MockitoBean
    private ApiDocService apiDocService;

    @MockitoBean
    private ContainerService containerService;

    @BeforeAll
    void initContainerService() {
        when(containerService.getAllContainers())
            .thenThrow(new NullPointerException());
    }

    @Test
    void getContainers() {
        webTestClient.get().uri("/apicatalog/api/v1/containers").exchange()
            .expectStatus().is5xxServerError()
            .expectBody(String.class)
            .value(body -> {
                assertThat(body).contains("ZWEAC104E");
                assertThat(body).contains("Could not retrieve container statuses");
                assertThat(body).doesNotContain("NullPointerException");
            });
    }

}
