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
 * What an operation says about itself, as one lowercase text.
 *
 * The same text the Catalog searches on the server: every word has to be found, in any order, in what the
 * operation is called, where it lives, what it does and what it is tagged with. The filter box of Swagger UI is
 * seeded with the words a service was found by, so it has to keep exactly the operations the search matched - a
 * phrase matched as one contiguous string would hide the ones whose words are spread over the fields.
 *
 * @param entry one operation of the document: its path, its method and its operation object
 * @returns {string} the searchable text of the operation
 */
function searchableText(entry) {
    const { path, operation = {} } = entry ?? {};
    return [path, operation.summary, operation.description, operation.operationId, ...(operation.tags ?? [])]
        .filter(Boolean)
        .join(' ')
        .toLowerCase();
}

/**
 * Extend the filter by allowing to search not only by tags, but also by path, description, summary and
 * operationId. Every word of the phrase has to be found, in any order, and the search is case-insensitive.
 * @param phrase the search input
 * @param taggedOps the API doc
 * @param system the system
 * @returns {*} the filtered API operation
 */
export function extendFilter(phrase, taggedOps, system) {
    const words = `${phrase ?? ''}`.trim().toLowerCase().split(/\s+/).filter(Boolean);
    const normalTaggedOps = JSON.parse(JSON.stringify(taggedOps));
    Object.keys(normalTaggedOps).forEach((tagObj) => {
        const { operations } = normalTaggedOps[tagObj];
        const kept = operations.filter((entry) => {
            const text = searchableText(entry);
            return words.every((word) => text.includes(word));
        });
        if (kept.length === 0) {
            delete normalTaggedOps[tagObj];
        } else {
            normalTaggedOps[tagObj].operations = kept;
        }
    });
    return system.Im.fromJS(normalTaggedOps);
}

/**
 * Whether any operation of an API document answers to what was typed.
 *
 * The filter box of Swagger UI is seeded with the words a service was found by, and a filter that matches nothing
 * empties the document: a service is often found by what it registered - its name, its description - and those
 * words need not be in any of its operations. The words therefore seed the filter only where the document answers
 * them, and the whole document is shown where they do not.
 *
 * @param phrase what the user typed
 * @param document the API document, as the Catalog retrieved it
 * @returns {boolean} whether at least one operation of the document matches every word
 */
export function documentMatches(phrase, document) {
    const words = `${phrase ?? ''}`.trim().toLowerCase().split(/\s+/).filter(Boolean);
    if (words.length === 0 || !document) {
        return false;
    }

    let spec;
    try {
        spec = JSON.parse(document);
    } catch {
        return false;
    }

    return Object.entries(spec?.paths ?? {}).some(([path, methods]) =>
        Object.values(methods ?? {}).some((operation) => {
            if (!operation || typeof operation !== 'object') {
                return false;
            }
            const text = searchableText({ path, operation });
            return words.every((word) => text.includes(word));
        })
    );
}

/**
 * Custom Plugin which extends the SwaggerUI filter functionality to filter APIs by path, summary, description,
 * operationId and tags
 */
export const AdvancedFilterPlugin = function (system) {
    return {
        fn: {
            opsFilter: (taggedOps, phrase) => extendFilter(phrase, taggedOps, system),
        },
    };
};
