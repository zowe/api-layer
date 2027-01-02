/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { StrictMode } from 'react';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter, useLocation } from 'react-router';
import '@testing-library/jest-dom';
import { AppProviders } from './AppProviders';
import { userService } from '../services';
import { DESTINATION_STORAGE_KEY } from '../features/auth/destination';
import { AppShell } from './AppShell';

/**
 * The remembered sign-in destination across a full-page round trip (OIDC through the Gateway, a page
 * load at the root URL). It belongs to the page load that finally lands on it: a page load that only
 * decided to go there (a login page that is reloaded or replaced before the visitor signed in, a
 * navigation superseded by another page load) must leave it for the page load that arrives. A page
 * load that really arrives at the destination does use it up, so an E2E spec has to remember the
 * destination after its sign-in landed (see `cypress/e2e/login/login-session.cy.js`).
 */

jest.mock('../services', () => ({
    userService: { login: jest.fn(), logout: jest.fn(), query: jest.fn() },
}));

jest.mock('../features/catalog/CatalogPage', () => {
    const React = jest.requireActual('react');
    return {
        __esModule: true,
        default: () => React.createElement('div', { 'data-testid': 'catalog-screen' }, 'Catalog screen'),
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

function queryMock() {
    return userService.query as jest.Mock;
}

function loginMock() {
    return userService.login as jest.Mock;
}

function LocationProbe() {
    const location = useLocation();
    return <div data-testid="location">{`${location.pathname}${location.search}`}</div>;
}

/** One page load of the application at `entries` (a new render is a new document, like a reload). */
function pageLoad({
    entries = ['/'],
    authenticated = false,
    strict = false,
}: {
    entries?: Parameters<typeof MemoryRouter>[0]['initialEntries'];
    authenticated?: boolean;
    strict?: boolean;
}) {
    queryMock().mockResolvedValue(authenticated ? { status: 200, userId: 'jdoe' } : { status: 401 });
    const tree = (
        <AppProviders>
            <MemoryRouter initialEntries={entries}>
                <AppShell />
                <LocationProbe />
            </MemoryRouter>
        </AppProviders>
    );
    return render(strict ? <StrictMode>{tree}</StrictMode> : tree);
}

async function signInThroughForm() {
    const form = await screen.findByTestId('login-form');
    fireEvent.change(within(form).getByTestId('username'), { target: { value: 'jdoe' } });
    fireEvent.change(within(form).getByTestId('password'), { target: { value: 'secret' } });
    loginMock().mockResolvedValue({});
    fireEvent.click(within(form).getByText('LOG IN'));
}

describe('remembered sign-in destination', () => {
    beforeEach(() => {
        window.history.replaceState({}, '', '/');
        window.sessionStorage.clear();
        window.localStorage.clear();
        queryMock().mockReset();
        loginMock().mockReset();
        (userService.logout as jest.Mock).mockReset();
        installFetch();
    });

    afterEach(() => {
        window.history.replaceState({}, '', '/');
    });

    it('keeps the destination for the page load that lands on it when the login page was replaced first', async () => {
        // The login page of one page load opened while a destination was remembered and the page was
        // replaced (a full page load, as a root-URL entry or a reload does) before anyone signed in
        // there: only deciding to use the destination is not arriving at it.
        window.sessionStorage.setItem(DESTINATION_STORAGE_KEY, '/service/apicatalog');
        const replaced = pageLoad({ entries: ['/login'] });
        await screen.findByTestId('login-form');
        expect(screen.getByTestId('location').textContent).toEqual('/login');

        replaced.unmount();
        pageLoad({ entries: ['/'], authenticated: true });

        expect(await screen.findByTestId('service-screen')).toBeInTheDocument();
        expect(screen.getByTestId('location').textContent).toEqual('/service/apicatalog');
        expect(window.sessionStorage.getItem(DESTINATION_STORAGE_KEY)).toBeNull();
    });

    it('keeps the destination when the login page is reloaded before the form is submitted', async () => {
        window.sessionStorage.setItem(DESTINATION_STORAGE_KEY, '/service/apicatalog');

        const first = pageLoad({ entries: ['/login'] });
        await first.findByTestId('login-form');
        first.unmount();

        pageLoad({ entries: ['/login'] });
        await signInThroughForm();

        expect(await screen.findByTestId('service-screen')).toBeInTheDocument();
        expect(screen.getByTestId('location').textContent).toEqual('/service/apicatalog');
        expect(window.sessionStorage.getItem(DESTINATION_STORAGE_KEY)).toBeNull();
    });

    it('keeps a destination remembered after the old page load finished signing in for the page load that follows', async () => {
        // The ordering the E2E spec guarantees (`cy.url().should('contain', '/catalog')` after
        // `cy.login`, before seeding): the whole application of the old page load signs in and lands
        // on the Catalog, then the destination is remembered and the browser loads the root URL
        // again. A destination seeded while that sign-in is still in flight is consumed by the old
        // page's own navigation — that is a race in the spec, not something the application can
        // undo, because the old page load really did arrive at the destination.
        loginMock().mockResolvedValue({});
        const old = pageLoad({ entries: ['/login'] });
        await screen.findByTestId('login-form');
        await signInThroughForm();
        await waitFor(() => expect(screen.getByTestId('location').textContent).toEqual('/catalog'));
        window.sessionStorage.setItem(DESTINATION_STORAGE_KEY, '/service/apicatalog');
        expect(window.sessionStorage.getItem(DESTINATION_STORAGE_KEY)).toEqual('/service/apicatalog');

        old.unmount();
        pageLoad({ entries: ['/'], authenticated: true });

        expect(await screen.findByTestId('service-screen')).toBeInTheDocument();
        expect(screen.getByTestId('location').textContent).toEqual('/service/apicatalog');
        expect(window.sessionStorage.getItem(DESTINATION_STORAGE_KEY)).toBeNull();
    });

    it('returns to the destination on the legacy entry point under StrictMode double effects', async () => {
        window.history.replaceState({}, '', '/apicatalog/ui/v1/index.html');
        window.sessionStorage.setItem(DESTINATION_STORAGE_KEY, '/service/apicatalog');

        pageLoad({ entries: ['/'], authenticated: true, strict: true });

        expect(await screen.findByTestId('service-screen')).toBeInTheDocument();
        expect(screen.getByTestId('location').textContent).toEqual('/service/apicatalog');
        expect(window.sessionStorage.getItem(DESTINATION_STORAGE_KEY)).toBeNull();
    });

    it('returns to the destination at the root URL under StrictMode double effects', async () => {
        window.sessionStorage.setItem(DESTINATION_STORAGE_KEY, '/catalog?q=cache');

        pageLoad({ entries: ['/'], authenticated: true, strict: true });

        expect(await screen.findByTestId('catalog-screen')).toBeInTheDocument();
        expect(screen.getByTestId('location').textContent).toEqual('/catalog?q=cache');
        expect(window.sessionStorage.getItem(DESTINATION_STORAGE_KEY)).toBeNull();
    });

    it('forgets the destination once the visitor arrived, so a later visit to the Overview stays there', async () => {
        window.sessionStorage.setItem(DESTINATION_STORAGE_KEY, '/service/apicatalog');

        pageLoad({ entries: ['/'], authenticated: true });
        expect(await screen.findByTestId('service-screen')).toBeInTheDocument();
        await waitFor(() => expect(window.sessionStorage.getItem(DESTINATION_STORAGE_KEY)).toBeNull());

        const header = document.querySelector('.header') as HTMLElement;
        fireEvent.click(within(header).getByRole('link', { name: 'Overview' }));

        expect(await screen.findByTestId('overview-page')).toBeInTheDocument();
        expect(screen.getByTestId('location').textContent).toEqual('/');
    });

    it('keeps a remembered destination the visitor has not arrived at through an unrelated page', async () => {
        window.sessionStorage.setItem(DESTINATION_STORAGE_KEY, '/service/apicatalog');

        pageLoad({ entries: ['/catalog'], authenticated: true });
        expect(await screen.findByTestId('catalog-screen')).toBeInTheDocument();

        expect(window.sessionStorage.getItem(DESTINATION_STORAGE_KEY)).toEqual('/service/apicatalog');
    });
});
