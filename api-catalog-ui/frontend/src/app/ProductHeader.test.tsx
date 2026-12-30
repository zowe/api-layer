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
import { MemoryRouter, useLocation } from 'react-router';
import '@testing-library/jest-dom';
import { SessionProvider } from '../features/auth/session';
import type { SessionService } from '../features/auth/session';
import { ProductHeader } from './ProductHeader';

function Probe() {
    const location = useLocation();
    return <div data-testid="location">{location.pathname}</div>;
}

function renderHeader({
    authenticated = false,
    docLink = null as [string, string] | null,
    initialEntry = '/',
}: {
    authenticated?: boolean;
    docLink?: [string, string] | null;
    initialEntry?: string;
} = {}) {
    const service: SessionService = {
        query: jest.fn().mockResolvedValue(authenticated ? { status: 200, userId: 'jdoe' } : { status: 401 }),
        login: jest.fn().mockResolvedValue({}),
        logout: jest.fn().mockResolvedValue({}),
    };
    render(
        <SessionProvider service={service}>
            <MemoryRouter initialEntries={[initialEntry]}>
                <ProductHeader docLink={docLink} />
                <Probe />
            </MemoryRouter>
        </SessionProvider>
    );
    return service;
}

describe('product header', () => {
    it('shows the Overview and API Catalog navigation with the current page marked', async () => {
        renderHeader();
        await screen.findByTestId('sign-in-link');

        const overview = screen.getByRole('link', { name: 'Overview' });
        const catalog = screen.getByRole('link', { name: 'API Catalog' });
        expect(overview).toHaveAttribute('href', '/');
        expect(catalog).toHaveAttribute('href', '/catalog');
        expect(overview).toHaveAttribute('aria-current', 'page');
        expect(catalog).not.toHaveAttribute('aria-current');
    });

    it('offers a contextual sign-in action while anonymous', async () => {
        renderHeader();
        const signIn = await screen.findByTestId('sign-in-link');

        expect(signIn).toHaveTextContent('Sign in');
        expect(signIn).toHaveAttribute('href', '/login');
        expect(screen.queryByTestId('logout-menu')).not.toBeInTheDocument();
    });

    it('shows the signed-in user and signs out to the login page', async () => {
        const service = renderHeader({ authenticated: true, initialEntry: '/catalog' });
        const account = await screen.findByTestId('logout-menu');
        expect(account).toHaveTextContent('jdoe');
        expect(account).toHaveAttribute('aria-expanded', 'false');

        fireEvent.click(account);
        expect(account).toHaveAttribute('aria-expanded', 'true');
        expect(screen.getByText('Signed in as')).toBeInTheDocument();
        expect(screen.getByTestId('logout')).toHaveTextContent('Log out');

        fireEvent.click(screen.getByTestId('logout'));

        await waitFor(() => expect(service.logout).toHaveBeenCalledTimes(1));
        await waitFor(() => expect(screen.getByTestId('location').textContent).toEqual('/login'));
    });

    it('goes to the login page without waiting for the logout request', async () => {
        const service = renderHeader({ authenticated: true, initialEntry: '/catalog' });
        (service.logout as jest.Mock).mockImplementation(() => new Promise(() => {}));
        const account = await screen.findByTestId('logout-menu');
        fireEvent.click(account);
        fireEvent.click(screen.getByTestId('logout'));

        await waitFor(() => expect(service.logout).toHaveBeenCalledTimes(1));
        expect(screen.getByTestId('location').textContent).toEqual('/login');
    });

    it('closes the account menu with Escape', async () => {
        renderHeader({ authenticated: true, initialEntry: '/catalog' });
        const account = await screen.findByTestId('logout-menu');

        fireEvent.click(account);
        expect(screen.getByTestId('logout')).toBeInTheDocument();
        fireEvent.keyDown(document, { key: 'Escape' });

        expect(screen.queryByTestId('logout')).not.toBeInTheDocument();
    });

    it('renders the configured documentation link next to the account action', async () => {
        renderHeader({ docLink: ['Docs', 'https://internal.example/docs'] });
        await screen.findByTestId('sign-in-link');

        const link = screen.getByTestId('internal-link');
        expect(link).toHaveTextContent('Docs');
        expect(link).toHaveAttribute('href', 'https://internal.example/docs');
        expect(within(link).getByAltText('Internal doc')).toBeInTheDocument();
    });
});
