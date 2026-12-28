/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.search;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.apicatalog.model.APIContainer;
import org.zowe.apiml.apicatalog.model.APIService;
import org.zowe.apiml.apicatalog.swagger.ContainerService;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * What the API Catalog answers when something is looked for.
 * <p>
 * The point of searching here rather than in the browser is the API document: the catalog the browser is given
 * holds what a service registered and not the endpoints it offers, which is what someone looking for an API knows.
 */
class CatalogSearchServiceTest {

    private static final String DOCUMENT = """
        {
          "paths": {
            "/api/v1/certificates": {
              "post": { "summary": "Uploads a certificate", "tags": ["Security"] },
              "get": { "description": "Lists the certificates of the service" }
            },
            "/api/v1/greeting": {
              "get": { "summary": "Returns a greeting", "operationId": "getGreeting" }
            }
          }
        }
        """;

    private static final ApiDocument DOCUMENT_READ = ApiDocument.read(DOCUMENT);

    private ContainerService containerService;
    private ApiDocCache apiDocCache;
    private CatalogSearchService underTest;

    private static APIService service(String serviceId, String title, String description) {
        return new APIService.Builder(serviceId).title(title).description(description).build();
    }

    private void registered(APIService... services) {
        APIContainer container = new APIContainer();
        container.setId("tile");
        container.setServices(Set.of(services));
        when(containerService.getAllContainers()).thenReturn(List.of(container));
    }

    @BeforeEach
    void setUp() {
        containerService = mock(ContainerService.class);
        apiDocCache = mock(ApiDocCache.class);
        when(apiDocCache.defaultApiDoc(anyString())).thenReturn(Mono.empty());
        underTest = new CatalogSearchService(containerService, apiDocCache, 50, 10, 8);
    }

    @Nested
    class GivenAServiceThatAnswersForItself {

        @Test
        void whenTheIdIsLookedFor_thenItIsFound() {
            registered(service("dcbypass", "Bypass Service", "Bypasses the Discovery Service"));

            List<SearchResult> results = underTest.search("dcbypass").block();

            assertAll(
                () -> assertEquals(1, results.size()),
                () -> assertEquals("dcbypass", results.get(0).serviceId()),
                () -> assertTrue(results.get(0).operations().isEmpty(),
                    "the service itself answered, so there is no operation to point at")
            );
        }

        @Test
        void whenTheDescriptionIsLookedFor_thenItIsFound() {
            registered(service("dcbypass", "Bypass Service", "Bypasses the Discovery Service"));

            assertEquals(1, underTest.search("bypasses the discovery").block().size());
        }

        @Test
        void thenItsDocumentIsNotRead() {
            registered(service("dcbypass", "Bypass Service", "Bypasses the Discovery Service"));

            underTest.search("dcbypass").block();

            // Reading it means asking the service for it: there is no reason to, the answer is already known.
            verify(apiDocCache, never()).defaultApiDoc(anyString());
        }

    }

    @Nested
    class GivenAServiceThatAnswersForAnEndpoint {

        @BeforeEach
        void serviceWithADocument() {
            registered(service("security", "Security Service", "Handles credentials"));
            when(apiDocCache.defaultApiDoc("security")).thenReturn(Mono.just(DOCUMENT_READ));
        }

        @Test
        void whenAPathIsLookedFor_thenTheOperationIsNamed() {
            List<SearchResult> results = underTest.search("/api/v1/greeting").block();

            assertAll(
                () -> assertEquals(1, results.size()),
                () -> assertEquals(1, results.get(0).operations().size()),
                () -> assertEquals("/api/v1/greeting", results.get(0).operations().get(0).path()),
                () -> assertEquals("get", results.get(0).operations().get(0).method()),
                () -> assertEquals("Returns a greeting", results.get(0).operations().get(0).summary())
            );
        }

        @Test
        void whenWhatAnOperationDoesIsLookedFor_thenItIsFound() {
            List<SearchResult> results = underTest.search("uploads a certificate").block();

            assertEquals("post", results.get(0).operations().get(0).method());
        }

        @Test
        void whenTheWordsAreOnlyInADescription_thenItIsStillFound() {
            // What an operation does is often said in the description and in no summary.
            List<SearchResult> results = underTest.search("lists the certificates").block();

            assertAll(
                () -> assertEquals(1, results.get(0).operations().size()),
                () -> assertEquals("Lists the certificates of the service",
                    results.get(0).operations().get(0).summary(),
                    "with no summary to show, what the description says stands in for it")
            );
        }

        @Test
        void whenATagIsLookedFor_thenTheOperationIsFound() {
            assertEquals(1, underTest.search("Security certificates").block().get(0).operations().size());
        }

        @Test
        void whenTheWordsAreSpreadAcrossOperations_thenNeitherIsReturned() {
            // Every word has to be found in the same operation: 'greeting' and 'certificate' are in two.
            assertTrue(underTest.search("greeting certificate").block().isEmpty());
        }

    }

    @Nested
    class GivenNothingToGoOn {

        @Test
        void whenTheQueryIsEmpty_thenNothingIsReturnedAndNothingIsRead() {
            registered(service("dcbypass", "Bypass Service", "Bypasses the Discovery Service"));

            assertAll(
                () -> assertTrue(underTest.search("").block().isEmpty()),
                () -> assertTrue(underTest.search("   ").block().isEmpty()),
                () -> assertTrue(underTest.search(null).block().isEmpty()),
                () -> verify(apiDocCache, never()).defaultApiDoc(anyString())
            );
        }

        @Test
        void whenTheDocumentCannotBeRead_thenTheServiceIsNotReturned() {
            registered(service("security", "Security Service", "Handles credentials"));
            when(apiDocCache.defaultApiDoc("security")).thenReturn(Mono.just(ApiDocument.read("<html>not a document</html>")));

            assertTrue(underTest.search("certificates").block().isEmpty());
        }

        @Test
        void whenNoDocumentCanBeRetrieved_thenTheServiceIsStillFoundByItsRegistration() {
            registered(service("security", "Security Service", "Handles credentials"));
            when(apiDocCache.defaultApiDoc("security")).thenReturn(Mono.empty());

            assertAll(
                () -> assertEquals(1, underTest.search("credentials").block().size()),
                () -> assertTrue(underTest.search("certificates").block().isEmpty())
            );
        }

    }

    @Nested
    class GivenMoreThanTheAnswerShouldHold {

        @Test
        void thenTheOperationsOfOneServiceAreLimited() {
            CatalogSearchService limited = new CatalogSearchService(containerService, apiDocCache, 50, 1, 8);
            registered(service("security", "Security Service", "Handles credentials"));
            when(apiDocCache.defaultApiDoc("security")).thenReturn(Mono.just(DOCUMENT_READ));

            assertEquals(1, limited.search("certificate").block().get(0).operations().size());
        }

        @Test
        void thenTheServicesAreLimited() {
            CatalogSearchService limited = new CatalogSearchService(containerService, apiDocCache, 1, 10, 8);
            registered(
                service("first", "First", "a service"),
                service("second", "Second", "a service")
            );

            assertEquals(1, limited.search("a service").block().size());
        }

    }

    @Nested
    class GivenAServiceWhoseDocumentNeverArrives {

        @BeforeEach
        void sixSilentServices() {
            registered(
                service("certificates", "Certificates", "The certificate service"),
                service("security", "Security Service", "Handles credentials"),
                service("slow-1", "Slow One", "a service"),
                service("slow-2", "Slow Two", "a service"),
                service("slow-3", "Slow Three", "a service"),
                service("slow-4", "Slow Four", "a service"),
                service("slow-5", "Slow Five", "a service"),
                service("slow-6", "Slow Six", "a service")
            );
            when(apiDocCache.defaultApiDoc("security")).thenReturn(Mono.just(DOCUMENT_READ));
            for (int i = 1; i <= 6; i++) {
                when(apiDocCache.defaultApiDoc("slow-" + i)).thenReturn(Mono.never());
            }
        }

        @Test
        void thenTheSearchAnswersWithinItsDeadlineWithWhatItHas() {
            // Six services accept the connection and never answer: without a deadline of its own the search would
            // wait for each of them in turn. It answers at the deadline with what arrived, the services that
            // answered by what they registered always among them.
            StepVerifier.withVirtualTime(() -> underTest.search("certificate"))
                .thenAwait(Duration.ofSeconds(8))
                .assertNext(results -> assertAll(
                    () -> assertEquals(2, results.size()),
                    () -> assertEquals("certificates", results.get(0).serviceId()),
                    () -> assertEquals("security", results.get(1).serviceId()),
                    () -> assertEquals("/api/v1/certificates", results.get(1).operations().get(0).path())
                ))
                .expectComplete()
                .verify(Duration.ofSeconds(5));
        }

    }

    @Nested
    class GivenDocumentsThatKeepArrivingJustInsideTheDeadline {

        @BeforeEach
        void oneDocumentEverySevenSeconds() {
            registered(
                service("trickle-1", "Trickle One", "a service"),
                service("trickle-2", "Trickle Two", "a service"),
                service("trickle-3", "Trickle Three", "a service")
            );
            for (int i = 1; i <= 3; i++) {
                long seconds = 7L * i;
                // Built when the search asks, so the delay runs on the virtual clock of the StepVerifier.
                when(apiDocCache.defaultApiDoc("trickle-" + i))
                    .thenAnswer(invocation -> Mono.just(DOCUMENT_READ).delayElement(Duration.ofSeconds(seconds)));
            }
        }

        @Test
        void thenTheSearchStillAnswersAtItsDeadline() {
            // The deadline is for the whole search, not for the wait between two documents: documents arriving 7s
            // apart must not stretch a search with an 8s deadline to 21s.
            StepVerifier.withVirtualTime(() -> underTest.search("certificate"))
                .expectSubscription()
                .thenAwait(Duration.ofSeconds(8))
                .assertNext(results -> assertAll(
                    () -> assertEquals(1, results.size()),
                    () -> assertEquals("trickle-1", results.get(0).serviceId())
                ))
                .expectComplete()
                .verify(Duration.ofSeconds(5));
        }

    }

    @Nested
    class GivenServicesThatAnswerInDifferentWays {

        @Test
        void thenTheOneThatAnswersForItselfComesFirst() {
            registered(
                service("certificates", "Certificates", "The certificate service"),
                service("security", "Security Service", "Handles credentials")
            );
            when(apiDocCache.defaultApiDoc("security")).thenReturn(Mono.just(DOCUMENT_READ));
            when(apiDocCache.defaultApiDoc("certificates")).thenReturn(Mono.just(DOCUMENT_READ));

            List<SearchResult> results = underTest.search("certificates").block();

            assertAll(
                () -> assertEquals(2, results.size()),
                () -> assertEquals("certificates", results.get(0).serviceId(),
                    "a service that answers by what it registered is a surer answer than one buried in a document")
            );
        }

    }

}
