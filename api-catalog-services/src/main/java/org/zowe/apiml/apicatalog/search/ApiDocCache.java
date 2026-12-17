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
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.zowe.apiml.apicatalog.swagger.ApiDocService;
import reactor.core.publisher.Mono;

import java.time.Duration;

/**
 * The API documents the API Catalog has already retrieved, kept for a short while.
 * <p>
 * Nothing on this path was cached: the Catalog fetched the document of a service from the service itself every time
 * it was asked for one, and the UI asks for the whole catalog twice a minute, for every browser tab that is open.
 * An installation with a few dozen services and a handful of users spends hundreds of requests a minute asking
 * services to repeat a document that changes when somebody releases a new version, which is to say almost never.
 * <p>
 * A short time to live is enough to collapse that, and means nothing has to be invalidated when a service
 * re-registers: what is held is at most as old as the time to live, and corrects itself. A failure is never kept,
 * so a service that recovers is seen to have recovered on the next request rather than at the end of a period.
 */
@Slf4j
@Component
public class ApiDocCache {

    private final ApiDocService apiDocService;
    private final Cache<String, String> documents;

    public ApiDocCache(
        ApiDocService apiDocService,
        @Value("${apiml.catalog.apiDoc.cache.ttlSeconds:60}") long ttlSeconds,
        @Value("${apiml.catalog.apiDoc.cache.maximumSize:200}") long maximumSize
    ) {
        this.apiDocService = apiDocService;
        this.documents = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofSeconds(ttlSeconds))
            .maximumSize(maximumSize)
            .build();
        log.debug("API documents are kept for {}s, up to {} of them", ttlSeconds, maximumSize);
    }

    /**
     * The default API document of a service, from here where it was retrieved recently.
     *
     * @param serviceId the service whose document is wanted
     * @return the document, or an empty Mono where it could not be retrieved
     */
    public Mono<String> defaultApiDoc(String serviceId) {
        String kept = documents.getIfPresent(serviceId);
        if (kept != null) {
            return Mono.just(kept);
        }

        return Mono.defer(() -> apiDocService.retrieveDefaultApiDoc(serviceId))
            .doOnNext(document -> documents.put(serviceId, document))
            .onErrorResume(error -> {
                // Asking for a document is how the Catalog finds out that a service is not answering, and that is
                // reported where the user asked for that service. Here it only means there is nothing to search.
                log.debug("No API document to search for service '{}'", serviceId, error);
                return Mono.empty();
            });
    }

    /** Forgets what is held, so that the next request retrieves it again. */
    public void clear() {
        documents.invalidateAll();
    }
}
