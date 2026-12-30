/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CatalogOverviewControllerTest {

    private static final String OVERVIEW_URL = "/apicatalog/api/v1/overview";

    @Mock
    private CatalogOverviewService overviewService;

    private WebTestClient client;

    @BeforeEach
    void setUp() {
        client = WebTestClient.bindToController(new CatalogOverviewController(overviewService)).build();
    }

    @Test
    void whenTheOverviewIsKnown_thenItIsServedAsJson() {
        when(overviewService.overview()).thenReturn(new CatalogOverview(true, 2,
            new CatalogOverview.BuildInfo("3.5.2", "427"), null));

        client.get().uri(OVERVIEW_URL).exchange()
            .expectStatus().isOk()
            .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
            .expectHeader().cacheControl(CacheControl.noStore())
            .expectBody()
            .jsonPath("$.authenticationReady").isEqualTo(true)
            .jsonPath("$.instanceCount").isEqualTo(2)
            .jsonPath("$.apiMl.version").isEqualTo("3.5.2")
            .jsonPath("$.apiMl.build").isEqualTo("427");
    }

    @Test
    void whenTheZoweVersionIsKnown_thenItIsServed() {
        when(overviewService.overview()).thenReturn(new CatalogOverview(true, 1,
            new CatalogOverview.BuildInfo("3.5.2", "427"), new CatalogOverview.BuildInfo("2.0.0", "500")));

        client.get().uri(OVERVIEW_URL).exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.zowe.version").isEqualTo("2.0.0")
            .jsonPath("$.zowe.build").isEqualTo("500");
    }

    @Test
    void whenAReadingIsUnknown_thenItIsSentAsAnExplicitNull() throws Exception {
        when(overviewService.overview()).thenReturn(new CatalogOverview(null, null, null, null));

        byte[] body = client.get().uri(OVERVIEW_URL).exchange()
            .expectStatus().isOk()
            .expectBody().returnResult().getResponseBody();

        JsonNode json = new ObjectMapper().readTree(body);
        for (String field : new String[] {"authenticationReady", "instanceCount", "apiMl", "zowe"}) {
            assertTrue(json.has(field), "The response has to carry the field " + field);
            assertTrue(json.get(field).isNull(), "An unknown reading has to be null: " + field);
        }
    }

    @Test
    void whenTheOverviewIsRequested_thenTheDiscoveryLookupRunsOffTheEventLoop() {
        AtomicReference<String> threadName = new AtomicReference<>();
        when(overviewService.overview()).thenAnswer(invocation -> {
            threadName.set(Thread.currentThread().getName());
            return new CatalogOverview(true, 1, null, null);
        });

        client.get().uri(OVERVIEW_URL).exchange().expectStatus().isOk();

        assertTrue(threadName.get().startsWith("boundedElastic"),
            "The blocking discovery lookup has to run on a worker thread, ran on " + threadName.get());
    }

    @Test
    void whenTheOverviewIsPosted_thenTheRouteIsNotWritable() {
        client.post().uri(OVERVIEW_URL).exchange()
            .expectStatus().isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
    }

}
