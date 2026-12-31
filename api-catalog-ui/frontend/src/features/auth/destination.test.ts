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
    clearDestinationAt,
    isInternalDestination,
    peekDestination,
    rememberDestination,
    signInDestination,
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

    it('signs in to the route the visitor came from, else the remembered destination, else the catalog', () => {
        expect(signInDestination(undefined)).toEqual(DEFAULT_DESTINATION);
        expect(signInDestination('https://evil.example')).toEqual(DEFAULT_DESTINATION);
        expect(DEFAULT_DESTINATION).toEqual('/catalog');

        rememberDestination('/service/s1?version=2');
        expect(signInDestination(null)).toEqual('/service/s1?version=2');
        // The route that sent the visitor to the login page is the newer intent and wins; the
        // remembered destination it supersedes is forgotten instead of lingering for a later visit.
        expect(signInDestination('/catalog?q=cache')).toEqual('/catalog?q=cache');
        expect(peekDestination()).toBeNull();
    });

    it('remembers a destination across a redirect and forgets it only when the visitor arrives at it', () => {
        rememberDestination('/catalog?q=cache');
        rememberDestination('/catalog?q=cache');

        expect(window.sessionStorage.getItem(DESTINATION_STORAGE_KEY)).toEqual('/catalog?q=cache');
        expect(peekDestination()).toEqual('/catalog?q=cache');
        // Reading a destination for a navigation that has not landed leaves it in place.
        expect(peekDestination()).toEqual('/catalog?q=cache');
        expect(clearDestinationAt('/service/s1')).toBeUndefined();
        expect(peekDestination()).toEqual('/catalog?q=cache');

        clearDestinationAt('/catalog?q=cache');
        expect(peekDestination()).toBeNull();
        expect(window.sessionStorage.getItem(DESTINATION_STORAGE_KEY)).toBeNull();
        expect(DEFAULT_DESTINATION).toEqual('/catalog');
    });

    it('never stores an external destination', () => {
        rememberDestination('https://evil.example/steal');
        rememberDestination('//evil.example/steal');

        expect(window.sessionStorage.getItem(DESTINATION_STORAGE_KEY)).toBeNull();
    });

    it('ignores a poisoned stored value and clears it', () => {
        window.sessionStorage.setItem(DESTINATION_STORAGE_KEY, 'https://evil.example');
        expect(peekDestination()).toBeNull();
        clearDestinationAt('https://evil.example');
        clearDestination();
        expect(window.sessionStorage.getItem(DESTINATION_STORAGE_KEY)).toBeNull();

        window.sessionStorage.setItem(DESTINATION_STORAGE_KEY, '/service/s1');
        clearDestination();
        expect(peekDestination()).toBeNull();
    });
});
