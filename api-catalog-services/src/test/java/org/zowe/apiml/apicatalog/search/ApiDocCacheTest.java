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
import reactor.core.publisher.Mono;

import java.util.List;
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
 * The API documents the Catalog has already retrieved.
 * <p>
 * Nothing on this path was cached, and the UI asks for the whole catalog twice a minute for every open tab: the
 * same document was fetched from the same service over and over. A failure is kept too, but only for a moment:
 * a search runs on every word a user types, and asking a service that is not answering over each of them would
 * make the search wait for that service every time.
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

}
