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
import { MemoryRouter, Route, Routes, useLocation, useNavigationType } from 'react-router';
import '@testing-library/jest-dom';
import { AppProviders } from '../../app/AppProviders';
import { createTestQueryClient } from '../../app/test-utils';
import { useSession } from '../auth/session';
import { customUIStyle } from '../../utils/utilFunctions';
import CatalogPage from './CatalogPage';
import { catalogReturnPath, resetCatalogMemory } from './catalogMemory';

jest.mock('../auth/session', () => ({ useSession: jest.fn() }));
jest.mock('./CatalogActions', () => ({ __esModule: true, default: () => null }));
jest.mock('../../utils/utilFunctions', () => ({ customUIStyle: jest.fn() }));

const CONTAINERS = [
    {
        id: 'static',
        title: 'Static API Services',
        description: 'Static definitions',
        version: '1.0.0',
        status: 'UP',
        sso: true,
        hideServiceInfo: false,
        customStyleConfig: { headerColor: '#102f60' },
        services: [
            {
                serviceId: 'zosmf',
                title: 'z/OSMF',
                description: '',
                status: 'DOWN',
                sso: true,
                secured: true,
                baseUrl: 'https://host:10010/zosmf',
                homePageUrl: '',
                basePath: '/zosmf',
                apis: {},
                instances: [],
                apiVersions: [],
            },
            {
                serviceId: 'apicatalog',
                title: 'API Catalog',
                description: '',
                status: 'UP',
                sso: true,
                secured: true,
                baseUrl: 'https://host:10010/apicatalog',
                homePageUrl: '',
                basePath: '/apicatalog/api/v1',
                apis: {},
                instances: [],
                apiVersions: [],
            },
            {
                serviceId: 'sample',
                title: 'Sample Service',
                description: '',
                status: 'DOWN',
                sso: false,
                secured: false,
                baseUrl: '',
                homePageUrl: '',
                basePath: '',
                apis: {},
                instances: [],
                apiVersions: [],
            },
        ],
    },
    {
        id: 'gateways',
        title: 'Gateway services',
        services: [
            {
                serviceId: 'apigateway',
                title: 'API Gateway',
                description: '',
                status: 'UP',
                sso: false,
                secured: true,
                baseUrl: 'https://host:10010/gateway',
                homePageUrl: '',
                basePath: '/gateway/api/v1',
                apis: {},
                instances: [],
                apiVersions: [],
            },
        ],
    },
];

function jsonResponse(body: unknown, status = 200): Response {
    return {
        ok: status >= 200 && status < 300,
        status,
        statusText: '',
        headers: { get: () => 'application/json' },
        text: () => Promise.resolve(body === undefined ? '' : JSON.stringify(body)),
    } as unknown as Response;
}

function installFetch(handler: () => Promise<Response>) {
    const fetchMock = jest.fn(() => handler());
    global.fetch = fetchMock as unknown as typeof fetch;
    return fetchMock;
}

function LocationProbe() {
    const location = useLocation();
    const navigationType = useNavigationType();
    return (
        <div data-testid="location" data-navigation={navigationType}>
            {`${location.pathname}${location.search}`}
        </div>
    );
}

function renderCatalog(entry = '/catalog') {
    const client = createTestQueryClient();
    const utils = render(
        <AppProviders client={client}>
            <MemoryRouter initialEntries={[entry]}>
                <Routes>
                    <Route path="/catalog" element={<CatalogPage />} />
                    <Route path="/service/*" element={<div data-testid="service-route" />} />
                </Routes>
                <LocationProbe />
            </MemoryRouter>
        </AppProviders>
    );
    return { client, ...utils };
}

const sessionMock = useSession as jest.Mock;
const styleMock = customUIStyle as jest.Mock;

describe('API Catalog page', () => {
    beforeEach(() => {
        resetCatalogMemory();
        sessionMock.mockReset();
        sessionMock.mockReturnValue({ generation: 1, markSessionExpired: jest.fn(), status: 'authenticated' });
        styleMock.mockReset();
        styleMock.mockResolvedValue(undefined);
        installFetch(() => Promise.resolve(jsonResponse(CONTAINERS)));
    });

    it('lists the services alphabetically with status text, SSO text, their tile and the result count', async () => {
        renderCatalog();

        const table = await screen.findByTestId('catalog-table');
        const rows = within(table).getAllByTestId('service-row');
        expect(rows).toHaveLength(4);
        expect(rows.map((row) => within(row).getByRole('link').textContent)).toEqual([
            'API Catalog',
            'API Gateway',
            'Sample Service',
            'z/OSMF',
        ]);
        expect(rows.map((row) => within(row).getAllByTestId('service-status')[0].textContent)).toEqual([
            'Running',
            'Running',
            'Unavailable',
            'Unavailable',
        ]);
        expect(rows.map((row) => within(row).getAllByTestId('service-sso')[0].textContent)).toEqual([
            'Supported',
            'Not supported',
            'Not supported',
            'Supported',
        ]);
        expect(rows[0]).toHaveTextContent('apicatalog');
        expect(rows[0]).toHaveTextContent('Static API Services');
        expect(rows[1]).toHaveTextContent('Gateway services');
        expect(screen.getByTestId('catalog-count')).toHaveTextContent('4 of 4 services');
        expect(styleMock).toHaveBeenCalledWith({ headerColor: '#102f60' });
    });

    it('gives the service ID, the group, the status and SSO a column of their own', async () => {
        renderCatalog();

        const table = await screen.findByRole('table', { name: 'Registered services' });
        expect(
            within(table)
                .getAllByRole('columnheader')
                .map((header) => header.textContent)
        ).toEqual(['Service', 'Service ID', 'Group', 'Status', 'SSO']);

        const rows = within(table).getAllByTestId('service-row');
        const first = within(rows[0]);
        // The name cell holds the name only, so IDs and groups line up whatever the name length.
        expect(first.getByRole('rowheader').textContent).toEqual('API Catalog');
        expect(first.getAllByRole('cell').map((cell) => cell.textContent)).toEqual([
            'apicatalog',
            'Static API Services',
            'Running',
            'Supported',
        ]);
        expect(first.getByTestId('service-row-id')).toHaveTextContent('apicatalog');
        expect(first.getByTestId('service-group')).toHaveTextContent('Static API Services');
    });

    it('marks each status with the class of its state and a missing group with a dash', async () => {
        installFetch(() =>
            Promise.resolve(
                jsonResponse([
                    {
                        id: 'untitled',
                        title: '',
                        services: [
                            { ...CONTAINERS[1].services[0], serviceId: 'up', title: 'Up', status: 'UP' },
                            { ...CONTAINERS[1].services[0], serviceId: 'down', title: 'Down', status: 'DOWN' },
                            { ...CONTAINERS[1].services[0], serviceId: 'other', title: 'Other', status: 'STARTING' },
                        ],
                    },
                ])
            )
        );
        renderCatalog();

        const table = await screen.findByTestId('catalog-table');
        const cells = within(table).getAllByTestId('service-status');
        // Sorted by name: Down, Other, Up. The text still carries the status; the class adds the marker.
        expect(cells.map((cell) => cell.textContent)).toEqual(['Unavailable', 'Unknown', 'Running']);
        expect(cells[0]).toHaveClass('catalog-status', 'catalog-status-down');
        expect(cells[1]).toHaveClass('catalog-status', 'catalog-status-unknown');
        expect(cells[2]).toHaveClass('catalog-status', 'catalog-status-up');
        within(table)
            .getAllByTestId('service-group')
            .forEach((cell) => expect(cell).toHaveTextContent('—'));
    });

    it('keeps the heading and the result count in one title row and the filters with the list they narrow', async () => {
        const { container } = renderCatalog();
        const table = await screen.findByTestId('catalog-table');

        // The page takes its width and gutter from the shared container, like the product header.
        expect(container.querySelector('.catalog-page')).toHaveClass('apiml-page');

        const titleRow = screen.getByRole('heading', { level: 1, name: 'API Catalog' }).parentElement as HTMLElement;
        expect(titleRow).toHaveClass('catalog-header');
        expect(within(titleRow).getByTestId('catalog-count')).toHaveTextContent('4 of 4 services');

        const panel = table.closest('.catalog-panel') as HTMLElement;
        expect(panel).not.toBeNull();
        expect(within(panel).getByRole('region', { name: 'Service filters' })).toContainElement(
            screen.getByLabelText('Search services')
        );
    });

    it('shows the first-load indicator before the service list arrives', async () => {
        let answer: (response: Response) => void = () => {};
        const fetchMock = installFetch(
            () =>
                new Promise<Response>((resolve) => {
                    answer = resolve;
                })
        );
        renderCatalog();

        expect(screen.getByTestId('catalog-loading')).toHaveTextContent('Loading the service list…');
        expect(screen.queryByTestId('catalog-table')).not.toBeInTheDocument();

        await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
        await act(async () => {
            answer(jsonResponse(CONTAINERS));
        });
        expect(await screen.findByTestId('catalog-table')).toBeInTheDocument();
        expect(screen.queryByTestId('catalog-loading')).not.toBeInTheDocument();
    });

    it('shows the empty registry state for a 204 answer', async () => {
        installFetch(() => Promise.resolve({ ok: true, status: 204 } as unknown as Response));
        renderCatalog();

        expect(await screen.findByTestId('catalog-empty')).toHaveTextContent('No services are registered yet');
        expect(screen.queryByTestId('catalog-table')).not.toBeInTheDocument();
        expect(screen.queryByTestId('catalog-count')).not.toBeInTheDocument();
    });

    it('searches title and id case-insensitively and writes q to the URL', async () => {
        renderCatalog();
        await screen.findByTestId('catalog-table');

        fireEvent.change(screen.getByLabelText('Search services'), { target: { value: 'CATALOG' } });
        await waitFor(() => expect(screen.getAllByTestId('service-row')).toHaveLength(1));
        expect(within(screen.getByTestId('catalog-table')).getByRole('link')).toHaveTextContent('API Catalog');
        expect(screen.getByTestId('catalog-count')).toHaveTextContent('1 of 4 services');
        expect(screen.getByTestId('location')).toHaveTextContent('/catalog?q=CATALOG');

        fireEvent.change(screen.getByLabelText('Search services'), { target: { value: 'zosmf' } });
        await waitFor(() =>
            expect(within(screen.getByTestId('catalog-table')).getByRole('link')).toHaveTextContent('z/OSMF')
        );
        expect((screen.getByLabelText('Search services') as HTMLInputElement).value).toEqual('zosmf');
    });

    it('reads the filters from the URL and combines status with the SSO filter', async () => {
        renderCatalog('/catalog?status=DOWN&sso=true');

        const table = await screen.findByTestId('catalog-table');
        expect(within(table).getAllByTestId('service-row')).toHaveLength(1);
        expect(within(table).getByRole('link')).toHaveTextContent('z/OSMF');
        expect((screen.getByLabelText('Service status') as HTMLSelectElement).value).toEqual('DOWN');
        expect((screen.getByLabelText('SSO only') as HTMLInputElement).checked).toBe(true);
        expect(screen.getByTestId('catalog-count')).toHaveTextContent('1 of 4 services');

        fireEvent.click(screen.getByLabelText('SSO only'));
        await waitFor(() => expect(screen.getAllByTestId('service-row')).toHaveLength(2));
        expect(screen.getByTestId('catalog-count')).toHaveTextContent('2 of 4 services');
        expect(screen.getByTestId('location')).toHaveTextContent('/catalog?status=DOWN');
    });

    it('clears every filter and the URL with the clear action', async () => {
        renderCatalog('/catalog?q=api&status=UP&sso=true');

        await screen.findByTestId('catalog-table');
        expect(screen.getByTestId('catalog-count')).toHaveTextContent('1 of 4 services');

        fireEvent.click(screen.getByRole('button', { name: 'Clear filters' }));

        await waitFor(() => expect(screen.getByTestId('catalog-count')).toHaveTextContent('4 of 4 services'));
        expect((screen.getByLabelText('Search services') as HTMLInputElement).value).toEqual('');
        expect((screen.getByLabelText('Service status') as HTMLSelectElement).value).toEqual('');
        expect((screen.getByLabelText('SSO only') as HTMLInputElement).checked).toBe(false);
        expect(screen.getByTestId('location')).toHaveTextContent('/catalog');
        expect(screen.queryByRole('button', { name: 'Clear filters' })).not.toBeInTheDocument();
    });

    it('replaces history while typing so Back does not replay every keystroke', async () => {
        renderCatalog();
        await screen.findByTestId('catalog-table');
        expect(screen.getByTestId('location')).toHaveAttribute('data-navigation', 'POP');

        fireEvent.change(screen.getByLabelText('Search services'), { target: { value: 'a' } });
        fireEvent.change(screen.getByLabelText('Search services'), { target: { value: 'ap' } });
        fireEvent.change(screen.getByLabelText('Search services'), { target: { value: 'api' } });

        await waitFor(() => expect(screen.getByTestId('location')).toHaveTextContent('/catalog?q=api'));
        // Every keystroke replaced the history entry instead of pushing one.
        expect(screen.getByTestId('location')).toHaveAttribute('data-navigation', 'REPLACE');
        expect(catalogReturnPath()).toEqual('/catalog?q=api');
    });

    it('shows the no-match state with a zero count when nothing matches', async () => {
        renderCatalog();
        await screen.findByTestId('catalog-table');

        fireEvent.change(screen.getByLabelText('Search services'), {
            target: { value: 'Oh freddled gruntbuggly' },
        });

        expect(await screen.findByTestId('catalog-no-match')).toHaveTextContent('No services match these filters.');
        expect(screen.getByTestId('catalog-count')).toHaveTextContent('0 of 4 services');
        expect(screen.queryByTestId('catalog-table')).not.toBeInTheDocument();
    });

    it('shows the background refresh without hiding the list and replaces the data', async () => {
        let call = 0;
        let answerSecond: (response: Response) => void = () => {};
        installFetch(() => {
            call += 1;
            if (call === 1) {
                return Promise.resolve(jsonResponse(CONTAINERS));
            }
            return new Promise<Response>((resolve) => {
                answerSecond = resolve;
            });
        });
        const { client } = renderCatalog();
        await screen.findByTestId('catalog-table');

        // Trigger the same background refetch the poll performs every period.
        let refetch: Promise<unknown> = Promise.resolve();
        act(() => {
            refetch = client.refetchQueries({ predicate: (query) => query.queryKey[2] === 'containers' });
        });

        expect(await screen.findByTestId('catalog-refreshing')).toHaveTextContent('Refreshing the service list…');
        expect(screen.getByTestId('catalog-table')).toBeInTheDocument();
        expect(screen.getByTestId('catalog-count')).toHaveTextContent('4 of 4 services');

        await act(async () => {
            answerSecond(jsonResponse([{ ...CONTAINERS[0], services: [CONTAINERS[0].services[1]] }]));
            await refetch;
        });

        await waitFor(() => expect(screen.getByTestId('catalog-count')).toHaveTextContent('1 of 1 services'));
        expect(screen.queryByTestId('catalog-refreshing')).not.toBeInTheDocument();
        expect(screen.getByRole('link', { name: 'API Catalog' })).toBeInTheDocument();
    });

    it('reports a refused catalog request and recovers through the retry action', async () => {
        let call = 0;
        installFetch(() => {
            call += 1;
            if (call === 1) {
                return Promise.resolve(
                    jsonResponse(
                        {
                            messages: [
                                { messageNumber: 'ZWEAS102E', messageContent: 'Forbidden', messageType: 'ERROR' },
                            ],
                        },
                        403
                    )
                );
            }
            return Promise.resolve(jsonResponse(CONTAINERS));
        });
        renderCatalog();

        const error = await screen.findByTestId('catalog-error');
        expect(error).toHaveAttribute('data-diagnostic-kind', 'permission');
        expect(error).toHaveTextContent('The service list could not be retrieved.');
        expect(screen.getByTestId('catalog-error-message')).toHaveTextContent('ZWEAS102E');
        expect(screen.getByTestId('catalog-error-number')).toHaveTextContent('ZWEAS102E');
        expect(error).toHaveTextContent('Ask an administrator for access');
        expect(sessionMock().markSessionExpired).not.toHaveBeenCalled();

        fireEvent.click(screen.getByTestId('catalog-retry'));

        expect(await screen.findByTestId('catalog-table')).toBeInTheDocument();
        expect(screen.queryByTestId('catalog-error')).not.toBeInTheDocument();
    });

    it('distinguishes a server failure from a permission refusal and keeps the message number, instance and action', async () => {
        installFetch(() =>
            Promise.resolve(
                jsonResponse(
                    {
                        messages: [
                            {
                                messageNumber: 'ZWEAM502E',
                                messageContent: 'The registry could not be read',
                                messageComponent: 'apiml-catalog',
                                messageInstanceId: 'catalog-1',
                            },
                        ],
                    },
                    500
                )
            )
        );
        renderCatalog();

        const error = await screen.findByTestId('catalog-error');
        expect(error).toHaveAttribute('data-diagnostic-kind', 'request-failed');
        expect(error).toHaveTextContent('Request failed');
        expect(screen.getByTestId('catalog-error-number')).toHaveTextContent('ZWEAM502E');
        expect(screen.getByTestId('catalog-error-instance')).toHaveTextContent('apiml-catalog · catalog-1');
        expect(error).toHaveTextContent('The server answered 500 ZWEAM502E: The registry could not be read');
        expect(error).toHaveTextContent('Try again. If the problem persists');
        expect(screen.getByTestId('catalog-error-copy')).toBeInTheDocument();
    });

    it('keeps the same alert element when a repeated background poll fails with the same diagnosis', async () => {
        let call = 0;
        let answer: (response: Response) => void = () => {};
        installFetch(() => {
            call += 1;
            if (call === 1) {
                return Promise.resolve(jsonResponse(CONTAINERS));
            }
            return new Promise<Response>((resolve) => {
                answer = resolve;
            });
        });
        const { client } = renderCatalog();
        await screen.findByTestId('catalog-table');
        const count = screen.getByTestId('catalog-count');

        const poll = () => {
            let pending: Promise<unknown> = Promise.resolve();
            act(() => {
                pending = client.refetchQueries({ predicate: (query) => query.queryKey[2] === 'containers' });
            });
            return pending;
        };
        const fail = () =>
            jsonResponse({ messages: [{ messageNumber: 'ZWEAS102E', messageContent: 'Forbidden' }] }, 403);

        const firstPoll = poll();
        await waitFor(() => expect(call).toEqual(2));
        await act(async () => {
            answer(fail());
            await firstPoll;
        });
        const alert = await screen.findByTestId('catalog-error');

        const secondPoll = poll();
        await waitFor(() => expect(call).toEqual(3));
        await act(async () => {
            answer(fail());
            await secondPoll;
        });

        expect(screen.getByTestId('catalog-error')).toBe(alert);
        expect(screen.getByTestId('catalog-count')).toBe(count);
        expect(count).toHaveTextContent('4 of 4 services');
        expect(alert).toHaveAttribute('data-diagnostic-kind', 'permission');
    });

    it('expires the session when the catalog request is refused with 401', async () => {
        const markSessionExpired = jest.fn();
        sessionMock.mockReturnValue({ generation: 1, markSessionExpired, status: 'authenticated' });
        installFetch(() => Promise.resolve(jsonResponse({ messages: [] }, 401)));
        renderCatalog();

        expect(await screen.findByTestId('catalog-error')).toBeInTheDocument();
        await waitFor(() => expect(markSessionExpired).toHaveBeenCalledTimes(1));
    });

    it('links every row to the service details route', async () => {
        renderCatalog();
        const table = await screen.findByTestId('catalog-table');

        fireEvent.click(within(table).getByRole('link', { name: 'API Catalog' }));

        expect(await screen.findByTestId('service-route')).toBeInTheDocument();
        expect(screen.getByTestId('location')).toHaveTextContent('/service/apicatalog');
    });
});
