/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

/**
 * What a service can be found by.
 *
 * The search used to read the title alone, so a service could not be found by the id it is registered under or by
 * what its description says - and those are what the catalog answer carries for every service.
 *
 * The endpoints are searched too, where the document is in hand. On the dashboard it is not: the Catalog fills in
 * the API document of a service only in the answers for one container and for one service, not in the list the
 * dashboard polls, so a search for a path or for what an operation does can only be answered where the document
 * has already been fetched. Searching the endpoints of every service belongs on the side that holds them, next to
 * the cache that would keep them, rather than in a browser that would have to fetch them all to type a word.
 */

/**
 * The searchable text of a service, built once and kept until its document changes.
 *
 * Building it means parsing the API document, which runs to hundreds of kilobytes, and the search runs on every
 * keystroke: the text is therefore cached per service. The length of the document is enough to tell one from the
 * next here - a document that changes keeps its own entry only while it is byte for byte as long as it was, and
 * the cost of being wrong is a search that reads a document one poll out of date.
 */
const indexed = new Map();

function operationsText(apiDoc) {
    let document;
    try {
        document = JSON.parse(apiDoc);
    } catch {
        // Not a document this can read: the service is still searchable by what the registration says about it.
        return '';
    }

    const paths = document?.paths ?? {};
    const operations = Object.entries(paths).flatMap(([path, methods]) => [
        path,
        ...Object.values(methods ?? {})
            .filter((operation) => operation && typeof operation === 'object')
            .flatMap((operation) => [
                operation.summary,
                // What an operation does is often said here and not in the summary: the Catalog's own document
                // says 'Returns the API documentation for a specific service...' in the description alone.
                operation.description,
                operation.operationId,
                ...(operation.tags ?? []),
            ]),
    ]);

    const tags = (document?.tags ?? []).flatMap((tag) => [tag?.name, tag?.description]);

    return [document?.info?.title, document?.info?.description, ...tags, ...operations].filter(Boolean).join(' ');
}

export function searchableText(service) {
    if (!service) {
        return '';
    }

    const fingerprint = service.apiDoc?.length ?? 0;
    const known = indexed.get(service.serviceId);
    if (known && known.fingerprint === fingerprint) {
        return known.text;
    }

    const text = [service.title, service.serviceId, service.description, operationsText(service.apiDoc ?? '')]
        .filter(Boolean)
        .join(' ')
        .toLowerCase();

    indexed.set(service.serviceId, { fingerprint, text });
    return text;
}

/**
 * Whether a service answers to what was typed. Several words all have to be found, in any order, so that
 * 'gateway auth' finds the service whose description and endpoints hold both.
 *
 * @param criteria what the user typed
 * @param service  the service to test
 */
export function serviceMatches(criteria, service) {
    const words = (criteria ?? '').trim().toLowerCase().split(/\s+/).filter(Boolean);
    if (words.length === 0) {
        return true;
    }

    const text = searchableText(service);
    return words.every((word) => text.includes(word));
}

export function searchTextMatches(criteria, text) {
    const query = (criteria ?? '').trim().toLowerCase();
    const candidate = (text ?? '').toLowerCase();
    return query.length > 0 && query.split(/\s+/).every((word) => candidate.includes(word));
}

export function operationMatchScore(criteria, operation) {
    if (searchTextMatches(criteria, operation.path)) return 2;
    return searchTextMatches(criteria, operation.summary) ? 1 : 0;
}

export function rankOperations(criteria, operations = []) {
    return [...operations].sort((a, b) => operationMatchScore(criteria, b) - operationMatchScore(criteria, a));
}

/** Forgets what has been indexed. For tests, and for a catalog that was reloaded from scratch. */
export function forgetIndexedServices() {
    indexed.clear();
}
