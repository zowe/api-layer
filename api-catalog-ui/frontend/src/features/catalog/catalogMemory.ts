/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { catalogPath } from '../../app/routes';

/**
 * The last Catalog search lived in the URL fragment. The fragment is not part of the router
 * history entry once the service page is open, so the back link of the service details keeps
 * the last catalog filters in memory for this page load; nothing is persisted.
 */
let lastCatalogSearch = '';

export function rememberCatalogSearch(search: string): void {
    if (search === '') {
        lastCatalogSearch = '';
        return;
    }
    lastCatalogSearch = search.startsWith('?') ? search : `?${search}`;
}

/** Where the service details "Back to catalog" link points; restores the last filters of this page load. */
export function catalogReturnPath(): string {
    return `${catalogPath()}${lastCatalogSearch}`;
}

export function resetCatalogMemory(): void {
    lastCatalogSearch = '';
}
