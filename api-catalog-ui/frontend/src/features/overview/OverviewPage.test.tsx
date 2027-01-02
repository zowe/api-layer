/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { fireEvent, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import '@testing-library/jest-dom';
import { renderWithQueryClient } from '../../app/test-utils';
import { SessionProvider } from '../auth/session';
import type { SessionService } from '../auth/session';
import { OverviewPage } from './OverviewPage';

function overviewResponse(body: unknown, status = 200): Response {
    return {
        ok: status >= 200 && status < 300,
        status,
        statusText: '',
        headers: { get: (name: string) => (name.toLowerCase() === 'content-type' ? 'application/json' : null) },
        text: () => Promise.resolve(JSON.stringify(body)),
    } as unknown as Response;
}

const COMPLETE_OVERVIEW = {
    authenticationReady: true,
    instanceCount: 2,
    apiMl: { version: '3.5.2', build: '427' },
    zowe: { version: '3.5.0', build: '218' },
};

function installFetch(...responses: Array<Response | Error>) {
    const fetchMock = jest.fn();
    responses.forEach((response) => {
        if (response instanceof Error) {
            fetchMock.mockRejectedValueOnce(response);
        } else {
            fetchMock.mockResolvedValueOnce(response);
        }
    });
    global.fetch = fetchMock as unknown as typeof fetch;
    return fetchMock;
}

function renderOverview(sessionResponse: { status: number; userId?: string } = { status: 401 }) {
    const service: SessionService = {
        query: jest.fn().mockResolvedValue(sessionResponse),
        login: jest.fn().mockResolvedValue({}),
        logout: jest.fn().mockResolvedValue({}),
    };
    return renderWithQueryClient(
        <SessionProvider service={service}>
            <MemoryRouter>
                <OverviewPage />
            </MemoryRouter>
        </SessionProvider>
    );
}

describe('public catalog overview page', () => {
    it('shows readiness, instance count, build information and the observation time to an anonymous visitor', async () => {
        installFetch(overviewResponse(COMPLETE_OVERVIEW));
        renderOverview();

        expect(await screen.findByText('Ready')).toBeInTheDocument();
        expect(screen.getByTestId('overview-instance-count').textContent).toEqual('2');
        expect(screen.getByTestId('overview-apiml-version').textContent).toEqual('3.5.2 (build #427)');
        expect(screen.getByTestId('overview-zowe-version').textContent).toEqual('3.5.0 (build #218)');
        expect(screen.getByTestId('overview-observed').textContent).toMatch(/^Observed at /);
        expect(screen.getByTestId('overview-observed').querySelector('time')?.getAttribute('datetime')).toMatch(
            /^\d{4}-\d{2}-\d{2}T/
        );
        expect(screen.queryByTestId('overview-notice')).not.toBeInTheDocument();
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    });

    it('takes its width and gutter from the shared page container', async () => {
        installFetch(overviewResponse(COMPLETE_OVERVIEW));
        renderOverview();

        expect(await screen.findByTestId('overview-page')).toHaveClass('overview', 'apiml-page');
    });

    it('requests nothing but the public overview — no protected endpoint is called anonymously', async () => {
        const fetchMock = installFetch(overviewResponse(COMPLETE_OVERVIEW));
        renderOverview();
        await screen.findByText('Ready');

        expect(fetchMock).toHaveBeenCalledTimes(1);
        const requestedUrl = String(fetchMock.mock.calls[0][0]);
        expect(requestedUrl).toMatch(/\/overview$/);
        expect(requestedUrl).not.toMatch(/containers|services|apidoc|static-api|auth\/login/);
    });

    it('flags an authentication service that is not ready and still offers the sign-in entry', async () => {
        installFetch(overviewResponse({ ...COMPLETE_OVERVIEW, authenticationReady: false }));
        renderOverview();

        expect(await screen.findByTestId('overview-notice')).toHaveTextContent(
            'Authentication is not ready. Sign-in may fail.'
        );
        expect(screen.getByTestId('overview-readiness').textContent).toEqual('Not ready');
        expect(screen.getByTestId('overview-cta')).toHaveTextContent('Sign in to API Catalog');
    });

    it('shows unknown and degraded readings instead of inventing values', async () => {
        installFetch(overviewResponse({ authenticationReady: null, instanceCount: null, apiMl: null, zowe: null }));
        renderOverview({ status: 200, userId: 'jdoe' });

        expect(await screen.findByTestId('overview-readiness')).toHaveTextContent('Unknown');
        expect(screen.getByTestId('overview-instance-count').textContent).toEqual('Unknown');
        expect(screen.getByTestId('overview-apiml-version').textContent).toEqual('Unknown');
        expect(screen.getByTestId('overview-zowe-version').textContent).toEqual('Not available');
        expect(screen.queryByTestId('overview-notice')).not.toBeInTheDocument();
    });

    it('renders a zero instance count as 0 and a missing Zowe version as not available', async () => {
        installFetch(
            overviewResponse({
                authenticationReady: true,
                instanceCount: 0,
                apiMl: { version: '3.5.2', build: null },
                zowe: { version: '3.5.0', build: null },
            })
        );
        renderOverview();

        expect(await screen.findByText('Ready')).toBeInTheDocument();
        expect(screen.getByTestId('overview-instance-count').textContent).toEqual('0');
        expect(screen.getByTestId('overview-apiml-version').textContent).toEqual('3.5.2');
        expect(screen.getByTestId('overview-zowe-version').textContent).toEqual('3.5.0');
    });

    it('keeps the page and sign-in usable when the overview request fails, and lets the visitor retry', async () => {
        const fetchMock = installFetch(new Error('gateway down'), overviewResponse(COMPLETE_OVERVIEW));
        renderOverview();

        const alert = await screen.findByRole('alert');
        expect(alert).toHaveTextContent('The system overview is unavailable right now.');
        expect(screen.getByTestId('overview-cta')).toHaveTextContent('Sign in to API Catalog');
        expect(fetchMock).toHaveBeenCalledTimes(1);

        fireEvent.click(screen.getByTestId('overview-retry'));

        expect(await screen.findByText('Ready')).toBeInTheDocument();
        expect(fetchMock).toHaveBeenCalledTimes(2);
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    });

    it('refreshes the observation on request', async () => {
        const fetchMock = installFetch(
            overviewResponse(COMPLETE_OVERVIEW),
            overviewResponse({ ...COMPLETE_OVERVIEW, instanceCount: 3 })
        );
        renderOverview();
        await screen.findByText('Ready');

        fireEvent.click(screen.getByTestId('overview-refresh'));

        await waitFor(() => expect(screen.getByTestId('overview-instance-count').textContent).toEqual('3'));
        expect(fetchMock).toHaveBeenCalledTimes(2);
        expect(screen.getByTestId('overview-observed')).toHaveTextContent('Observed at');
    });

    it('links a signed-in visitor to the Catalog and an anonymous visitor to sign in', async () => {
        installFetch(overviewResponse(COMPLETE_OVERVIEW));
        const authenticated = renderOverview({ status: 200, userId: 'jdoe' });

        expect(await screen.findByTestId('overview-cta')).toHaveTextContent('Open API Catalog');
        expect(screen.getByTestId('overview-cta')).toHaveAttribute('href', '/catalog');
        authenticated.unmount();

        installFetch(overviewResponse(COMPLETE_OVERVIEW));
        renderOverview();

        await waitFor(() => expect(screen.getByTestId('overview-cta')).toHaveTextContent('Sign in to API Catalog'));
        expect(screen.getByTestId('overview-cta')).toHaveAttribute('href', '/login');
    });
});
