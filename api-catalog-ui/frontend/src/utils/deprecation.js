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
 * The keys a path item may hold that are operations. Counting every other object-valued key instead
 * counted vendor extensions such as `x-...` as operations, which skewed the count they were meant to
 * be shown beside.
 */
const OPERATION_KEYS = new Set(['get', 'put', 'post', 'delete', 'options', 'head', 'patch', 'trace']);

/**
 * Count how many operations an API document marks as deprecated.
 *
 * Swagger UI styles a deprecated operation once it is expanded, but gives no indication at the top of
 * the page, so a consumer has to scroll the whole document to learn that what they are about to build
 * against is on its way out. This counts them up front.
 *
 * @param apiDoc the OpenAPI/Swagger document, as the JSON string the Catalog stores
 * @returns {{deprecated: number, total: number}|null} the counts, or null when there is nothing to read
 */
export default function countDeprecatedOperations(apiDoc) {
    if (typeof apiDoc !== 'string' || apiDoc.length === 0) {
        return null;
    }
    let parsed;
    try {
        parsed = JSON.parse(apiDoc);
    } catch {
        // An unparsable document is Swagger UI's error to report, not ours.
        return null;
    }
    const paths = parsed?.paths;
    if (paths === null || typeof paths !== 'object') {
        return null;
    }
    let deprecated = 0;
    let total = 0;
    Object.values(paths).forEach((pathItem) => {
        if (pathItem === null || typeof pathItem !== 'object') {
            return;
        }
        Object.entries(pathItem).forEach(([key, operation]) => {
            if (!OPERATION_KEYS.has(key) || operation === null || typeof operation !== 'object') {
                return;
            }
            total += 1;
            if (operation.deprecated === true) {
                deprecated += 1;
            }
        });
    });
    if (total === 0) {
        return null;
    }
    return { deprecated, total };
}
