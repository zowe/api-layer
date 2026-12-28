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

import com.github.benmanes.caffeine.cache.Ticker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.apicatalog.exceptions.ApiDocNotFoundException;
import org.zowe.apiml.apicatalog.swagger.ApiDocService;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The API documents the search reads.
 * <p>
 * A search fans out to every registered service on every word a user types, so the document of a service is kept
 * once retrieved rather than asked for again on the next word. A failure is kept too, longer than the wait for a
 * document: asking a service that is not answering over each word would make every search wait for that service.
 */
class ApiDocCacheTest {

    private static final String DOCUMENT = """
        {
          "paths": {
            "/api/v1/greeting": {
              "get": { "summary": "Returns a greeting" }
            }
          }
        }
        """;

    private ApiDocService apiDocService;
    private AtomicLong now;
    private ApiDocCache underTest;

    @BeforeEach
    void setUp() {
        apiDocService = mock(ApiDocService.class);
        now = new AtomicLong();
        Ticker ticker = now::get;
        underTest = new ApiDocCache(apiDocService, 60, 5, 100, ticker);
    }

    private void elapse(long seconds) {
        now.addAndGet(TimeUnit.SECONDS.toNanos(seconds));
    }

    @Nested
    class GivenADocumentThatWasRetrieved {

        @BeforeEach
        void retrievedOnce() {
            when(apiDocService.retrieveDefaultApiDoc("service")).thenReturn(Mono.just(DOCUMENT));
            underTest.defaultApiDoc("service").block();
        }

        @Test
        void whenItIsAskedForAgain_thenTheServiceIsNotAskedAgain() {
            ApiDocument kept = underTest.defaultApiDoc("service").block();

            assertAll(
                () -> assertEquals("Returns a greeting", kept.operations().get(0).summary()),
                () -> verify(apiDocService, times(1)).retrieveDefaultApiDoc("service")
            );
        }

        @Test
        void whenItIsForgotten_thenItIsRetrievedAgain() {
            underTest.clear();
            underTest.defaultApiDoc("service").block();

            verify(apiDocService, times(2)).retrieveDefaultApiDoc("service");
        }

        @Test
        void whenItIsKeptPastItsTime_thenItIsRetrievedAgain() {
            elapse(61);
            underTest.defaultApiDoc("service").block();

            verify(apiDocService, times(2)).retrieveDefaultApiDoc("service");
        }

    }

    @Nested
    class GivenADocumentThatCouldNotBeRetrieved {

        @BeforeEach
        void failing() {
            when(apiDocService.retrieveDefaultApiDoc("down"))
                .thenReturn(Mono.error(new ApiDocNotFoundException("the service is not answering")));
        }

        @Test
        void thenNothingIsAnswered() {
            assertNull(underTest.defaultApiDoc("down").block(),
                "there is nothing to search, and the failure is reported where the user asked for that service");
        }

        @Test
        void whenItIsAskedForAgain_thenTheServiceIsNotAskedAgainYet() {
            underTest.defaultApiDoc("down").block();
            underTest.defaultApiDoc("down").block();

            // A search asks for the document on every word the user types; a service that is not answering would
            // otherwise be asked again on each of them.
            verify(apiDocService, times(1)).retrieveDefaultApiDoc("down");
        }

        @Test
        void whenTheFailureIsNoLongerFresh_thenItIsTriedAgain() {
            underTest.defaultApiDoc("down").block();
            elapse(6);
            underTest.defaultApiDoc("down").block();

            verify(apiDocService, times(2)).retrieveDefaultApiDoc("down");
        }

        @Test
        void whenTheServiceRecovers_thenItIsSeenToHaveRecoveredOnceTheFailureIsNoLongerFresh() {
            underTest.defaultApiDoc("down").block();
            when(apiDocService.retrieveDefaultApiDoc("down")).thenReturn(Mono.just(DOCUMENT));
            elapse(6);

            ApiDocument document = underTest.defaultApiDoc("down").block();

            assertAll(
                () -> assertEquals(1, document.operations().size()),
                () -> assertEquals("get", document.operations().get(0).method())
            );
        }

    }

    @Nested
    class GivenADocumentThatCouldNotBeRead {

        @Test
        void thenItIsKeptWithNoOperations() {
            when(apiDocService.retrieveDefaultApiDoc("service")).thenReturn(Mono.just("<html>not a document</html>"));

            ApiDocument document = underTest.defaultApiDoc("service").block();

            assertAll(
                () -> assertTrue(document.operations().isEmpty()),
                () -> assertEquals(List.of(), document.operations())
            );
        }

    }

    @Nested
    class GivenARetrievalThatThrowsBeforeItIsSubscribed {

        @Test
        void thenNothingIsAnswered() {
            // The instance lookup happens before the Mono is returned, so a service that is not registered throws
            // here rather than signalling an error.
            when(apiDocService.retrieveDefaultApiDoc("ghost"))
                .thenThrow(new ApiDocNotFoundException("no instance of this service is registered"));

            assertNull(underTest.defaultApiDoc("ghost").block());
        }

    }

    @Nested
    class GivenTwoSearchesThatWantTheSameDocument {

        private Sinks.One<String> document;

        @BeforeEach
        void nothingArrivedYet() {
            document = Sinks.one();
            when(apiDocService.retrieveDefaultApiDoc("service")).thenReturn(document.asMono());
        }

        @Test
        void thenTheServiceIsAskedOnceAndBothAreAnswered() throws Exception {
            // A search asks every registered service for its document at once, and the answer takes a round trip:
            // a second search arrives while the first one is still waiting for the same service.
            CompletableFuture<ApiDocument> first = underTest.defaultApiDoc("service").toFuture();
            CompletableFuture<ApiDocument> second = underTest.defaultApiDoc("service").toFuture();

            document.tryEmitValue(DOCUMENT);

            assertAll(
                () -> assertEquals("Returns a greeting", first.get(5, TimeUnit.SECONDS).operations().get(0).summary()),
                () -> assertEquals("Returns a greeting", second.get(5, TimeUnit.SECONDS).operations().get(0).summary()),
                () -> verify(apiDocService, times(1)).retrieveDefaultApiDoc("service")
            );
        }

        @Test
        void whenTheRetrievalFails_thenBothAreLeftWithNothingAndTheFailureIsKept() throws Exception {
            CompletableFuture<ApiDocument> first = underTest.defaultApiDoc("service").toFuture();
            CompletableFuture<ApiDocument> second = underTest.defaultApiDoc("service").toFuture();

            document.tryEmitError(new ApiDocNotFoundException("the service is not answering"));

            assertAll(
                () -> assertNull(first.get(5, TimeUnit.SECONDS)),
                () -> assertNull(second.get(5, TimeUnit.SECONDS))
            );
            assertNull(underTest.defaultApiDoc("service").block());
            verify(apiDocService, times(1)).retrieveDefaultApiDoc("service");
        }

        @Test
        void whenTheSearchThatAskedFirstGoesAway_thenTheOneWaitingIsStillAnswered() throws Exception {
            Disposable first = underTest.defaultApiDoc("service").subscribe();
            CompletableFuture<ApiDocument> waiting = underTest.defaultApiDoc("service").toFuture();

            first.dispose();
            document.tryEmitValue(DOCUMENT);

            assertEquals("Returns a greeting", waiting.get(5, TimeUnit.SECONDS).operations().get(0).summary(),
                "the retrieval belongs to the cache, not to the search that happened to ask first");
        }

        @Test
        void whenTheSearchThatAskedFirstGoesAway_thenTheDocumentIsStillKept() throws Exception {
            Disposable first = underTest.defaultApiDoc("service").subscribe();
            first.dispose();
            document.tryEmitValue(DOCUMENT);

            ApiDocument kept = underTest.defaultApiDoc("service").block(Duration.ofSeconds(5));

            assertAll(
                () -> assertEquals("Returns a greeting", kept.operations().get(0).summary()),
                () -> verify(apiDocService, times(1)).retrieveDefaultApiDoc("service")
            );
        }

        @Test
        void whenNobodyWaitsForTheAnswer_thenTheNextSearchIsAnswered() throws Exception {
            underTest.defaultApiDoc("service"); // built and never subscribed to
            CompletableFuture<ApiDocument> answer = underTest.defaultApiDoc("service").toFuture();

            document.tryEmitValue(DOCUMENT);

            assertAll(
                () -> assertEquals("Returns a greeting", answer.get(5, TimeUnit.SECONDS).operations().get(0).summary()),
                () -> verify(apiDocService, times(1)).retrieveDefaultApiDoc("service")
            );
        }

    }

    @Nested
    class GivenAServiceThatAcceptsTheConnectionAndThenSaysNothing {

        private ApiDocCache withShortPatience;

        @BeforeEach
        void neverAnswering() {
            when(apiDocService.retrieveDefaultApiDoc("silent")).thenReturn(Mono.never());
            withShortPatience = new ApiDocCache(apiDocService, 60, 5, 100, Duration.ofMillis(50), now::get);
        }

        @Test
        void thenTheSearchIsAnsweredWithoutThatService() {
            assertNull(withShortPatience.defaultApiDoc("silent").block());
        }

        @Test
        void thenTheServiceIsNotAskedAgainOnTheNextWordTyped() {
            withShortPatience.defaultApiDoc("silent").block();
            withShortPatience.defaultApiDoc("silent").block();

            verify(apiDocService, times(1)).retrieveDefaultApiDoc("silent");
        }

    }

}
