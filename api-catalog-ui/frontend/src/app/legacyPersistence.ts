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
 * The retired Redux store was persisted with `redux-persist` under the store key `root`
 * (`persist:root`) in the tab's session storage. Neither the store nor its persistence exists any
 * more, but a tab that loaded an earlier bundle and then reloads still carries that snapshot of the
 * previous user's state. The first page load removes it.
 *
 * Only this Catalog-owned key in session storage is removed. Everything else in origin storage
 * (other keys, other applications, local storage) is left untouched.
 */
export const LEGACY_PERSIST_KEY = 'persist:root';

function removeLegacyKey(readStorage: () => Storage): void {
    let storage: Storage | null = null;
    try {
        storage = readStorage();
    } catch {
        // Storage access can be refused by the browser (blocked cookies/storage); there is nothing to clear.
        return;
    }
    try {
        storage.removeItem(LEGACY_PERSIST_KEY);
    } catch {
        // A storage object that refuses the removal has nothing this page could clear either.
    }
}

export function clearLegacyCatalogPersistence(): void {
    removeLegacyKey(() => window.sessionStorage);
}
