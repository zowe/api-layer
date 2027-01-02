/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { screen } from '@testing-library/react';
import '@testing-library/jest-dom';
import { startApp } from './bootstrap';
import { LEGACY_PERSIST_KEY } from './legacyPersistence';
import { userService } from '../services';

jest.mock('../services', () => ({
    userService: { login: jest.fn(), logout: jest.fn(), query: jest.fn() },
}));

const OVERVIEW = {
    authenticationReady: true,
    instanceCount: 2,
    apiMl: { version: '3.5.2', build: '427' },
    zowe: null,
};

function installFetch() {
    global.fetch = jest.fn().mockImplementation((url: unknown) => {
        const requested = String(url);
        if (requested.endsWith('/overview')) {
            return Promise.resolve({
                ok: true,
                status: 200,
                statusText: '',
                headers: { get: () => 'application/json' },
                text: () => Promise.resolve(JSON.stringify(OVERVIEW)),
            });
        }
        if (requested.endsWith('/oidc/provider')) {
            return Promise.resolve({ ok: true, status: 204 });
        }
        return Promise.reject(new Error(`unexpected request: ${requested}`));
    }) as unknown as typeof fetch;
}

describe('startApp', () => {
    beforeEach(() => {
        document.body.innerHTML = '<div id="root"></div>';
        window.sessionStorage.clear();
        window.localStorage.clear();
        window.history.replaceState({}, '', '/');
        (userService.query as jest.Mock).mockReset();
        (userService.query as jest.Mock).mockResolvedValue({ status: 401 });
        installFetch();
    });

    afterEach(() => {
        document.body.innerHTML = '';
    });

    it('launches the public overview at / and clears the state the retired Redux store persisted in this tab', async () => {
        window.sessionStorage.setItem(
            LEGACY_PERSIST_KEY,
            JSON.stringify({
                authenticationReducer: { user: 'jdoe', sessionOn: true, loginSuccess: true, showHeader: true },
                wizardReducer: { wizardShow: true },
            })
        );
        window.sessionStorage.setItem('unrelated-session-key', 'keep-me');
        const container = document.getElementById('root');
        if (container === null) {
            throw new Error('The test page has no root container');
        }

        startApp(container);

        expect(await screen.findByTestId('overview-page')).toBeInTheDocument();
        expect(window.sessionStorage.getItem(LEGACY_PERSIST_KEY)).toBeNull();
        expect(window.sessionStorage.getItem('unrelated-session-key')).toEqual('keep-me');
        // The user the old store persisted is not signed in: the header offers sign-in and no account menu.
        expect(screen.getByTestId('sign-in-link')).toBeInTheDocument();
        expect(screen.queryByTestId('logout-menu')).toBeNull();
    });
});
