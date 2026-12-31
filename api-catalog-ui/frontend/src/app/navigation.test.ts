/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { navigateQuietly } from './navigation';

describe('navigateQuietly', () => {
    test('navigates to the given path with the given options', () => {
        const navigate = jest.fn();

        navigateQuietly(navigate, '/catalog?q=gateway', { replace: true });

        expect(navigate).toHaveBeenCalledTimes(1);
        expect(navigate).toHaveBeenCalledWith('/catalog?q=gateway', { replace: true });
    });

    test('navigates without options when none are given', () => {
        const navigate = jest.fn();

        navigateQuietly(navigate, '/onboarding');

        expect(navigate).toHaveBeenCalledWith('/onboarding', undefined);
    });

    test('consumes the promise a navigation returns, so a rejection is not left unhandled', () => {
        // `Promise.resolve` returns the navigation's own promise, so the spy observes the real handling.
        const navigation: Promise<void> = Promise.reject(new Error('navigation failed'));
        const consume = jest.spyOn(navigation, 'catch');
        const navigate = jest.fn(() => navigation);

        navigateQuietly(navigate, '/catalog');

        expect(consume).toHaveBeenCalledTimes(1);
    });

    test('returns nothing, so a caller cannot wait on the navigation', () => {
        const navigate = jest.fn(() => Promise.resolve());

        expect(navigateQuietly(navigate, '/catalog')).toBeUndefined();
    });
});
