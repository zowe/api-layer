/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import {
    DEFAULT_DESTINATION,
    DESTINATION_STORAGE_KEY,
    clearDestination,
    consumeDestination,
    isInternalDestination,
    peekDestination,
    rememberDestination,
    resolveDestination,
} from './destination';

describe('internal sign-in destination', () => {
    beforeEach(() => {
        window.sessionStorage.clear();
    });

    it('accepts the protected routes of this application with their query values', () => {
        expect(isInternalDestination('/catalog')).toBe(true);
        expect(isInternalDestination('/catalog?q=cache&status=UP&sso=true')).toBe(true);
        expect(isInternalDestination('/service/discoverableclient')).toBe(true);
        expect(isInternalDestination('/service/my%20service?version=1')).toBe(true);
        expect(isInternalDestination('/onboarding')).toBe(true);
    });

    it('rejects external URLs, other routes and crafted values', () => {
        const rejected: unknown[] = [
            'https://evil.example/catalog',
            'http://localhost:8080/catalog',
            '//evil.example/catalog',
            ['java', 'script:alert(1)'].join(''),
            '/\\evil.example',
            '/login',
            '/',
            '/catalog/../admin',
            '/catalog#/login',
            '/catalog with space',
            '',
            null,
            undefined,
            42,
            `/catalog?q=${'a'.repeat(2050)}`,
        ];
        rejected.forEach((value) => {
            expect(isInternalDestination(value)).toBe(false);
        });
    });

    it('resolves the first valid candidate and falls back to the catalog', () => {
        expect(resolveDestination('https://evil.example', '/service/s1?version=2', '/catalog')).toEqual(
            '/service/s1?version=2'
        );
        expect(resolveDestination(undefined, null, 'https://evil.example')).toEqual(DEFAULT_DESTINATION);
        expect(DEFAULT_DESTINATION).toEqual('/catalog');
    });

    it('remembers a destination across a redirect and consumes it exactly once', () => {
        rememberDestination('/catalog?q=cache');
        rememberDestination('/catalog?q=cache');

        expect(window.sessionStorage.getItem(DESTINATION_STORAGE_KEY)).toEqual('/catalog?q=cache');
        expect(peekDestination()).toEqual('/catalog?q=cache');
        expect(consumeDestination()).toEqual('/catalog?q=cache');
        expect(peekDestination()).toBeNull();
        expect(consumeDestination()).toBeNull();
    });

    it('never stores an external destination', () => {
        rememberDestination('https://evil.example/steal');
        rememberDestination('//evil.example/steal');

        expect(window.sessionStorage.getItem(DESTINATION_STORAGE_KEY)).toBeNull();
    });

    it('ignores a poisoned stored value and clears it', () => {
        window.sessionStorage.setItem(DESTINATION_STORAGE_KEY, 'https://evil.example');
        expect(peekDestination()).toBeNull();
        expect(consumeDestination()).toBeNull();

        clearDestination();
        window.sessionStorage.setItem(DESTINATION_STORAGE_KEY, '/service/s1');
        clearDestination();
        expect(peekDestination()).toBeNull();
    });
});
