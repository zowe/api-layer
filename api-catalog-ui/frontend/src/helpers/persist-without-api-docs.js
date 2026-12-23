/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import { createTransform } from 'redux-persist';

const DOCUMENT_FIELDS = new Set(['apiDoc', 'apiDocs']);

/**
 * Returns the value without the API documents it carries, at any depth.
 *
 * @param value a slice of the store, or any part of one
 * @returns the same shape, with the API documents left out
 */
export function withoutApiDocuments(value) {
    if (Array.isArray(value)) {
        return value.map(withoutApiDocuments);
    }
    if (value === null || typeof value !== 'object') {
        return value;
    }
    return Object.fromEntries(
        Object.entries(value)
            .filter(([key]) => !DOCUMENT_FIELDS.has(key))
            .map(([key, nested]) => [key, withoutApiDocuments(nested)])
    );
}

/**
 * Keeps the API documents out of the persisted store.
 * <p>
 * The Catalog embeds the API document of every service in the answer it gives for the catalog, and the store is
 * written to session storage whenever it changes - which is on every poll, twice a minute, and on every action in
 * between. A document runs from a few kilobytes to several hundred, so an installation with a few dozen services
 * serialises megabytes over and over, and can reach the quota of the storage, after which nothing is persisted at
 * all.
 * <p>
 * What persisting buys is the first paint after a reload, and that is kept: the catalog, its tiles and the service
 * on screen are all still there. The documents are the one part that is fetched again as soon as the page asks for
 * it, so they are the one part not worth writing down.
 */
const persistWithoutApiDocuments = createTransform(
    (inboundState) => withoutApiDocuments(inboundState),
    (outboundState) => outboundState
);

export default persistWithoutApiDocuments;
