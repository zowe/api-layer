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
import { MemoryRouter, Route, Routes, useLocation } from 'react-router';
import '@testing-library/jest-dom';
import { AppProviders } from '../../app/AppProviders';
import { createTestQueryClient } from '../../app/test-utils';
import { useSession } from '../auth/session';
import { rememberCatalogSearch, resetCatalogMemory } from '../catalog/catalogMemory';
import ServiceDetailsPage from './ServiceDetailsPage';

jest.mock('../auth/session', () => ({ useSession: jest.fn() }));
jest.mock('./ServiceDocsPanel', () => ({
    __esModule: true,
    default: ({ service: docsService, tiles }: { service: { serviceId: string }; tiles: unknown[] }) => (
        <div data-testid="docs-panel" data-service={docsService.serviceId} data-tiles={String(tiles.length)} />
    ),
}));

function api(overrides: Record<string, unknown> = {}) {
    return {
        apiId: 'zowe.apiml.apicatalog',
        gatewayUrl: 'apicatalog/api/v1',
        version: '1.0.0',
        swaggerUrl: null,
        graphqlUrl: null,
        documentationUrl: null,
        codeSnippet: [],
        defaultApi: true,
        ...overrides,
    };
}

function service(overrides: Record<string, unknown> = {}) {
    return {
        serviceId: 'apicatalog',
        title: 'API Catalog',
        description: 'The API Catalog description',
        tileDescription: 'Catalog tile',
        status: 'UP',
        secured: true,
        baseUrl: 'https://host:10010/apicatalog',
        homePageUrl: 'https://host:10010/apicatalog/ui/v1',
        basePath: '/apicatalog/api/v1',
        apiDoc: '{}',
        defaultApiVersion: 'v1',
        apiDocErrorMessage: null,
        apiVersions: ['v1'],
        sso: true,
        ssoAllInstances: true,
        apis: { 'zowe.apiml.apicatalog v1': api() },
        instances: ['localhost:apicatalog:10010'],
        ...overrides,
    };
}

function container(services: unknown[], overrides: Record<string, unknown> = {}) {
    return {
        id: 'apiml',
        title: 'API ML Services',
        description: '',
        version: '1.0.0',
        status: 'UP',
        sso: true,
        hideServiceInfo: false,
        totalServices: null,
        activeServices: null,
        customStyleConfig: null,
        services,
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

const CONTAINERS = [
    container([
        service(),
        service({ serviceId: 'zosmf', title: 'z/OSMF', status: 'DOWN' }),
        service({ serviceId: 'gateway', title: 'API Gateway' }),
    ]),
];

function installFetch(
    serviceResponse: () => Promise<Response>,
    containersResponse: () => Promise<Response> = () => Promise.resolve(jsonResponse(CONTAINERS))
) {
    const fetchMock = jest.fn((url: string) => {
        const requested = String(url);
        if (requested.endsWith('/containers')) {
            return containersResponse();
        }
        if (requested.includes('/services/')) {
            return serviceResponse();
        }
        return Promise.resolve(jsonResponse({ messages: [] }, 404));
    });
    global.fetch = fetchMock as unknown as typeof fetch;
    return fetchMock;
}

function LocationProbe() {
    const location = useLocation();
    return <div data-testid="location">{`${location.pathname}${location.search}`}</div>;
}

function renderDetails(entry = '/service/apicatalog') {
    const client = createTestQueryClient();
    return render(
        <AppProviders client={client}>
            <MemoryRouter initialEntries={[entry]}>
                <Routes>
                    <Route path="/service/:serviceId" element={<ServiceDetailsPage />} />
                    <Route path="/catalog" element={<div data-testid="catalog-route" />} />
                </Routes>
                <LocationProbe />
            </MemoryRouter>
        </AppProviders>
    );
}

const sessionMock = useSession as jest.Mock;

describe('Service details page', () => {
    beforeEach(() => {
        resetCatalogMemory();
        sessionMock.mockReset();
        sessionMock.mockReturnValue({ generation: 1, markSessionExpired: jest.fn(), status: 'authenticated' });
        installFetch(() => Promise.resolve(jsonResponse(service())));
    });

    it('shows the title, description, metadata, documentation and the API documentation panel', async () => {
        installFetch(() =>
            Promise.resolve(
                jsonResponse(
                    service({
                        apis: {
                            'zowe.apiml.apicatalog v1': api({ documentationUrl: 'https://docs.example/catalog' }),
                        },
                    })
                )
            )
        );
        renderDetails();

        expect(await screen.findByTestId('service-title')).toHaveTextContent('API Catalog');
        expect(screen.getByTestId('service-status')).toHaveTextContent('Running');
        expect(screen.getByTestId('service-description')).toHaveTextContent('The API Catalog description');
        expect(screen.getByTestId('service-id')).toHaveTextContent('apicatalog');
        expect(screen.getByTestId('api-id')).toHaveTextContent('zowe.apiml.apicatalog');
        expect(screen.getByTestId('base-path')).toHaveTextContent('/apicatalog/api/v1');
        expect(screen.getByTestId('sso')).toHaveTextContent('Supported');
        expect(screen.getByTestId('instance-url')).toHaveTextContent('https://host:10010/apicatalog');
        expect(screen.getByTestId('service-homepage')).toHaveAttribute('href', 'https://host:10010/apicatalog/ui/v1');
        expect(screen.getByTestId('service-homepage')).toHaveAttribute('target', '_blank');
        expect(screen.getByTestId('service-homepage')).toHaveAttribute('rel', 'noreferrer noopener');
        expect(screen.getByTestId('service-documentation')).toHaveTextContent(
            'Documentation for zowe.apiml.apicatalog'
        );
        expect(screen.getByTestId('docs-panel')).toHaveAttribute('data-service', 'apicatalog');
        expect(screen.getByTestId('docs-panel')).toHaveAttribute('data-tiles', '1');
        expect(screen.getByTestId('go-back-button')).toHaveTextContent('Back to catalog');
    });

    it('falls back to the container tile description when the service registers no description', async () => {
        installFetch(() =>
            Promise.resolve(jsonResponse(service({ description: '', tileDescription: 'Catalog tile' })))
        );
        renderDetails();

        expect(await screen.findByTestId('service-description')).toHaveTextContent('Catalog tile');
    });

    it('links back to the catalog and restores the last catalog filters', async () => {
        rememberCatalogSearch('?q=cache&status=UP');
        renderDetails();

        const back = await screen.findByTestId('go-back-button');
        expect(back).toHaveAttribute('href', '/catalog?q=cache&status=UP');

        fireEvent.click(back);

        expect(await screen.findByTestId('catalog-route')).toBeInTheDocument();
        expect(screen.getByTestId('location')).toHaveTextContent('/catalog?q=cache&status=UP');
    });

    it('puts the way back above both columns and takes its position from the shared page container', async () => {
        const view = renderDetails();
        await screen.findByTestId('service-title');

        const page = view.container.querySelector('.service-details-page') as HTMLElement;
        expect(page).toHaveClass('apiml-page');
        const back = screen.getByTestId('go-back-button');
        expect(back).toHaveClass('apiml-back-link');
        expect(back.parentElement).toBe(page);
        expect(back.nextElementSibling).toHaveClass('service-details-layout');
    });

    it('marks the status with the class of its state', async () => {
        renderDetails();
        expect(await screen.findByTestId('service-status')).toHaveClass('service-status', 'service-status-up');
    });

    it('opens the service list from the Switch service toggle and closes it on Escape, returning focus', async () => {
        renderDetails();
        await screen.findByTestId('service-title');

        const sidebar = screen.getByRole('navigation', { name: 'Services' });
        const toggle = within(sidebar).getByRole('button', { name: 'Switch service' });
        expect(toggle).toHaveAttribute('aria-expanded', 'false');
        expect(toggle).toHaveAttribute('aria-controls', 'service-sidebar-body');
        expect(document.getElementById('service-sidebar-body')).toContainElement(
            within(sidebar).getByRole('link', { name: 'API Gateway' })
        );
        expect(sidebar).not.toHaveClass('is-open');

        fireEvent.click(toggle);
        expect(toggle).toHaveAttribute('aria-expanded', 'true');
        expect(sidebar).toHaveClass('is-open');

        const search = screen.getByLabelText('Search services', { selector: 'input#service-sidebar-search' });
        search.focus();
        fireEvent.keyDown(search, { key: 'Escape' });
        expect(toggle).toHaveAttribute('aria-expanded', 'false');
        expect(sidebar).not.toHaveClass('is-open');
        // The focused field is hidden with the list, so focus returns to the toggle.
        expect(toggle).toHaveFocus();

        // Other keys leave the open list alone, and Escape outside the list does not steal focus.
        fireEvent.click(toggle);
        fireEvent.keyDown(search, { key: 'Enter' });
        expect(sidebar).toHaveClass('is-open');
        const back = screen.getByTestId('go-back-button');
        back.focus();
        fireEvent.keyDown(document.body, { key: 'Escape' });
        expect(sidebar).not.toHaveClass('is-open');
        expect(back).toHaveFocus();
    });

    it('closes the open service list when another service is chosen or the pointer goes elsewhere', async () => {
        renderDetails();
        await screen.findByTestId('service-title');
        const sidebar = screen.getByRole('navigation', { name: 'Services' });
        const toggle = within(sidebar).getByRole('button', { name: 'Switch service' });

        fireEvent.click(toggle);
        fireEvent.mouseDown(within(sidebar).getByRole('link', { name: 'API Gateway' }));
        // A press inside the list keeps it open, so the link can still be followed.
        expect(sidebar).toHaveClass('is-open');
        const gateway = within(sidebar).getByRole('link', { name: 'API Gateway' });
        gateway.focus();
        fireEvent.click(gateway);
        await waitFor(() => expect(screen.getByTestId('location')).toHaveTextContent('/service/gateway'));
        expect(toggle).toHaveAttribute('aria-expanded', 'false');
        expect(sidebar).not.toHaveClass('is-open');
        // The chosen link is hidden with the list, so focus moves to the toggle.
        expect(toggle).toHaveFocus();

        fireEvent.click(toggle);
        expect(sidebar).toHaveClass('is-open');
        fireEvent.mouseDown(screen.getByTestId('location'));
        expect(toggle).toHaveAttribute('aria-expanded', 'false');
        expect(sidebar).not.toHaveClass('is-open');
    });

    it('leaves the focus on the chosen link when the service list was never opened (wide screens)', async () => {
        renderDetails();
        await screen.findByTestId('service-title');
        const sidebar = screen.getByRole('navigation', { name: 'Services' });

        const gateway = within(sidebar).getByRole('link', { name: 'API Gateway' });
        gateway.focus();
        fireEvent.click(gateway);
        await waitFor(() => expect(screen.getByTestId('location')).toHaveTextContent('/service/gateway'));

        expect(within(sidebar).getByRole('link', { name: 'API Gateway' })).toHaveFocus();
    });

    it('folds the service facts behind a toggle that names the list it controls', async () => {
        renderDetails();
        await screen.findByTestId('service-title');

        const toggle = screen.getByRole('button', { name: 'Service details' });
        const facts = document.getElementById('service-facts') as HTMLElement;
        expect(toggle).toHaveAttribute('aria-controls', 'service-facts');
        expect(toggle).toHaveAttribute('aria-expanded', 'false');
        expect(facts).toContainElement(screen.getByTestId('service-id'));
        expect(facts.parentElement).not.toHaveClass('is-open');

        fireEvent.click(toggle);
        expect(toggle).toHaveAttribute('aria-expanded', 'true');
        expect(facts.parentElement).toHaveClass('service-facts', 'is-open');

        fireEvent.click(toggle);
        expect(toggle).toHaveAttribute('aria-expanded', 'false');
        expect(facts.parentElement).not.toHaveClass('is-open');
    });

    it('lets the user search the service navigation and marks the current service', async () => {
        renderDetails();
        await screen.findByTestId('service-title');

        const sidebar = screen.getByRole('navigation', { name: 'Services' });
        expect(
            within(sidebar)
                .getAllByRole('link')
                .map((link) => link.textContent)
        ).toEqual(['API Catalog', 'API Gateway', 'z/OSMF']);
        expect(within(sidebar).getByRole('link', { name: 'API Catalog' })).toHaveAttribute('aria-current', 'page');
        expect(within(sidebar).getByRole('link', { name: 'API Gateway' })).not.toHaveAttribute('aria-current');

        fireEvent.change(screen.getByLabelText('Search services', { selector: 'input#service-sidebar-search' }), {
            target: { value: 'gate' },
        });
        expect(
            within(sidebar)
                .getAllByRole('link')
                .map((link) => link.textContent)
        ).toEqual(['API Gateway']);

        fireEvent.change(screen.getByLabelText('Search services', { selector: 'input#service-sidebar-search' }), {
            target: { value: 'nothing' },
        });
        expect(screen.getByTestId('sidebar-no-match')).toHaveTextContent('No services match this search.');
    });

    it('keeps the service list visible while the details are still loading', async () => {
        let answer: (response: Response) => void = () => {};
        installFetch(
            () =>
                new Promise<Response>((resolve) => {
                    answer = resolve;
                })
        );
        renderDetails();

        expect(await screen.findByTestId('service-loading')).toHaveTextContent('Loading service details…');
        const sidebar = screen.getByRole('navigation', { name: 'Services' });
        await waitFor(() => expect(within(sidebar).getAllByRole('link')).toHaveLength(3));
        expect(screen.getByTestId('service-loading')).toBeInTheDocument();

        answer(jsonResponse(service()));
        expect(await screen.findByTestId('service-title')).toHaveTextContent('API Catalog');
        expect(screen.queryByTestId('service-loading')).not.toBeInTheDocument();
    });

    it('keeps the homepage element addressable but disables the link when the service is down', async () => {
        installFetch(() => Promise.resolve(jsonResponse(service({ status: 'DOWN' }))));
        renderDetails();

        expect(await screen.findByTestId('service-status')).toHaveTextContent('Unavailable');
        // The homepage control keeps its stable test id; only its behaviour changes with the status.
        const disabled = screen.getByTestId('service-homepage');
        expect(disabled).toHaveAttribute('aria-disabled', 'true');
        expect(disabled).toHaveTextContent('Service homepage');
        expect(disabled).not.toHaveAttribute('href');
        expect(screen.queryByRole('link', { name: 'Service homepage' })).not.toBeInTheDocument();
    });

    it('honors hideServiceInfo for the instance details', async () => {
        installFetch(() => Promise.resolve(jsonResponse(service())));
        render(
            <AppProviders client={createTestQueryClient()}>
                <MemoryRouter initialEntries={['/service/apicatalog']}>
                    <Routes>
                        <Route path="/service/:serviceId" element={<ServiceDetailsPage />} />
                    </Routes>
                </MemoryRouter>
            </AppProviders>
        );

        expect(await screen.findByTestId('instance-url')).toHaveTextContent('https://host:10010/apicatalog');
    });

    it('hides the instance URL when the catalog tile sets hideServiceInfo', async () => {
        installFetch(
            () => Promise.resolve(jsonResponse(service())),
            () => Promise.resolve(jsonResponse([container([service()], { hideServiceInfo: true })]))
        );
        renderDetails();

        expect(await screen.findByTestId('instance-url')).toHaveTextContent('');
        expect(screen.getByTestId('api-id')).toHaveTextContent('zowe.apiml.apicatalog');
    });

    it('renders the registered base path for an additional gateway (apiml2)', async () => {
        installFetch(() =>
            Promise.resolve(
                jsonResponse(
                    service({
                        serviceId: 'apiml2',
                        title: 'API Gateway (apiml2)',
                        basePath: '/apiml2',
                        defaultApiVersion: 'v1',
                        apis: { v1: api({ gatewayUrl: 'gateway/api/v1', apiId: 'zowe.apiml.gateway' }) },
                    })
                )
            )
        );
        renderDetails('/service/apiml2');

        expect(await screen.findByTestId('base-path')).toHaveTextContent(/^\/apiml2$/);
    });

    it('renders the registered base path of the primary gateway (/)', async () => {
        installFetch(() =>
            Promise.resolve(
                jsonResponse(
                    service({
                        serviceId: 'gateway',
                        title: 'API Gateway',
                        basePath: '/',
                        defaultApiVersion: 'v1',
                        apis: { v1: api({ gatewayUrl: 'gateway/api/v1', apiId: 'zowe.apiml.gateway' }) },
                    })
                )
            )
        );
        renderDetails('/service/gateway');

        expect(await screen.findByTestId('base-path')).toHaveTextContent(/^\/$/);
    });

    it('shows a distinct not-found state and keeps the service list', async () => {
        const fetchMock = installFetch(() => Promise.resolve(jsonResponse({ messages: [] }, 404)));
        renderDetails('/service/missing');

        const notFound = await screen.findByTestId('service-not-found');
        expect(notFound).toHaveTextContent('Service not found');
        expect(notFound).toHaveTextContent('The service "missing" is not registered with API discovery.');
        expect(within(screen.getByRole('navigation', { name: 'Services' })).getAllByRole('link')).toHaveLength(3);

        // The 404 ends that poll: no retry and no further request for the missing service.
        const serviceCalls = () => fetchMock.mock.calls.filter((call) => String(call[0]).includes('/services/missing'));
        expect(serviceCalls()).toHaveLength(1);
        await new Promise((resolve) => {
            setTimeout(resolve, 50);
        });
        expect(serviceCalls()).toHaveLength(1);
        expect(sessionMock().markSessionExpired).not.toHaveBeenCalled();
    });

    it('reports a permission denial separately', async () => {
        installFetch(() => Promise.resolve(jsonResponse({ messages: [] }, 403)));
        renderDetails();

        expect(await screen.findByTestId('service-forbidden')).toHaveTextContent(
            'You do not have permission to view this service.'
        );
    });

    it('reports a failed request and retries it on demand', async () => {
        let call = 0;
        installFetch(() => {
            call += 1;
            return call === 1
                ? Promise.resolve(
                      jsonResponse({ messages: [{ messageNumber: 'ZWEAM101E', messageContent: 'Boom' }] }, 500)
                  )
                : Promise.resolve(jsonResponse(service()));
        });
        renderDetails();

        const error = await screen.findByTestId('service-error');
        expect(error).toHaveAttribute('data-diagnostic-kind', 'request-failed');
        expect(error).toHaveTextContent('Details for service "apicatalog" could not be retrieved.');
        expect(screen.getByTestId('service-error-message')).toHaveTextContent('ZWEAM101E');
        expect(screen.getByTestId('service-error-number')).toHaveTextContent('ZWEAM101E');
        expect(error).toHaveTextContent('Try again. If the problem persists');

        fireEvent.click(screen.getByTestId('service-retry'));
        expect(await screen.findByTestId('service-title')).toHaveTextContent('API Catalog');
    });

    it('reports a registered but unavailable service with its cause, action and instance while navigation stays usable', async () => {
        const down = service({
            serviceId: 'zosmf',
            title: 'z/OSMF',
            status: 'DOWN',
            baseUrl: 'https://host:10010/zosmf',
        });
        installFetch(
            () => Promise.resolve(jsonResponse(down)),
            () => Promise.resolve(jsonResponse([container([service(), down, service({ serviceId: 'gateway' })])]))
        );
        renderDetails('/service/zosmf');

        const notice = await screen.findByTestId('service-unavailable');
        expect(notice).toHaveAttribute('role', 'status');
        expect(notice).toHaveTextContent('Service unavailable');
        expect(notice).toHaveTextContent('The service "zosmf" is registered but not running');
        expect(notice).toHaveTextContent('Check again later');
        expect(screen.getByTestId('service-unavailable-instance')).toHaveTextContent(
            'Instance: https://host:10010/zosmf'
        );
        expect(screen.getByTestId('service-status')).toHaveTextContent('Unavailable');
        expect(screen.getByTestId('go-back-button')).toBeInTheDocument();
        expect(within(screen.getByRole('navigation', { name: 'Services' })).getAllByRole('link')).toHaveLength(3);
    });

    it('hides the instance of an unavailable service when hideServiceInfo is set', async () => {
        const down = service({ serviceId: 'zosmf', title: 'z/OSMF', status: 'DOWN' });
        installFetch(
            () => Promise.resolve(jsonResponse(down)),
            () => Promise.resolve(jsonResponse([container([down], { hideServiceInfo: true })]))
        );
        renderDetails('/service/zosmf');

        expect(await screen.findByTestId('service-unavailable')).toBeInTheDocument();
        expect(screen.queryByTestId('service-unavailable-instance')).not.toBeInTheDocument();
    });

    it('expires the session when the details request is refused with 401', async () => {
        const markSessionExpired = jest.fn();
        sessionMock.mockReturnValue({ generation: 1, markSessionExpired, status: 'authenticated' });
        installFetch(() => Promise.resolve(jsonResponse({ messages: [] }, 401)));
        renderDetails();

        await screen.findByTestId('service-error');
        await waitFor(() => expect(markSessionExpired).toHaveBeenCalledTimes(1));
    });
});
