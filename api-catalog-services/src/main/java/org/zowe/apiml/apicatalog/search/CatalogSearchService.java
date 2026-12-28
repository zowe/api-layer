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

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.zowe.apiml.apicatalog.model.APIContainer;
import org.zowe.apiml.apicatalog.model.APIService;
import org.zowe.apiml.apicatalog.swagger.ContainerService;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Finds a service by anything it says about itself, including the endpoints it offers.
 * <p>
 * Someone looking for an API knows a path, or what an operation does - rarely the title of the service that happens
 * to offer it. The browser cannot answer that: the catalog it is given holds what each service registered and not
 * its API document, and fetching every document to answer a keystroke would ask every service in the installation
 * for one. The documents pass through here anyway, so the search belongs here, over what the cache beside it holds.
 * <p>
 * A search runs on every word a user types, so it reads what the cache kept of each document rather than the
 * documents themselves: the paths and the operations are read once, when the document is retrieved.
 * <p>
 * A search answers within a deadline of its own: a service whose document has not arrived by then is left out of the
 * answer rather than holding every other result back, and the services already known to answer by what they
 * registered are always in it.
 */
@Slf4j
@Service
public class CatalogSearchService {

    private static final int DOCUMENTS_AT_ONCE = 8;

    private final ContainerService containerService;
    private final ApiDocCache apiDocCache;
    private final int maximumResults;
    private final int maximumOperationsPerService;
    private final Duration searchTimeout;

    public CatalogSearchService(
        ContainerService containerService,
        ApiDocCache apiDocCache,
        @Value("${apiml.catalog.search.maximumResults:50}") int maximumResults,
        @Value("${apiml.catalog.search.maximumOperationsPerService:10}") int maximumOperationsPerService,
        @Value("${apiml.catalog.search.timeoutSeconds:8}") long timeoutSeconds
    ) {
        this.containerService = containerService;
        this.apiDocCache = apiDocCache;
        this.maximumResults = maximumResults;
        this.maximumOperationsPerService = maximumOperationsPerService;
        this.searchTimeout = Duration.ofSeconds(timeoutSeconds);
    }

    /**
     * The services that answer to what was typed.
     * <p>
     * Every word has to be found, in any order, so that 'certificate upload' answers for the operation that
     * uploads one. A service answers either for what it registered - its id, its title, its description - or for
     * one of its operations, and those are listed with it so that the answer says why it is there.
     *
     * @param query what the user typed
     * @return the services that match, those matching by what they registered first
     */
    public Mono<List<SearchResult>> search(String query) {
        List<String> words = words(query);
        if (words.isEmpty()) {
            return Mono.just(List.of());
        }

        // What a service registered is known without asking it anything, so those services answer at once and do not
        // wait behind the documents of the others.
        List<SearchResult> answeredByRegistration = new ArrayList<>();
        List<APIService> answeredByDocument = new ArrayList<>();
        for (APIService service : services()) {
            if (matches(registrationTextOf(service), words)) {
                answeredByRegistration.add(new SearchResult(service.getServiceId(), service.getTitle(), List.of()));
            } else {
                answeredByDocument.add(service);
            }
        }

        return Flux.fromIterable(answeredByDocument)
            .flatMap(service -> resultFromDocument(service, words), DOCUMENTS_AT_ONCE)
            // take(Duration) closes the whole search at the deadline. timeout(Duration) would only bound the wait
            // between two documents, so documents arriving just inside it could stretch a search well past it.
            // The documents still being retrieved when the deadline passes are not lost: their retrieval belongs
            // to the cache and the next search finds them there.
            .take(searchTimeout)
            .collectList()
            .map(fromDocuments -> {
                List<SearchResult> results = new ArrayList<>(answeredByRegistration);
                results.addAll(fromDocuments);
                // A service that answers for itself is a surer answer than one that answers for an operation
                // buried in its document, so it is offered first.
                results.sort(Comparator.comparing((SearchResult result) -> result.operations().isEmpty() ? 0 : 1)
                    .thenComparing(SearchResult::serviceId));
                return results.stream().limit(maximumResults).toList();
            });
    }

    private Mono<SearchResult> resultFromDocument(APIService service, List<String> words) {
        return apiDocCache.defaultApiDoc(service.getServiceId())
            .map(document -> matchingOperations(document, words))
            .filter(operations -> !operations.isEmpty())
            .map(operations -> new SearchResult(service.getServiceId(), service.getTitle(), operations));
    }

    /**
     * The operations of a document that answer to every word, with what they are for.
     */
    List<SearchResult.Operation> matchingOperations(ApiDocument document, List<String> words) {
        return document.operations().stream()
            .filter(operation -> matches(operation.searchableText(), words))
            .limit(maximumOperationsPerService)
            .map(operation -> new SearchResult.Operation(
                operation.path(),
                operation.method(),
                operation.summary().isEmpty() ? operation.description() : operation.summary()
            ))
            .toList();
    }

    private String registrationTextOf(APIService service) {
        return String.join(" ",
            Optional.ofNullable(service.getServiceId()).orElse(""),
            Optional.ofNullable(service.getTitle()).orElse(""),
            Optional.ofNullable(service.getDescription()).orElse(""),
            // What the tile that groups the service says: 'services which demonstrate how to make an API service
            // discoverable' is said there and by none of the services under it.
            Optional.ofNullable(service.getTileDescription()).orElse(""));
    }

    private boolean matches(String text, List<String> words) {
        String lowered = text.toLowerCase();
        return words.stream().allMatch(lowered::contains);
    }

    private List<String> words(String query) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        return List.of(query.trim().toLowerCase().split("\\s+"));
    }

    /**
     * Every registered service, once: a service can be in more than one container.
     */
    private Collection<APIService> services() {
        Map<String, APIService> byId = new LinkedHashMap<>();
        for (APIContainer container : containerService.getAllContainers()) {
            if (container.getServices() == null) {
                continue;
            }
            container.getServices().forEach(service -> byId.putIfAbsent(service.getServiceId(), service));
        }
        return byId.values();
    }

}
