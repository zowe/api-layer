/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter, useLocation, useNavigate } from 'react-router';
import { Provider } from 'react-redux';
import { configureStore } from '@reduxjs/toolkit';
import type { QueryClient } from '@tanstack/react-query';
import * as log from 'loglevel';
import '@testing-library/jest-dom';
import { rootReducer } from '../reducers';
import { AppProviders } from './AppProviders';
import { createQueryClient } from './queryClient';
import { effectiveGateway } from '../features/catalog/catalogQueries';
import { catalogReturnPath, rememberCatalogSearch, resetCatalogMemory } from '../features/catalog/catalogMemory';
import {
    clearPendingStaticChanges,
    getPendingStaticChanges,
    markPendingStaticChanges,
} from '../features/catalog/manageApis';
import { userService } from '../services';
import { DESTINATION_STORAGE_KEY } from '../features/auth/destination';
import { AppShell } from './AppShell';

jest.mock('../services', () => ({
    userService: { login: jest.fn(), logout: jest.fn(), query: jest.fn() },
}));

jest.mock('../features/catalog/CatalogPage', () => {
    const React = jest.requireActual('react');
    return {
        __esModule: true,
        default: function CatalogStub() {
            if ((globalThis as { __mockThrowOnCatalog?: boolean }).__mockThrowOnCatalog) {
                throw new Error('catalog screen failed');
            }
            return React.createElement('div', { 'data-testid': 'catalog-screen' }, 'Catalog screen');
        },
    };
});

jest.mock('../features/service/ServiceDetailsPage', () => {
    const React = jest.requireActual('react');
    return {
        __esModule: true,
        default: () => React.createElement('div', { 'data-testid': 'service-screen' }, 'Service screen'),
    };
});

jest.mock('../features/comparison/ComparePage', () => {
    const React = jest.requireActual('react');
    return {
        __esModule: true,
        default: () => React.createElement('div', { 'data-testid': 'compare-screen' }, 'Compare screen'),
    };
});

jest.mock('../features/onboarding/OnboardingPage', () => {
    const React = jest.requireActual('react');
    return {
        __esModule: true,
        default: () => React.createElement('div', { 'data-testid': 'onboarding-screen' }, 'Onboarding screen'),
    };
});

const OVERVIEW = {
    authenticationReady: true,
    instanceCount: 2,
    apiMl: { version: '3.5.2', build: '427' },
    zowe: null,
};

function installFetch(overview: unknown = OVERVIEW) {
    const fetchMock = jest.fn().mockImplementation((url: unknown) => {
        const requested = String(url);
        if (requested.endsWith('/overview')) {
            return Promise.resolve({
                ok: true,
                status: 200,
                statusText: '',
                headers: { get: () => 'application/json' },
                text: () => Promise.resolve(JSON.stringify(overview)),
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

function queryMock() {
    return userService.query as jest.Mock;
}

function loginMock() {
    return userService.login as jest.Mock;
}

function logoutMock() {
    return userService.logout as jest.Mock;
}

function LocationProbe({ withBack = false }: { withBack?: boolean }) {
    const location = useLocation();
    const navigate = useNavigate();
    return (
        <div>
            <div data-testid="location">{`${location.pathname}${location.search}`}</div>
            {withBack && (
                <button type="button" data-testid="back" onClick={() => navigate(-1)}>
                    Back
                </button>
            )}
        </div>
    );
}

// The legacy authentication reducer mutates its module-level initial state (`initialState.sessionOn = true`),
// which RTK's dev immutable check reports as an error during dispatch. The application store (plain redux
// createStore) has no such middleware, so the test store disables the check while the Redux screens coexist.
function createTestStore(preloadedState: Record<string, unknown> = {}) {
    return configureStore({
        reducer: rootReducer,
        preloadedState,
        middleware: (getDefaultMiddleware) => getDefaultMiddleware({ immutableCheck: false, serializableCheck: false }),
    });
}

function renderShell({
    entries = ['/'],
    authenticated = false,
    withBack = false,
    store = createTestStore(),
    client = createQueryClient(),
}: {
    entries?: Parameters<typeof MemoryRouter>[0]['initialEntries'];
    authenticated?: boolean;
    withBack?: boolean;
    store?: ReturnType<typeof createTestStore>;
    client?: QueryClient;
} = {}) {
    queryMock().mockResolvedValue(authenticated ? { status: 200, userId: 'jdoe' } : { status: 401 });
    return render(
        <AppProviders client={client}>
            <Provider store={store}>
                <MemoryRouter initialEntries={entries}>
                    <AppShell />
                    <LocationProbe withBack={withBack} />
                </MemoryRouter>
            </Provider>
        </AppProviders>
    );
}

async function signInThroughForm() {
    const form = await screen.findByTestId('login-form');
    fireEvent.change(within(form).getByTestId('username'), { target: { value: 'jdoe' } });
    fireEvent.change(within(form).getByTestId('password'), { target: { value: 'secret' } });
    loginMock().mockResolvedValue({});
    fireEvent.click(within(form).getByText('LOG IN'));
}

describe('application shell', () => {
    beforeEach(() => {
        window.history.replaceState({}, '', '/');
        window.sessionStorage.clear();
        window.localStorage.clear();
        queryMock().mockReset();
        loginMock().mockReset();
        logoutMock().mockReset();
        (globalThis as { __mockThrowOnCatalog?: boolean }).__mockThrowOnCatalog = false;
        resetCatalogMemory();
        installFetch();
    });

    afterEach(() => {
        window.history.replaceState({}, '', '/');
    });

    it('opens the public Overview at / for an anonymous visitor with the product header and sign-in action', async () => {
        const fetchMock = installFetch();
        renderShell();

        expect(await screen.findByTestId('overview-page')).toBeInTheDocument();
        expect(await screen.findByText('Ready')).toBeInTheDocument();
        expect(document.title).toEqual('Overview · API Catalog');

        const header = document.querySelector('.header') as HTMLElement;
        expect(header).not.toBeNull();
        expect(within(header).getByRole('link', { name: 'Overview' })).toBeInTheDocument();
        expect(within(header).getByRole('link', { name: 'API Catalog' })).toHaveAttribute('href', '/catalog');
        expect(within(header).getByTestId('sign-in-link')).toHaveTextContent('Sign in');
        expect(screen.queryByTestId('logout-menu')).not.toBeInTheDocument();

        const requested = fetchMock.mock.calls.map((call) => String(call[0]));
        expect(requested.filter((url) => !url.endsWith('/overview') && !url.endsWith('/oidc/provider'))).toEqual([]);
    });

    it('sends an anonymous visitor from a protected route to the login page and returns them there after sign-in', async () => {
        const fetchMock = installFetch();
        renderShell({ entries: ['/catalog'] });

        const form = await screen.findByTestId('login-form');
        expect(screen.getByTestId('location').textContent).toEqual('/login');
        expect(document.querySelector('.header')).toBeNull();
        expect(screen.queryByTestId('overview-page')).not.toBeInTheDocument();
        expect(screen.getByTestId('login-back-link')).toHaveAttribute('href', '/');
        expect(document.title).toEqual('Sign in · API Catalog');
        // The login page never calls a protected catalog endpoint.
        expect(
            fetchMock.mock.calls.map((call) => String(call[0])).filter((url) => url.includes('/containers'))
        ).toEqual([]);

        fireEvent.change(within(form).getByTestId('username'), { target: { value: 'jdoe' } });
        fireEvent.change(within(form).getByTestId('password'), { target: { value: 'secret' } });
        loginMock().mockResolvedValue({});
        fireEvent.click(within(form).getByText('LOG IN'));

        expect(await screen.findByTestId('catalog-screen')).toBeInTheDocument();
        expect(screen.getByTestId('location').textContent).toEqual('/catalog');
        expect(document.title).toEqual('API Catalog · API Catalog');
    });

    it('restores a service deep link after sign-in', async () => {
        installFetch();
        renderShell({ entries: ['/service/discoverableclient'] });

        await screen.findByTestId('login-form');
        await signInThroughForm();

        expect(await screen.findByTestId('service-screen')).toBeInTheDocument();
        expect(screen.getByTestId('location').textContent).toEqual('/service/discoverableclient');
    });

    it('restores a comparison deep link with its ordered pair after sign-in', async () => {
        installFetch();
        renderShell({ entries: ['/service/discoverableclient/compare?from=a&to=b'] });

        await screen.findByTestId('login-form');
        await signInThroughForm();

        expect(await screen.findByTestId('compare-screen')).toBeInTheDocument();
        expect(screen.getByTestId('location').textContent).toEqual('/service/discoverableclient/compare?from=a&to=b');
    });

    it('protects the onboarding route and returns the user there after sign-in', async () => {
        const fetchMock = installFetch();
        renderShell({ entries: ['/onboarding'] });

        await screen.findByTestId('login-form');
        expect(screen.getByTestId('location').textContent).toEqual('/login');
        expect(screen.queryByTestId('onboarding-screen')).not.toBeInTheDocument();
        expect(
            fetchMock.mock.calls
                .map((call) => String(call[0]))
                .filter((url) => !url.endsWith('/overview') && !url.endsWith('/oidc/provider'))
        ).toEqual([]);

        await signInThroughForm();

        expect(await screen.findByTestId('onboarding-screen')).toBeInTheDocument();
        expect(screen.getByTestId('location').textContent).toEqual('/onboarding');
    });

    it('opens the onboarding route directly for an authenticated visitor with its route title', async () => {
        installFetch();
        renderShell({ entries: ['/onboarding'], authenticated: true });

        expect(await screen.findByTestId('onboarding-screen')).toBeInTheDocument();
        expect(document.title).toEqual('Onboard a new API · API Catalog');
    });

    it('opens the comparison route directly for an authenticated visitor with its route title', async () => {
        installFetch();
        renderShell({ entries: ['/service/discoverableclient/compare?from=a&to=b'], authenticated: true });

        expect(await screen.findByTestId('compare-screen')).toBeInTheDocument();
        expect(document.title).toEqual('Compare API versions · API Catalog');
    });

    it('never restores a destination outside the application', async () => {
        installFetch();
        renderShell({
            entries: [{ pathname: '/login', state: { from: 'https://evil.example/collect' } } as never],
        });

        await screen.findByTestId('login-form');
        await signInThroughForm();

        expect(await screen.findByTestId('catalog-screen')).toBeInTheDocument();
        expect(screen.getByTestId('location').textContent).toEqual('/catalog');
    });

    it('ignores a poisoned remembered destination after an OIDC-style return', async () => {
        window.sessionStorage.setItem(DESTINATION_STORAGE_KEY, 'https://evil.example/collect');
        installFetch();
        renderShell({ entries: ['/'], authenticated: true });

        expect(await screen.findByTestId('overview-page')).toBeInTheDocument();
        await waitFor(() => expect(screen.getByTestId('location').textContent).toEqual('/'));
    });

    it('sends a validated session returning from OIDC on to the remembered internal destination', async () => {
        window.sessionStorage.setItem(DESTINATION_STORAGE_KEY, '/catalog?q=cache');
        installFetch();
        renderShell({ entries: ['/'], authenticated: true });

        expect(await screen.findByTestId('catalog-screen')).toBeInTheDocument();
        expect(screen.getByTestId('location').textContent).toEqual('/catalog?q=cache');
        expect(window.sessionStorage.getItem(DESTINATION_STORAGE_KEY)).toBeNull();
    });

    it('restores a remembered internal destination when the OIDC return lands on the legacy entry point', async () => {
        window.history.replaceState({}, '', '/apicatalog/ui/v1/');
        window.sessionStorage.setItem(DESTINATION_STORAGE_KEY, '/service/discoverableclient');
        installFetch();
        renderShell({ entries: ['/'], authenticated: true });

        expect(await screen.findByTestId('service-screen')).toBeInTheDocument();
        expect(screen.getByTestId('location').textContent).toEqual('/service/discoverableclient');
        expect(window.sessionStorage.getItem(DESTINATION_STORAGE_KEY)).toBeNull();
    });

    it('opens the protected route directly for an authenticated visitor', async () => {
        installFetch();
        renderShell({ entries: ['/catalog'], authenticated: true });

        expect(await screen.findByTestId('catalog-screen')).toBeInTheDocument();
        const header = document.querySelector('.header') as HTMLElement;
        expect(within(header).getByTestId('logout-menu')).toHaveTextContent('jdoe');
        expect(within(header).queryByTestId('sign-in-link')).not.toBeInTheDocument();
    });

    it('keeps the product header mounted and the account action usable while catalog data refetches', async () => {
        installFetch();
        const client = createQueryClient();
        const key = [1, effectiveGateway(), 'containers'];
        const tiles = (docLink: string) => [
            {
                id: 'static',
                title: 'Static API Services',
                description: '',
                version: '1.0.0',
                services: [],
                customStyleConfig: { docLink },
            },
        ];
        client.setQueryData(key, tiles('Docs|https://example.com/first'));

        renderShell({ entries: ['/catalog'], authenticated: true, client });

        expect(await screen.findByTestId('catalog-screen')).toBeInTheDocument();
        const header = document.querySelector('.header') as HTMLElement;
        const accountButton = within(header).getByTestId('logout-menu');
        expect(within(header).getByTestId('internal-link')).toHaveAttribute('href', 'https://example.com/first');

        // The 30 s poll replaces the cached tiles; the doc link in the header follows them.
        client.setQueryData(key, tiles('Docs|https://example.com/second'));

        await waitFor(() =>
            expect(within(header).getByTestId('internal-link')).toHaveAttribute('href', 'https://example.com/second')
        );
        expect(document.querySelector('.header')).toBe(header);
        expect(within(header).getByTestId('logout-menu')).toBe(accountButton);

        fireEvent.click(accountButton);
        expect(screen.getByText(/Signed in as/)).toBeInTheDocument();
    });

    it('resumes a validated session from /login and sends it to the catalog', async () => {
        installFetch();
        renderShell({ entries: ['/login'], authenticated: true });

        expect(await screen.findByTestId('catalog-screen')).toBeInTheDocument();
        expect(screen.getByTestId('location').textContent).toEqual('/catalog');
    });

    it('replaces the legacy #/dashboard alias with the catalog and keeps its query values', async () => {
        installFetch();
        renderShell({ entries: ['/dashboard?q=cache&status=UP'], authenticated: true });

        expect(await screen.findByTestId('catalog-screen')).toBeInTheDocument();
        expect(screen.getByTestId('location').textContent).toEqual('/catalog?q=cache&status=UP');
    });

    it('sends an anonymous legacy dashboard link through login with the filters preserved', async () => {
        installFetch();
        renderShell({ entries: ['/dashboard?q=cache'] });

        await screen.findByTestId('login-form');
        expect(screen.getByTestId('location').textContent).toEqual('/login');
        await signInThroughForm();

        expect(await screen.findByTestId('catalog-screen')).toBeInTheDocument();
        expect(screen.getByTestId('location').textContent).toEqual('/catalog?q=cache');
    });

    it('replaces the alias in history so Back does not return to the legacy URL', async () => {
        installFetch();
        renderShell({ entries: ['/', '/dashboard'], withBack: true, authenticated: true });

        expect(await screen.findByTestId('catalog-screen')).toBeInTheDocument();
        expect(screen.getByTestId('location').textContent).toEqual('/catalog');

        fireEvent.click(screen.getByTestId('back'));

        expect(await screen.findByTestId('overview-page')).toBeInTheDocument();
        expect(screen.getByTestId('location').textContent).toEqual('/');
    });

    it('keeps the legacy catalog entry points on the catalog or login entry, not the Overview', async () => {
        window.history.replaceState({}, '', '/apicatalog/ui/v1/index.html');
        installFetch();
        renderShell({ entries: ['/'] });

        await waitFor(() => expect(screen.queryByTestId('overview-page')).not.toBeInTheDocument());
        await screen.findByTestId('login-form');
        expect(screen.getByTestId('location').textContent).toEqual('/login');
    });

    it('applies the same entry behaviour for a bare #/ hash on the legacy entry point', async () => {
        window.history.replaceState({}, '', '/apicatalog/ui/v1/index.html#/');
        installFetch();
        renderShell({ entries: ['/'], authenticated: true });

        expect(await screen.findByTestId('catalog-screen')).toBeInTheDocument();
        expect(screen.getByTestId('location').textContent).toEqual('/catalog');
    });

    it('shows the Overview at the root URL even with an empty #/ hash', async () => {
        window.history.replaceState({}, '', '/#/');
        installFetch();
        renderShell({ entries: ['/'] });

        expect(await screen.findByTestId('overview-page')).toBeInTheDocument();
        expect(screen.getByTestId('location').textContent).toEqual('/');
    });

    it('shows an unknown route page and keeps the navigation usable', async () => {
        installFetch();
        renderShell({ entries: ['/does-not-exist'], authenticated: true });

        const unknown = await screen.findByTestId('unknown-route');
        expect(unknown).toBeInTheDocument();
        expect(unknown).toHaveTextContent('No page exists at "/does-not-exist".');
        expect(unknown).toHaveTextContent('Check the link, or choose a page from the header.');
        expect(within(unknown).getByRole('button', { name: 'Copy details' })).toBeInTheDocument();
        expect(screen.getByRole('heading', { name: 'Page not found' })).toBeInTheDocument();
        expect(document.title).toEqual('Page not found · API Catalog');

        const header = document.querySelector('.header') as HTMLElement;
        fireEvent.click(within(header).getByRole('link', { name: 'API Catalog' }));

        expect(await screen.findByTestId('catalog-screen')).toBeInTheDocument();
        expect(screen.getByTestId('location').textContent).toEqual('/catalog');
    });

    it('moves focus to the main content and updates the title on route change', async () => {
        installFetch();
        renderShell({ entries: ['/'], authenticated: true });
        await screen.findByTestId('overview-page');
        expect(document.activeElement).toBe(document.body);

        const header = document.querySelector('.header') as HTMLElement;
        fireEvent.click(within(header).getByRole('link', { name: 'API Catalog' }));
        await screen.findByTestId('catalog-screen');

        expect(document.title).toEqual('API Catalog · API Catalog');
        expect(document.activeElement).toBe(document.getElementById('main-content'));
    });

    it('isolates a failing route behind its error boundary while the header and navigation stay usable', async () => {
        const consoleError = jest.spyOn(console, 'error').mockImplementation(() => {});
        log.setLevel('silent');
        (globalThis as { __mockThrowOnCatalog?: boolean }).__mockThrowOnCatalog = true;
        installFetch();
        renderShell({ entries: ['/catalog'], authenticated: true });

        const alert = await screen.findByTestId('route-error');
        expect(alert).toHaveAttribute('role', 'alert');
        expect(alert).toHaveTextContent('This page could not be loaded');
        const header = document.querySelector('.header') as HTMLElement;
        expect(header).not.toBeNull();

        (globalThis as { __mockThrowOnCatalog?: boolean }).__mockThrowOnCatalog = false;
        fireEvent.click(screen.getByTestId('route-error-retry'));

        expect(await screen.findByTestId('catalog-screen')).toBeInTheDocument();
        consoleError.mockRestore();
    });

    it('keeps the legacy Redux authentication state readable for the coexisting screens', async () => {
        const store = createTestStore();
        installFetch();
        renderShell({ entries: ['/catalog'], authenticated: true, store });

        expect(await screen.findByTestId('catalog-screen')).toBeInTheDocument();
        await waitFor(() => expect(store.getState().authenticationReducer.user).toEqual('jdoe'));

        const header = document.querySelector('.header') as HTMLElement;
        fireEvent.click(within(header).getByTestId('logout-menu'));
        logoutMock().mockResolvedValue({});
        fireEvent.click(within(header).getByTestId('logout'));

        await waitFor(() => expect(store.getState().authenticationReducer.user).toBeNull());
    });

    it('drops the cached catalog answers when the session ends', async () => {
        const client = createQueryClient();
        client.setQueryData([1, effectiveGateway(), 'containers'], []);
        client.setQueryData([1, effectiveGateway(), 'service', 'apicatalog'], { serviceId: 'apicatalog' });
        installFetch();
        renderShell({ entries: ['/catalog'], authenticated: true, client });

        expect(await screen.findByTestId('catalog-screen')).toBeInTheDocument();
        await waitFor(() => expect(client.getQueryCache().findAll().length).toBeGreaterThan(0));

        const header = document.querySelector('.header') as HTMLElement;
        fireEvent.click(within(header).getByTestId('logout-menu'));
        logoutMock().mockResolvedValue({});
        fireEvent.click(within(header).getByTestId('logout'));

        await waitFor(() => expect(client.getQueryCache().findAll()).toHaveLength(0));
    });

    it("forgets the previous user's catalog filters when the session ends", async () => {
        installFetch();
        renderShell({ entries: ['/catalog'], authenticated: true });

        expect(await screen.findByTestId('catalog-screen')).toBeInTheDocument();
        rememberCatalogSearch('?q=cache&status=UP');
        markPendingStaticChanges('sampleservice');
        expect(catalogReturnPath()).toEqual('/catalog?q=cache&status=UP');
        expect(getPendingStaticChanges()).toEqual({ serviceId: 'sampleservice' });

        const header = document.querySelector('.header') as HTMLElement;
        fireEvent.click(within(header).getByTestId('logout-menu'));
        logoutMock().mockResolvedValue({});
        fireEvent.click(within(header).getByTestId('logout'));

        await waitFor(() => expect(catalogReturnPath()).toEqual('/catalog'));
        await waitFor(() => expect(getPendingStaticChanges()).toBeNull());
        clearPendingStaticChanges();
    });

    it('signs out to the login page while the logout request is still pending', async () => {
        installFetch();
        const logout = logoutMock();
        logout.mockImplementation(() => new Promise(() => {}));
        renderShell({ entries: ['/catalog'], authenticated: true });
        expect(await screen.findByTestId('catalog-screen')).toBeInTheDocument();

        const header = document.querySelector('.header') as HTMLElement;
        fireEvent.click(within(header).getByTestId('logout-menu'));
        fireEvent.click(within(header).getByTestId('logout'));

        expect(await screen.findByTestId('login-form')).toBeInTheDocument();
        expect(screen.getByTestId('location').textContent).toEqual('/login');
        expect(document.querySelector('.header')).toBeNull();
        expect(logout).toHaveBeenCalledTimes(1);
    });

    it('stays on the login page when a session query answers while the logout request is pending', async () => {
        installFetch();
        const logout = logoutMock();
        logout.mockImplementation(() => new Promise(() => {}));
        renderShell({ entries: ['/catalog'], authenticated: true });
        expect(await screen.findByTestId('catalog-screen')).toBeInTheDocument();

        const header = document.querySelector('.header') as HTMLElement;
        fireEvent.click(within(header).getByTestId('logout-menu'));
        fireEvent.click(within(header).getByTestId('logout'));
        expect(await screen.findByTestId('login-form')).toBeInTheDocument();

        await act(async () => {
            window.dispatchEvent(new Event('focus'));
        });

        expect(queryMock()).toHaveBeenCalledTimes(2);
        expect(screen.getByTestId('location').textContent).toEqual('/login');
        expect(screen.getByTestId('login-form')).toBeInTheDocument();
        expect(screen.queryByTestId('catalog-screen')).not.toBeInTheDocument();
    });

    it('shows the configured custom documentation link from the catalog configuration in the header', async () => {
        const client = createQueryClient();
        client.setQueryData(
            [1, effectiveGateway(), 'containers'],
            [
                {
                    id: 'static',
                    title: 'Static API Services',
                    services: [],
                    customStyleConfig: { docLink: 'Internal Docs|https://docs.internal.example/guide' },
                },
            ]
        );
        installFetch();
        renderShell({ entries: ['/'], authenticated: true, client });

        const link = await screen.findByTestId('internal-link');
        expect(link).toHaveTextContent('Internal Docs');
        expect(link).toHaveAttribute('href', 'https://docs.internal.example/guide');
        expect(link).toHaveAttribute('target', '_blank');
    });
});
