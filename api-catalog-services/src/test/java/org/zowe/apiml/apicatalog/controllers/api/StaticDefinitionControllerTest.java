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
import org.apache.http.HttpStatus;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.security.autoconfigure.web.reactive.ReactiveWebSecurityAutoConfiguration;
import org.springframework.boot.webflux.test.autoconfigure.WebFluxTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.zowe.apiml.apicatalog.config.BeanConfig;
import org.zowe.apiml.apicatalog.controllers.handlers.StaticDefinitionControllerExceptionHandler;
import org.zowe.apiml.apicatalog.staticapi.StaticAPIResponse;
import org.zowe.apiml.apicatalog.staticapi.StaticDefinitionGenerator;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ContextConfiguration(classes = {
    StaticDefinitionController.class,
    StaticDefinitionControllerExceptionHandler.class,
    BeanConfig.class,
    CatalogTestMessageConfig.class
})
@WebFluxTest(controllers = StaticDefinitionController.class, excludeAutoConfiguration = ReactiveWebSecurityAutoConfiguration.class)
class StaticDefinitionControllerTest {

    private static final String STATIC_DEF_GENERATE_ENDPOINT = "/apicatalog/api/v1/static-api/generate";
    private static final String STATIC_DEF_OVERRIDE_ENDPOINT = "/apicatalog/api/v1/static-api/override";
    private static final String STATIC_DEF_DELETE_ENDPOINT = "/apicatalog/api/v1/static-api/delete";

    @Autowired
    private WebTestClient webTestClient;

    @MockitoBean
    private StaticDefinitionGenerator staticDefinitionGenerator;

    @Nested
    class GivenIOException {

        @Nested
        class whenCallStaticGenerationAPI {

            @Test
            void thenResponseShouldBe500WithSpecificMessage() throws Exception {
                when(staticDefinitionGenerator.generateFile("services", "test")).thenThrow(
                    new IOException("/srv/zowe/static-definitions/secret.yaml (Permission denied)")
                );

                var response = webTestClient.post().uri(STATIC_DEF_GENERATE_ENDPOINT)
                    .header("Service-Id", "test")
                    .bodyValue("services")
                .exchange()
                    .expectStatus().isEqualTo(HttpStatus.SC_INTERNAL_SERVER_ERROR)
                    .expectBody()
                        .jsonPath("$.messages").value(List.class, messages -> assertThat(messages).hasSize(1))
                        .jsonPath("$.messages[0].messageType").isEqualTo("ERROR")
                        .jsonPath("$.messages[0].messageNumber").isEqualTo("ZWEAC709E")
                        .jsonPath("$.messages[0].messageContent").isEqualTo("Static definition generation failed")
                        .jsonPath("$.messages[0].messageKey").isEqualTo("org.zowe.apiml.apicatalog.StaticDefinitionGenerationFailed")
                    .returnResult();

                assertThat(new String(response.getResponseBody(), StandardCharsets.UTF_8))
                    .doesNotContain("IOException", "/srv/zowe/static-definitions", "Permission denied");
            }

        }

    }

    @Nested
    class GivenRequestWithNoContent {

        @Nested
        class whenCallStaticGenerationAPI {

            @Test
            void thenResponseIs400() {
                webTestClient.post().uri(STATIC_DEF_GENERATE_ENDPOINT).exchange()
                    .expectStatus().isBadRequest();
            }

        }

    }

    @Nested
    class GivenFileAlreadyExistsException {

        @Nested
        class whenCallStaticGenerationAPI {

            @Test
            void thenResponseShouldBe409WithSpecificMessage() throws Exception {
                when(staticDefinitionGenerator.generateFile("invalid", "test")).thenThrow(
                    new FileAlreadyExistsException("/srv/zowe/static-definitions/service.yml")
                );

                var response = webTestClient.post().uri(STATIC_DEF_GENERATE_ENDPOINT)
                    .header("Service-Id", "test")
                    .bodyValue("invalid")
                .exchange()
                    .expectBody()
                        .jsonPath("$.messages").value(List.class, messages -> assertThat(messages).hasSize(1))
                        .jsonPath("$.messages[0].messageType").isEqualTo("ERROR")
                        .jsonPath("$.messages[0].messageNumber").isEqualTo("ZWEAC709E")
                        .jsonPath("$.messages[0].messageContent").isEqualTo("Static definition generation failed")
                        .jsonPath("$.messages[0].messageKey").isEqualTo("org.zowe.apiml.apicatalog.StaticDefinitionGenerationFailed")
                    .returnResult();

                assertThat(new String(response.getResponseBody(), StandardCharsets.UTF_8))
                    .doesNotContain("FileAlreadyExistsException", "/srv/zowe/static-definitions", "service.yml");
            }

        }

    }

    @Nested
    class GivenRequestWithValidContent {

        @Nested
        class whenCallStaticGenerationAPI {

            @Test
            void thenResponseIs201() throws Exception {
                String payload = """
                    services:
                      - serviceId: service" +
                        title: a" +
                        description: description" +
                        instanceBaseUrls:" +
                          - a" +
                        routes:" +
                    """;
                when(staticDefinitionGenerator.generateFile(payload, "service")).thenReturn(
                    new StaticAPIResponse(201, "This is body")
                );

                webTestClient.post().uri(STATIC_DEF_GENERATE_ENDPOINT)
                    .header("Service-Id", "service")
                    .bodyValue(payload)
                .exchange()
                    .expectStatus().is2xxSuccessful();
            }

        }

        @Nested
        class whenCallStaticOverrideAPI {

            @Test
            void thenResponseIs201() throws Exception {
                String payload = "\"services:\\n  - serviceId: service\\n    title: a\\n    description: description\\n    instanceBaseUrls:\\n      - a\\n   routes:\\n ";
                when(staticDefinitionGenerator.overrideFile(payload, "service")).thenReturn(
                    new StaticAPIResponse(201, "This is body")
                );

                webTestClient.post().uri(STATIC_DEF_OVERRIDE_ENDPOINT)
                    .header("Service-Id", "service")
                    .bodyValue(payload)
                .exchange()
                    .expectStatus().is2xxSuccessful();
            }

        }

        @Nested
        class WhenCallDelete {

            @Test
            void givenValidId_thenResponseIsOK() throws Exception {
                when(staticDefinitionGenerator.deleteFile("test-service")).thenReturn(new StaticAPIResponse(201, "OK"));
                webTestClient.delete().uri(STATIC_DEF_DELETE_ENDPOINT)
                    .header("Service-Id", "test-service")
                .exchange()
                    .expectStatus().is2xxSuccessful();
            }

        }

    }

}
