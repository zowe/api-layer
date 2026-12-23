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

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.github.benmanes.caffeine.cache.Ticker;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.zowe.apiml.apicatalog.swagger.ApiDocService;
import reactor.core.publisher.Mono;

import java.util.concurrent.TimeUnit;

/**
 * The API documents the API Catalog has already retrieved, kept for a short while.
 * <p>
 * Nothing on this path was cached: the Catalog fetched the document of a service from the service itself every time
 * it was asked for one, and the UI asks for the whole catalog twice a minute, for every browser tab that is open.
 * An installation with a few dozen services and a handful of users spends hundreds of requests a minute asking
 * services to repeat a document that changes when somebody releases a new version, which is to say almost never.
 * <p>
 * A short time to live is enough to collapse that, and means nothing has to be invalidated when a service
 * re-registers: what is held is at most as old as the time to live, and corrects itself. A failure is kept for a
 * much shorter time than a document: long enough that the search does not ask a service that is down again over
 * every word a user types, short enough that a service that recovers is seen to have recovered without a wait.
 */
@Slf4j
@Component
public class ApiDocCache {

    private final ApiDocService apiDocService;
    private final Cache<String, Cached> documents;

    /**
     * What is held for a service: the document read for the search, or the fact that it could not be retrieved.
     */
    record Cached(ApiDocument document) {

        static Cached unavailable() {
            return new Cached(null);
        }

        boolean isUnavailable() {
            return document == null;
        }

    }

    @Autowired
    public ApiDocCache(
        ApiDocService apiDocService,
        @Value("${apiml.catalog.apiDoc.cache.ttlSeconds:60}") long ttlSeconds,
        @Value("${apiml.catalog.apiDoc.cache.failureTtlSeconds:5}") long failureTtlSeconds,
        @Value("${apiml.catalog.apiDoc.cache.maximumSize:200}") long maximumSize
    ) {
        this(apiDocService, ttlSeconds, failureTtlSeconds, maximumSize, Ticker.systemTicker());
    }

    ApiDocCache(
        ApiDocService apiDocService,
        long ttlSeconds,
        long failureTtlSeconds,
        long maximumSize,
        Ticker ticker
    ) {
        this.apiDocService = apiDocService;
        this.documents = Caffeine.newBuilder()
            .maximumSize(maximumSize)
            .ticker(ticker)
            .expireAfter(new Expiry<String, Cached>() {

                @Override
                public long expireAfterCreate(String key, Cached value, long currentTime) {
                    return TimeUnit.SECONDS.toNanos(value.isUnavailable() ? failureTtlSeconds : ttlSeconds);
                }

                @Override
                public long expireAfterUpdate(String key, Cached value, long currentTime, long currentDuration) {
                    return expireAfterCreate(key, value, currentTime);
                }

                @Override
                public long expireAfterRead(String key, Cached value, long currentTime, long currentDuration) {
                    return currentDuration;
                }

            })
            .build();
        log.debug(
            "API documents are kept for {}s, up to {} of them; a failure is kept for {}s",
            ttlSeconds, maximumSize, failureTtlSeconds
        );
    }

    /**
     * The operations of the default API document of a service, from here where it was retrieved recently.
     *
     * @param serviceId the service whose document is wanted
     * @return the document read for the search, or an empty Mono where it could not be retrieved
     */
    public Mono<ApiDocument> defaultApiDoc(String serviceId) {
        Cached kept = documents.getIfPresent(serviceId);
        if (kept != null) {
            return kept.isUnavailable() ? Mono.empty() : Mono.just(kept.document());
        }

        return Mono.defer(() -> apiDocService.retrieveDefaultApiDoc(serviceId))
            .map(document -> {
                ApiDocument read = ApiDocument.read(document);
                documents.put(serviceId, new Cached(read));
                return read;
            })
            .onErrorResume(error -> {
                // Asking for a document is how the Catalog finds out that a service is not answering, and that is
                // reported where the user asked for that service. Here it only means there is nothing to search, and
                // remembering it for a moment keeps a search from asking a failing service over every keystroke.
                log.debug("No API document to search for service '{}'", serviceId, error);
                documents.put(serviceId, Cached.unavailable());
                return Mono.empty();
            });
    }

    /** Forgets what is held, so that the next request retrieves it again. */
    public void clear() {
        documents.invalidateAll();
    }

}
