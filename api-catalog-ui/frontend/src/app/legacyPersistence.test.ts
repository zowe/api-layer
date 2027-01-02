/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { clearLegacyCatalogPersistence, LEGACY_PERSIST_KEY } from './legacyPersistence';

describe('clearLegacyCatalogPersistence', () => {
    beforeEach(() => {
        window.sessionStorage.clear();
        window.localStorage.clear();
    });

    it('removes the persisted state of the retired Redux store from the tab', () => {
        // Shape written by redux-persist for the Catalog store: `{"authenticationReducer":{...}}`.
        window.sessionStorage.setItem(
            LEGACY_PERSIST_KEY,
            JSON.stringify({ authenticationReducer: { user: 'jdoe', sessionOn: true } })
        );

        clearLegacyCatalogPersistence();

        expect(window.sessionStorage.getItem(LEGACY_PERSIST_KEY)).toBeNull();
        expect(window.sessionStorage.length).toEqual(0);
    });

    it('keeps unrelated session and local storage of the origin', () => {
        window.sessionStorage.setItem(LEGACY_PERSIST_KEY, '{"authenticationReducer":{}}');
        window.sessionStorage.setItem('unrelated-session-key', 'keep-me');
        window.localStorage.setItem('unrelated-local-key', 'keep-me-too');
        window.localStorage.setItem(LEGACY_PERSIST_KEY, 'another-application-state');

        clearLegacyCatalogPersistence();

        expect(window.sessionStorage.getItem(LEGACY_PERSIST_KEY)).toBeNull();
        expect(window.sessionStorage.getItem('unrelated-session-key')).toEqual('keep-me');
        expect(window.localStorage.getItem('unrelated-local-key')).toEqual('keep-me-too');
        expect(window.localStorage.getItem(LEGACY_PERSIST_KEY)).toEqual('another-application-state');
    });

    it('is harmless when nothing was persisted', () => {
        expect(() => clearLegacyCatalogPersistence()).not.toThrow();
        expect(window.sessionStorage.length).toEqual(0);
    });

    it('does not fail when the browser refuses storage access', () => {
        const original = Object.getOwnPropertyDescriptor(window, 'sessionStorage');
        Object.defineProperty(window, 'sessionStorage', {
            configurable: true,
            get() {
                throw new Error('SecurityError: storage access is denied');
            },
        });
        try {
            expect(() => clearLegacyCatalogPersistence()).not.toThrow();
        } finally {
            if (original) {
                Object.defineProperty(window, 'sessionStorage', original);
            }
        }
    });
});
