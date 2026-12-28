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

import org.junit.jupiter.api.Test;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.zowe.apiml.apicatalog.search.CatalogSearchService;
import org.zowe.apiml.apicatalog.search.SearchResult;
import reactor.core.publisher.Mono;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * What the Catalog answers when the UI searches.
 * <p>
 * The route is the one the UI calls in each deployment: the standalone catalog serves under /apicatalog, and the
 * modulith under /apicatalog/api/v1 beside the rest of its API.
 */
class SearchControllerTest {

    private final CatalogSearchService catalogSearchService = mock(CatalogSearchService.class);

    private WebTestClient microserviceClient() {
        return WebTestClient.bindToController(new SearchControllerMicroservice(catalogSearchService)).build();
    }

    private WebTestClient modulithClient() {
        return WebTestClient.bindToController(new SearchControllerModulith(catalogSearchService)).build();
    }

    @Test
    void whenTheCatalogIsSearched_thenTheQueryIsAnsweredAsItWasTyped() {
        when(catalogSearchService.search("upload certificate")).thenReturn(Mono.just(List.of(
            new SearchResult("security", "Security Service", List.of(
                new SearchResult.Operation("/api/v1/certificates", "post", "Uploads a certificate")
            ))
        )));

        microserviceClient().get()
            .uri(uri -> uri.path("/apicatalog/search").queryParam("query", "upload certificate").build())
            .exchange()
            .expectStatus().isOk()
            .expectBody()
                .jsonPath("$.length()").isEqualTo(1)
                .jsonPath("$[0].serviceId").isEqualTo("security")
                .jsonPath("$[0].title").isEqualTo("Security Service")
                .jsonPath("$[0].operations[0].path").isEqualTo("/api/v1/certificates")
                .jsonPath("$[0].operations[0].method").isEqualTo("post")
                .jsonPath("$[0].operations[0].summary").isEqualTo("Uploads a certificate");

        verify(catalogSearchService).search("upload certificate");
    }

    @Test
    void whenThereIsNothingToSearch_thenAnEmptyListIsAnswered() {
        when(catalogSearchService.search(null)).thenReturn(Mono.just(List.of()));

        microserviceClient().get()
            .uri("/apicatalog/search")
            .exchange()
            .expectStatus().isOk()
            .expectBody().json("[]");
    }

    @Test
    void whenTheModulithIsSearched_thenTheAnswerIsServedUnderItsApi() {
        when(catalogSearchService.search("greeting")).thenReturn(Mono.just(List.of(
            new SearchResult("discoverableclient", "Discoverable Client", List.of())
        )));

        modulithClient().get()
            .uri(uri -> uri.path("/apicatalog/api/v1/search").queryParam("query", "greeting").build())
            .exchange()
            .expectStatus().isOk()
            .expectBody()
                .jsonPath("$[0].serviceId").isEqualTo("discoverableclient")
                .jsonPath("$[0].operations.length()").isEqualTo(0);
    }

}
