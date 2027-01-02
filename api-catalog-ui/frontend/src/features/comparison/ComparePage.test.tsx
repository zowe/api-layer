/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router';
import '@testing-library/jest-dom';
import type { QueryClient } from '@tanstack/react-query';
import type { CatalogService } from '../../api/catalog';
import { AppProviders } from '../../app/AppProviders';
import { createTestQueryClient } from '../../app/test-utils';
import { useSession } from '../auth/session';
import { catalogKeys, effectiveGateway } from '../catalog/catalogQueries';
import ComparePage from './ComparePage';

jest.mock('../auth/session', () => ({ useSession: jest.fn() }));

const WS = 'api.ws v1.0.0';
const V1 = 'api.rest v1.0.0';
const V2 = 'api.rest v2.0.0';

function api(version: string, overrides: Record<string, unknown> = {}) {
    return {
        apiId: 'api.rest',
        gatewayUrl: 'api/v1',
        version,
        swaggerUrl: null,
        graphqlUrl: null,
        documentationUrl: null,
        codeSnippet: [],
        defaultApi: version === '1.0.0',
        ...overrides,
    };
}

function service(overrides: Partial<CatalogService> = {}): CatalogService {
    return {
        serviceId: 'discoverableclient',
        title: 'Service Spring Onboarding Enabler sample application API',
        description: '',
        tileDescription: '',
        status: 'UP',
        secured: true,
        baseUrl: 'https://host:10010/discoverableclient',
        homePageUrl: '',
        basePath: '/discoverableclient/api/v1',
        apiDoc: null,
        defaultApiVersion: V1,
        apiDocErrorMessage: null,
        apiVersions: [WS, V1, V2],
        sso: false,
        ssoAllInstances: false,
        apis: {
            [WS]: api('1.0.0', { apiId: 'api.ws', defaultApi: false }),
            [V1]: api('1.0.0'),
            [V2]: api('2.0.0', { defaultApi: false }),
        },
        instances: [],
        ...overrides,
    };
}

function jsonResponse(body: unknown, status = 200): Response {
    return {
        ok: status >= 200 && status < 300,
        status,
        statusText: '',
        headers: { get: () => 'application/json' },
        text: () => Promise.resolve(body === undefined ? '' : JSON.stringify(body)),
    } as unknown as Response;
}

function htmlResponse(body: string, status = 200): Response {
    return {
        ok: status >= 200 && status < 300,
        status,
        statusText: '',
        headers: { get: () => 'text/html' },
        text: () => Promise.resolve(body),
    } as unknown as Response;
}

function enc(value: string): string {
    return encodeURIComponent(value);
}

function diffKeyFromUrl(url: string): string {
    const marker = '/apidoc/discoverableclient/';
    const rest = url.slice(url.indexOf(marker) + marker.length);
    const [from, to] = rest.split('/').map((part) => decodeURIComponent(part));
    return `${from} -> ${to}`;
}

function LocationProbe() {
    const location = useLocation();
    return (
        <>
            <div data-testid="location">{`${location.pathname}${location.search}`}</div>
            <div data-testid="location-state">{JSON.stringify(location.state ?? null)}</div>
        </>
    );
}

function renderCompare(entry: string | { pathname: string; search?: string; state?: unknown }, client?: QueryClient) {
    const queryClient = client ?? createTestQueryClient();
    const result = render(
        <AppProviders client={queryClient}>
            <MemoryRouter initialEntries={[entry]}>
                <Routes>
                    <Route path="/service/:serviceId/compare" element={<ComparePage />} />
                    <Route path="/service/:serviceId" element={<div data-testid="service-page" />} />
                </Routes>
                <LocationProbe />
            </MemoryRouter>
        </AppProviders>
    );
    return { client: queryClient, ...result };
}

function installFetch(
    serviceResponse: () => Response | Promise<Response> = () => jsonResponse(service()),
    diffResponse: (fromTo: string) => Response | Promise<Response> = (fromTo) =>
        htmlResponse(`<header><h1>Api Change Log</h1></header><p>${fromTo}</p>`)
) {
    const fetchMock: jest.Mock = jest.fn((input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes('/apidoc/')) {
            return Promise.resolve(diffResponse(diffKeyFromUrl(url)));
        }
        return Promise.resolve(serviceResponse());
    });
    global.fetch = fetchMock as unknown as typeof fetch;
    return fetchMock;
}

const sessionMock = useSession as jest.Mock;

describe('API version comparison page', () => {
    beforeEach(() => {
        sessionMock.mockReset();
        sessionMock.mockReturnValue({ generation: 1, markSessionExpired: jest.fn(), status: 'authenticated' });
    });

    it('resolves the default pair into the URL and loads the ordered comparison', async () => {
        const fetchMock = installFetch();
        renderCompare('/service/discoverableclient/compare');

        expect(await screen.findByTestId('compare-content')).toHaveTextContent('Api Change Log');
        await waitFor(() =>
            expect(screen.getByTestId('location')).toHaveTextContent(
                `/service/discoverableclient/compare?from=${enc(V1)}&to=${enc(V2)}`
            )
        );
        expect((screen.getByTestId('compare-from') as HTMLSelectElement).value).toEqual(V1);
        expect((screen.getByTestId('compare-to') as HTMLSelectElement).value).toEqual(V2);
        const diffCalls = fetchMock.mock.calls.filter((call) => String(call[0]).includes('/apidoc/'));
        expect(diffCalls).toHaveLength(1);
        expect(String(diffCalls[0][0])).toContain(`/apidoc/discoverableclient/${enc(V1)}/${enc(V2)}`);
        expect(screen.getByTestId('compare-content')).toHaveTextContent(`${V1} -> ${V2}`);
    });

    it('takes its width and gutter from the shared page container and names the way back', async () => {
        installFetch();
        renderCompare('/service/discoverableclient/compare');

        await screen.findByTestId('compare-content');
        const back = screen.getByTestId('compare-close');
        expect(back).toHaveTextContent('Back to service');
        expect(back).toHaveClass('apiml-back-link');
        expect(back.parentElement).toHaveClass('compare-page', 'apiml-page');
    });

    it('flags two equal selections without requesting a comparison and clears the warning for a distinct pair', async () => {
        const fetchMock = installFetch();
        renderCompare(`/service/discoverableclient/compare?from=${enc(V1)}&to=${enc(V1)}`);

        expect(await screen.findByTestId('compare-validation')).toHaveTextContent(
            'Select two different API versions to compare.'
        );
        expect(screen.queryByTestId('compare-content')).not.toBeInTheDocument();
        expect((screen.getByTestId('compare-reverse') as HTMLButtonElement).disabled).toBe(true);
        expect(fetchMock.mock.calls.filter((call) => String(call[0]).includes('/apidoc/'))).toHaveLength(0);

        fireEvent.change(screen.getByTestId('compare-to'), { target: { value: V2 } });

        expect(await screen.findByTestId('compare-content')).toHaveTextContent(`${V1} -> ${V2}`);
        expect(screen.queryByTestId('compare-validation')).not.toBeInTheDocument();
        expect((screen.getByTestId('compare-reverse') as HTMLButtonElement).disabled).toBe(false);
        expect(screen.getByTestId('location')).toHaveTextContent(
            `/service/discoverableclient/compare?from=${enc(V1)}&to=${enc(V2)}`
        );
    });

    it('reverses the ordered pair and requests the reversed comparison', async () => {
        const fetchMock = installFetch();
        renderCompare(`/service/discoverableclient/compare?from=${enc(WS)}&to=${enc(V2)}`);

        expect(await screen.findByTestId('compare-content')).toHaveTextContent(`${WS} -> ${V2}`);
        fireEvent.click(screen.getByTestId('compare-reverse'));

        expect(screen.getByTestId('location')).toHaveTextContent(
            `/service/discoverableclient/compare?from=${enc(V2)}&to=${enc(WS)}`
        );
        expect(await screen.findByText(`${V2} -> ${WS}`)).toBeInTheDocument();
        const diffUrls = fetchMock.mock.calls
            .filter((call) => String(call[0]).includes('/apidoc/'))
            .map((call) => String(call[0]));
        expect(diffUrls).toEqual([
            expect.stringContaining(`/apidoc/discoverableclient/${enc(WS)}/${enc(V2)}`),
            expect.stringContaining(`/apidoc/discoverableclient/${enc(V2)}/${enc(WS)}`),
        ]);
    });

    it('restores the selected version of the service page when the comparison is closed', async () => {
        installFetch();
        renderCompare(`/service/discoverableclient/compare?from=${enc(WS)}&to=${enc(V2)}`);

        await screen.findByTestId('compare-content');
        fireEvent.click(screen.getByTestId('compare-close'));

        expect(screen.getByTestId('service-page')).toBeInTheDocument();
        expect(screen.getByTestId('location')).toHaveTextContent(`/service/discoverableclient?version=${enc(WS)}`);
    });

    it('returns to the plain service page when closing a comparison rooted at the default version', async () => {
        installFetch();
        renderCompare(`/service/discoverableclient/compare?from=${enc(V1)}&to=${enc(V2)}`);

        await screen.findByTestId('compare-content');
        fireEvent.click(screen.getByTestId('compare-close'));

        expect(screen.getByTestId('location')).toHaveTextContent(/^\/service\/discoverableclient$/);
    });

    it('returns to the remembered prior selection passed by the service page on close', async () => {
        installFetch();
        renderCompare({
            pathname: '/service/discoverableclient/compare',
            search: `?from=${enc(V1)}&to=${enc(V2)}`,
            state: { returnVersion: V2 },
        });

        await screen.findByTestId('compare-content');
        expect(screen.getByTestId('compare-close')).toHaveAttribute(
            'href',
            `/service/discoverableclient?version=${enc(V2)}`
        );
        fireEvent.click(screen.getByTestId('compare-close'));

        expect(screen.getByTestId('service-page')).toBeInTheDocument();
        expect(screen.getByTestId('location')).toHaveTextContent(`/service/discoverableclient?version=${enc(V2)}`);
    });

    it('never lets an older comparison response overwrite a newer selection, even across a service poll', async () => {
        const pendingDiffs: Array<{ url: string; resolve: (response: Response) => void }> = [];
        let serviceCalls = 0;
        const fetchMock: jest.Mock = jest.fn((input: RequestInfo | URL) => {
            const url = String(input);
            if (url.includes('/apidoc/')) {
                return new Promise<Response>((resolve) => {
                    pendingDiffs.push({ url, resolve });
                });
            }
            serviceCalls += 1;
            return Promise.resolve(jsonResponse(service()));
        });
        global.fetch = fetchMock as unknown as typeof fetch;

        const { client } = renderCompare(`/service/discoverableclient/compare?from=${enc(V1)}&to=${enc(V2)}`);
        await waitFor(() => expect(pendingDiffs).toHaveLength(1));
        expect(pendingDiffs[0].url).toContain(`/apidoc/discoverableclient/${enc(V1)}/${enc(V2)}`);

        fireEvent.change(screen.getByTestId('compare-to'), { target: { value: WS } });
        await waitFor(() => expect(pendingDiffs).toHaveLength(2));
        expect(pendingDiffs[1].url).toContain(`/apidoc/discoverableclient/${enc(V1)}/${enc(WS)}`);

        await act(async () => {
            pendingDiffs[1].resolve(htmlResponse('<h1>Newer comparison</h1>'));
        });
        expect(await screen.findByTestId('compare-content')).toHaveTextContent('Newer comparison');

        const serviceCallsBeforePoll = serviceCalls;
        await act(async () => {
            await client.refetchQueries({
                queryKey: catalogKeys.service(1, effectiveGateway(), 'discoverableclient'),
            });
        });
        expect(serviceCalls).toBeGreaterThan(serviceCallsBeforePoll);
        expect(screen.getByTestId('location')).toHaveTextContent(
            `/service/discoverableclient/compare?from=${enc(V1)}&to=${enc(WS)}`
        );
        expect(screen.getByTestId('compare-content')).toHaveTextContent('Newer comparison');
        expect(pendingDiffs).toHaveLength(2);

        await act(async () => {
            pendingDiffs[0].resolve(htmlResponse('<h1>Older comparison</h1>'));
        });
        expect(screen.getByTestId('compare-content')).toHaveTextContent('Newer comparison');
        expect(screen.queryByText('Older comparison')).not.toBeInTheDocument();
    });

    it('reports a failed comparison and retries it on demand', async () => {
        let attempt = 0;
        const fetchMock: jest.Mock = jest.fn((input: RequestInfo | URL) => {
            const url = String(input);
            if (url.includes('/apidoc/')) {
                attempt += 1;
                if (attempt === 1) {
                    return Promise.resolve(
                        jsonResponse({ messages: [{ messageNumber: 'ZWEAC105E', messageContent: 'Diff failed' }] }, 500)
                    );
                }
                return Promise.resolve(htmlResponse('<h1>Recovered comparison</h1>'));
            }
            return Promise.resolve(jsonResponse(service()));
        });
        global.fetch = fetchMock as unknown as typeof fetch;

        renderCompare(`/service/discoverableclient/compare?from=${enc(V1)}&to=${enc(V2)}`);

        const error = await screen.findByTestId('compare-error');
        expect(error).toHaveTextContent('ZWEAC105E');
        fireEvent.click(screen.getByTestId('compare-retry'));
        expect(await screen.findByTestId('compare-content')).toHaveTextContent('Recovered comparison');
    });

    it('explains that a service with fewer than two versions cannot be compared', async () => {
        const fetchMock = installFetch(() =>
            jsonResponse(service({ apiVersions: [V1], defaultApiVersion: V1, apis: { [V1]: api('1.0.0') } }))
        );
        renderCompare('/service/discoverableclient/compare');

        expect(await screen.findByTestId('compare-unavailable')).toHaveTextContent(
            'This service provides fewer than two API versions, so there is nothing to compare.'
        );
        expect(screen.queryByTestId('compare-from')).not.toBeInTheDocument();
        expect(fetchMock.mock.calls.filter((call) => String(call[0]).includes('/apidoc/'))).toHaveLength(0);
    });

    it('reports a missing service and expires the session on a refused service request', async () => {
        installFetch(() => jsonResponse({ messages: [] }, 404));
        const first = renderCompare('/service/missing/compare');
        expect(await screen.findByTestId('compare-service-not-found')).toHaveTextContent('Service not found');
        first.unmount();

        const markSessionExpired = jest.fn();
        sessionMock.mockReturnValue({ generation: 1, markSessionExpired, status: 'authenticated' });
        installFetch(() => jsonResponse({ messages: [] }, 401));
        renderCompare('/service/discoverableclient/compare');
        expect(await screen.findByTestId('compare-service-error')).toBeInTheDocument();
        await waitFor(() => expect(markSessionExpired).toHaveBeenCalledTimes(1));
    });
});
