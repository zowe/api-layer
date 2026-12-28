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

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.github.benmanes.caffeine.cache.Ticker;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.zowe.apiml.apicatalog.swagger.ApiDocService;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * The API documents the Catalog search reads, kept for a short while between searches.
 * <p>
 * The search is the only caller: on every debounced query it fans out to every registered service, because the
 * catalog the browser is given holds what each service registered and not the endpoints it offers. Asking every
 * service for its document on every query would multiply that fan-out by the number of words a user types and by
 * the number of users searching at the same time, over documents that change when somebody releases a new version,
 * which is to say almost never.
 * <p>
 * A short time to live is enough to collapse that, and means nothing has to be invalidated when a service
 * re-registers: what is held is at most as old as the time to live, and corrects itself. A failure is kept for a
 * longer time than the wait for the document it replaces: long enough that a search does not ask a service that is
 * down again over every word a user types, short enough that a service that recovers is seen to have recovered
 * without a wait.
 * <p>
 * A search asks every registered service at once and a document takes a round trip to arrive, so two searches for
 * the same service overlap easily: while one is still waiting, another asks for the same document. A retrieval is
 * therefore shared - the second asker waits for the answer the first one is already waiting for - and bounded in
 * time, so that a service that accepts the connection and then says nothing costs the search a moment rather than as
 * long as the service cares to take. The retrieval belongs to the cache rather than to the search that started it:
 * a search cancelled mid-flight, because the user typed the next letter, does not take the retrieval down with it,
 * and every other search waiting for the same document is still answered.
 */
@Slf4j
@Component
public class ApiDocCache {

    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(5);

    private final ApiDocService apiDocService;
    private final AsyncCache<String, Cached> documents;
    private final Duration timeout;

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
        @Value("${apiml.catalog.search.cache.ttlSeconds:60}") long ttlSeconds,
        @Value("${apiml.catalog.search.cache.failureTtlSeconds:30}") long failureTtlSeconds,
        @Value("${apiml.catalog.search.cache.timeoutSeconds:5}") long timeoutSeconds,
        @Value("${apiml.catalog.search.cache.maximumSize:200}") long maximumSize
    ) {
        this(
            apiDocService, ttlSeconds, failureTtlSeconds, maximumSize,
            Duration.ofSeconds(timeoutSeconds), Ticker.systemTicker()
        );
    }

    ApiDocCache(
        ApiDocService apiDocService,
        long ttlSeconds,
        long failureTtlSeconds,
        long maximumSize,
        Ticker ticker
    ) {
        this(apiDocService, ttlSeconds, failureTtlSeconds, maximumSize, DEFAULT_TIMEOUT, ticker);
    }

    ApiDocCache(
        ApiDocService apiDocService,
        long ttlSeconds,
        long failureTtlSeconds,
        long maximumSize,
        Duration timeout,
        Ticker ticker
    ) {
        this.apiDocService = apiDocService;
        this.timeout = timeout;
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
            .buildAsync();
        log.debug(
            "API documents are kept for {}s, up to {} of them; a failure is kept for {}s and a retrieval waits {}s",
            ttlSeconds, maximumSize, failureTtlSeconds, timeout.toSeconds()
        );
    }

    /**
     * The operations of the default API document of a service, from here where it was retrieved recently.
     *
     * @param serviceId the service whose document is wanted
     * @return the document read for the search, or an empty Mono where it could not be retrieved
     */
    public Mono<ApiDocument> defaultApiDoc(String serviceId) {
        // Nothing is asked of a service until somebody is waiting for the answer: the returned Mono only reaches the
        // cache, and through it the service, when it is subscribed to.
        return Mono.defer(() -> {
            CompletableFuture<Cached> document = documents.get(serviceId, (key, executor) -> retrieve(key));
            // Each asker waits for its own copy of the answer. A search cancelled mid-flight - the user typed the
            // next letter - cancels that copy, never the retrieval: the retrieval belongs to the cache, runs on to
            // its timeout or the document it is waiting for, and answers every other search waiting for it.
            return Mono.fromFuture(document::copy);
        }).flatMap(this::answerOf);
    }

    /**
     * Starts the retrieval of a document, if nobody has started one for that service already.
     * <p>
     * The cache is asked for the future this returns and holds it until the retrieval completes, so the retrieval
     * is not bound to any subscriber and a failed or late document is kept like a retrieved one.
     */
    private CompletableFuture<Cached> retrieve(String serviceId) {
        CompletableFuture<Cached> answer = new CompletableFuture<>();
        Mono.defer(() -> apiDocService.retrieveDefaultApiDoc(serviceId))
            .timeout(timeout)
            .map(document -> new Cached(ApiDocument.read(document)))
            .defaultIfEmpty(Cached.unavailable())
            .onErrorResume(error -> {
                // Asking for a document is how the Catalog finds out that a service is not answering, and that
                // is reported where the user asked for that service. Here it only means there is nothing to
                // search, and remembering it for a moment keeps a search from asking a failing service over
                // every keystroke.
                log.debug("No API document to search for service '{}'", serviceId, error);
                return Mono.just(Cached.unavailable());
            })
            .subscribe(answer::complete, error -> answer.complete(Cached.unavailable()));
        return answer;
    }

    private Mono<ApiDocument> answerOf(Cached kept) {
        return kept.isUnavailable() ? Mono.empty() : Mono.just(kept.document());
    }

    /** Forgets what is held, so that the next request retrieves it again. */
    public void clear() {
        documents.synchronous().invalidateAll();
    }

}
