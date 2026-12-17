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
import org.zowe.apiml.apicatalog.exceptions.ApiDocNotFoundException;
import org.zowe.apiml.apicatalog.swagger.ApiDocService;
import reactor.core.publisher.Mono;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The API documents the Catalog has already retrieved.
 * <p>
 * Nothing on this path was cached, and the UI asks for the whole catalog twice a minute for every open tab: the
 * same document was fetched from the same service over and over.
 */
class ApiDocCacheTest {

    private ApiDocService apiDocService;
    private ApiDocCache underTest;

    @BeforeEach
    void setUp() {
        apiDocService = mock(ApiDocService.class);
        underTest = new ApiDocCache(apiDocService, 60, 100);
    }

    @Nested
    class GivenADocumentThatWasRetrieved {

        @BeforeEach
        void retrievedOnce() {
            when(apiDocService.retrieveDefaultApiDoc("service")).thenReturn(Mono.just("{}"));
            underTest.defaultApiDoc("service").block();
        }

        @Test
        void whenItIsAskedForAgain_thenTheServiceIsNotAskedAgain() {
            assertAll(
                () -> assertEquals("{}", underTest.defaultApiDoc("service").block()),
                () -> verify(apiDocService, times(1)).retrieveDefaultApiDoc("service")
            );
        }

        @Test
        void whenItIsForgotten_thenItIsRetrievedAgain() {
            underTest.clear();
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
        void thenItIsTriedAgainNextTime() {
            underTest.defaultApiDoc("down").block();
            underTest.defaultApiDoc("down").block();

            // Keeping a failure would leave a service that has recovered looking broken until the entry expired.
            verify(apiDocService, times(2)).retrieveDefaultApiDoc("down");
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
