/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { HashRouter } from 'react-router';
import { Provider } from 'react-redux';
import { configureStore } from '@reduxjs/toolkit';
import '@testing-library/jest-dom';
import { rootReducer } from '../reducers';
import { AppProviders } from './AppProviders';
import { userService } from '../services';
import { AppShell } from './AppShell';

/**
 * Real-window routing tests: the application runs under `HashRouter`, so an in-app link changes
 * `window.location.hash` while the pathname stays the legacy `/apicatalog/ui/v1/` entry point.
 * MemoryRouter cannot reproduce that, and the legacy entry behaviour must apply to the first
 * location of a page load only.
 */

jest.mock('../services', () => ({
    userService: { login: jest.fn(), logout: jest.fn(), query: jest.fn() },
}));

jest.mock('../components/Dashboard/DashboardContainer', () => {
    const React = jest.requireActual('react');
    return {
        __esModule: true,
        default: () => React.createElement('div', { 'data-testid': 'catalog-screen' }, 'Catalog screen'),
    };
});

jest.mock('../components/DetailPage/DetailPageContainer', () => {
    const React = jest.requireActual('react');
    return {
        __esModule: true,
        default: () => React.createElement('div', { 'data-testid': 'service-screen' }, 'Service screen'),
    };
});

const OVERVIEW = {
    authenticationReady: true,
    instanceCount: 2,
    apiMl: { version: '3.5.2', build: '427' },
    zowe: null,
};

function installFetch() {
    const fetchMock = jest.fn().mockImplementation((url: unknown) => {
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
    });
    global.fetch = fetchMock as unknown as typeof fetch;
    return fetchMock;
}

function createTestStore() {
    return configureStore({
        reducer: rootReducer,
        middleware: (getDefaultMiddleware) => getDefaultMiddleware({ immutableCheck: false, serializableCheck: false }),
    });
}

function renderHashShell({ authenticated = false }: { authenticated?: boolean } = {}) {
    (userService.query as jest.Mock).mockResolvedValue(
        authenticated ? { status: 200, userId: 'jdoe' } : { status: 401 }
    );
    return render(
        <AppProviders>
            <HashRouter>
                <Provider store={createTestStore()}>
                    <AppShell />
                </Provider>
            </HashRouter>
        </AppProviders>
    );
}

describe('application shell under HashRouter on the legacy entry point', () => {
    beforeEach(() => {
        window.sessionStorage.clear();
        window.localStorage.clear();
        (userService.query as jest.Mock).mockReset();
        (userService.login as jest.Mock).mockReset();
        (userService.logout as jest.Mock).mockReset();
        installFetch();
    });

    afterEach(() => {
        window.history.replaceState({}, '', '/#/');
    });

    it('opens the Overview from the product header on the legacy entry point, after the entry redirect', async () => {
        window.history.replaceState({}, '', '/apicatalog/ui/v1/');
        renderHashShell({ authenticated: true });

        // First location of the page load: the legacy entry redirect applies and lands on the Catalog.
        expect(await screen.findByTestId('catalog-screen')).toBeInTheDocument();
        await waitFor(() => expect(window.location.hash).toEqual('#/catalog'));

        const header = document.querySelector('.header') as HTMLElement;
        fireEvent.click(within(header).getByRole('link', { name: 'Overview' }));

        expect(await screen.findByTestId('overview-page')).toBeInTheDocument();
        expect(window.location.hash).toEqual('#/');
        expect(screen.queryByTestId('catalog-screen')).not.toBeInTheDocument();
    });

    it('keeps the Overview for an anonymous visitor returning from the login page under the legacy path', async () => {
        window.history.replaceState({}, '', '/apicatalog/ui/v1/#/login');
        renderHashShell();

        await screen.findByTestId('login-form');
        expect(window.location.hash).toEqual('#/login');

        fireEvent.click(screen.getByTestId('login-back-link'));

        expect(await screen.findByTestId('overview-page')).toBeInTheDocument();
        expect(window.location.hash).toEqual('#/');
        expect(screen.queryByTestId('login-form')).not.toBeInTheDocument();
    });
});
