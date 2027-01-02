/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { useState } from 'react';
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import type { CatalogContainer, CatalogService } from '../../api/catalog';
import { renderWithQueryClient } from '../../app/test-utils';
import SwaggerView from './SwaggerView';
import zaasRaw from './explorer/__fixtures__/zaas-api-doc.json';
import apicatalogRaw from '../../../mocked-backend/assets/apidoc/apicatalog.json';

/** OpenAPI 3 fixture: a copy of `zaas-service/src/main/resources/zaas-api-doc.json`. */
const ZAAS = zaasRaw as unknown as Record<string, unknown>;
/** Swagger 2 fixture: the API Catalog mock document served by the mock backend. */
const API_CATALOG = apicatalogRaw as unknown as Record<string, unknown>;

const KEY = 'zowe.apiml.gateway v1.0.0';

const SERVICE: CatalogService = {
    serviceId: 'gateway',
    title: 'API Gateway',
    description: '',
    tileDescription: '',
    status: 'UP',
    secured: true,
    baseUrl: 'https://host:10010/',
    homePageUrl: '',
    basePath: '/',
    apiDoc: null,
    defaultApiVersion: KEY,
    apiDocErrorMessage: null,
    apiVersions: [KEY],
    sso: false,
    ssoAllInstances: false,
    apis: {
        [KEY]: {
            apiId: 'zowe.apiml.gateway',
            gatewayUrl: 'gateway/api/v1',
            version: '1.0.0',
            swaggerUrl: null,
            graphqlUrl: null,
            documentationUrl: null,
            codeSnippet: [],
            defaultApi: true,
        },
    },
    instances: [],
};

const TILES: CatalogContainer[] = [
    {
        id: 'apiml',
        title: 'API ML',
        description: '',
        version: '1.0.0',
        status: 'UP',
        sso: false,
        hideServiceInfo: false,
        totalServices: null,
        activeServices: null,
        customStyleConfig: null,
        services: [],
    },
];

function jsonResponse(body: unknown): Response {
    return {
        ok: true,
        status: 200,
        statusText: '',
        headers: { get: () => 'application/json' },
        text: () => Promise.resolve(JSON.stringify(body)),
    } as unknown as Response;
}

function renderDocument(
    document: Record<string, unknown>,
    props: Partial<{ operationKey: string | null; onOperationChange: jest.Mock }> = {}
) {
    global.fetch = jest.fn(() => Promise.resolve(jsonResponse(document))) as unknown as typeof fetch;
    return renderWithQueryClient(
        <SwaggerView service={SERVICE} tiles={TILES} apiKey={KEY} documentKey={null} generation={1} {...props} />
    );
}

async function openExplorer(document: Record<string, unknown>, operationKey?: string | null) {
    renderDocument(document, operationKey === undefined ? {} : { operationKey });
    return screen.findByTestId('explorer', {}, { timeout: 5000 });
}

/** Host that owns the selected operation the way the service page owns `?op=` (the URL). */
function StatefulDocument({ initialOperationKey }: { initialOperationKey: string | null }) {
    const [operationKey, setOperationKey] = useState<string | null>(initialOperationKey);
    return (
        <>
            <SwaggerView
                service={SERVICE}
                tiles={TILES}
                apiKey={KEY}
                documentKey={null}
                generation={1}
                operationKey={operationKey}
                onOperationChange={(key) => setOperationKey(key ?? null)}
            />
            <button type="button" data-testid="host-clear-operation" onClick={() => setOperationKey(null)}>
                Clear operation
            </button>
        </>
    );
}

function renderStatefulDocument(document: Record<string, unknown>, initialOperationKey: string | null = null) {
    global.fetch = jest.fn(() => Promise.resolve(jsonResponse(document))) as unknown as typeof fetch;
    return renderWithQueryClient(<StatefulDocument initialOperationKey={initialOperationKey} />);
}

/**
 * jsdom has no layout, so the Explorer always measures 0px (narrow). Mocking ResizeObserver and
 * giving the Explorer root a wide clientWidth switches it to the two-column layout.
 */
function mockExplorerResizeObserver() {
    const callbacks: ResizeObserverCallback[] = [];
    const original = global.ResizeObserver;
    global.ResizeObserver = class {
        constructor(callback: ResizeObserverCallback) {
            callbacks.push(callback);
        }

        observe() {}

        unobserve() {}

        disconnect() {}
    } as unknown as typeof ResizeObserver;
    return {
        callbacks,
        restore: () => {
            global.ResizeObserver = original;
        },
    };
}

function setWideExplorer(explorer: HTMLElement, callbacks: ResizeObserverCallback[]) {
    Object.defineProperty(explorer, 'clientWidth', { configurable: true, value: 1100 });
    act(() => {
        callbacks.forEach((callback) => callback([], {} as ResizeObserver));
    });
}

function withDeprecated(operationPath: string, method: string): Record<string, unknown> {
    const paths = (ZAAS.paths ?? {}) as Record<string, Record<string, Record<string, unknown>>>;
    return {
        ...ZAAS,
        paths: {
            ...paths,
            [operationPath]: {
                ...paths[operationPath],
                [method]: { ...paths[operationPath][method], deprecated: true },
            },
        },
    };
}

function withOperation(
    operationPath: string,
    method: string,
    operation: Record<string, unknown>
): Record<string, unknown> {
    const paths = (API_CATALOG.paths ?? {}) as Record<string, Record<string, Record<string, unknown>>>;
    return {
        ...API_CATALOG,
        paths: {
            ...paths,
            [operationPath]: { ...paths[operationPath], [method]: operation },
        },
    };
}

function withFormDataParameter(
    operationPath: string,
    method: string,
    parameter: Record<string, unknown>
): Record<string, unknown> {
    const paths = (API_CATALOG.paths ?? {}) as Record<string, Record<string, Record<string, unknown>>>;
    const operation = paths[operationPath][method];
    const parameters = Array.isArray(operation.parameters) ? operation.parameters : [];
    return {
        ...API_CATALOG,
        paths: {
            ...paths,
            [operationPath]: {
                ...paths[operationPath],
                [method]: {
                    ...operation,
                    consumes: ['multipart/form-data'],
                    parameters: [...parameters, parameter],
                },
            },
        },
    };
}

function withResponseContent(
    operationPath: string,
    method: string,
    status: string,
    content: Record<string, unknown>
): Record<string, unknown> {
    const paths = (ZAAS.paths ?? {}) as Record<string, Record<string, Record<string, unknown>>>;
    const operation = paths[operationPath][method];
    const responses = operation.responses as Record<string, Record<string, unknown>>;
    return {
        ...ZAAS,
        paths: {
            ...paths,
            [operationPath]: {
                ...paths[operationPath],
                [method]: {
                    ...operation,
                    responses: { ...responses, [status]: { ...responses[status], content } },
                },
            },
        },
    };
}

describe('OpenAPI Explorer operation detail (E5)', () => {
    it('shows the heading, description, method badge and route and moves focus to the heading on selection', async () => {
        await openExplorer(ZAAS);

        const detail = screen.getByTestId('explorer-detail');
        const heading = within(detail).getByTestId('explorer-operation-heading');
        expect(heading).toHaveTextContent('Authenticate mainframe user credentials and return authentication token.');
        expect(within(detail).getByTestId('explorer-operation-description')).toHaveTextContent(
            'authenticate mainframe user credentials and return authentication token'
        );
        const route = within(detail).getByTestId('explorer-route');
        expect(route).toHaveTextContent('POST');
        expect(route).toHaveTextContent('/zaas/api/v1/auth/login');
        // The heading takes focus only when the selection moves, not on the first render.
        expect(heading).not.toHaveFocus();

        const rows = screen.getAllByTestId('explorer-operation');
        expect(rows[1]).toHaveAttribute('data-operation-id', 'validateUsingGET');
        fireEvent.click(rows[1]);

        await waitFor(() =>
            expect(screen.getByTestId('explorer-operation-heading')).toHaveTextContent(
                'Validate the authentication token and retrieve the associated user information.'
            )
        );
        expect(screen.getByTestId('explorer-operation-heading')).toHaveFocus();
    });

    it('moves focus to the heading when the first row opens the default selected operation on the narrow layout', async () => {
        await openExplorer(ZAAS);
        const explorer = screen.getByTestId('explorer');
        expect(explorer).not.toHaveClass('explorer-has-op');
        const firstRow = screen.getAllByTestId('explorer-operation')[0];
        firstRow.focus();
        expect(firstRow).toHaveFocus();

        fireEvent.click(firstRow);

        expect(explorer).toHaveClass('explorer-has-op');
        await waitFor(() => expect(screen.getByTestId('explorer-operation-heading')).toHaveFocus());
    });

    it('moves focus to the heading again when the same row is selected after Back', async () => {
        await openExplorer(ZAAS);
        const row = screen.getAllByTestId('explorer-operation')[0];
        row.focus();
        fireEvent.click(row);
        await waitFor(() => expect(screen.getByTestId('explorer-operation-heading')).toHaveFocus());

        fireEvent.click(screen.getByTestId('explorer-back'));
        expect(screen.getByTestId('explorer')).not.toHaveClass('explorer-has-op');
        expect(row).toHaveFocus();

        fireEvent.click(row);
        await waitFor(() => expect(screen.getByTestId('explorer-operation-heading')).toHaveFocus());
    });

    it('keeps focus in the operation search when the search phrase changes the default operation (OpenAPI 3)', async () => {
        await openExplorer(ZAAS);
        const heading = screen.getByTestId('explorer-operation-heading');
        expect(heading).toHaveTextContent('Authenticate mainframe user credentials and return authentication token.');
        const search = screen.getByTestId('explorer-search');
        search.focus();
        expect(search).toHaveFocus();

        fireEvent.change(search, { target: { value: 'ticket' } });

        // The filter changed the derived default (filtered[0]); that is not a selection.
        expect(screen.getByTestId('explorer-operation-heading')).toHaveTextContent(
            'Generate a passticket for the user associated with a token.'
        );
        expect(search).toHaveFocus();
        expect(screen.getByTestId('explorer-operation-heading')).not.toHaveFocus();
    });

    it('keeps focus in the method filter when it changes the default operation (OpenAPI 3)', async () => {
        await openExplorer(ZAAS);
        const methodFilter = screen.getByTestId('explorer-method-filter');
        methodFilter.focus();

        fireEvent.change(methodFilter, { target: { value: 'get' } });

        expect(screen.getByTestId('explorer-operation-heading')).toHaveTextContent(
            'Validate the authentication token and retrieve the associated user information.'
        );
        expect(methodFilter).toHaveFocus();
        expect(screen.getByTestId('explorer-operation-heading')).not.toHaveFocus();
    });

    it('keeps focus in the operation search when the search phrase changes the default operation (Swagger 2)', async () => {
        await openExplorer(API_CATALOG);
        expect(screen.getByTestId('explorer-operation-heading')).toHaveTextContent('Lists catalog dashboard tiles');
        const search = screen.getByTestId('explorer-search');
        search.focus();

        fireEvent.change(search, { target: { value: 'documentation' } });

        expect(screen.getByTestId('explorer-operation-heading')).toHaveTextContent(
            'Retrieves the API documentation for a specific service version'
        );
        expect(search).toHaveFocus();
        expect(screen.getByTestId('explorer-operation-heading')).not.toHaveFocus();
    });

    it('keeps focus in the method filter when it changes the default operation (Swagger 2)', async () => {
        const document = withOperation('/apicatalog/api/v1/containers', 'delete', {
            tags: ['API Catalog'],
            summary: 'Removes a dashboard tile',
            description: 'Removes the dashboard tile of a service',
            operationId: 'deleteAPIContainerUsingDELETE',
            produces: ['application/json'],
            parameters: [],
            responses: { 204: { description: 'No Content' } },
        });
        await openExplorer(document);
        const methodFilter = screen.getByTestId('explorer-method-filter');
        methodFilter.focus();

        fireEvent.change(methodFilter, { target: { value: 'delete' } });

        expect(screen.getByTestId('explorer-operation-heading')).toHaveTextContent('Removes a dashboard tile');
        expect(methodFilter).toHaveFocus();
        expect(screen.getByTestId('explorer-operation-heading')).not.toHaveFocus();
    });

    it.each([
        ['OpenAPI 3 wide', ZAAS, 'ticket', true],
        ['Swagger 2 wide', API_CATALOG, 'containers', true],
        ['OpenAPI 3 narrow', ZAAS, 'ticket', false],
        ['Swagger 2 narrow', API_CATALOG, 'containers', false],
    ])(
        'does not take focus when the detail mounts again after an earlier selection (%s)',
        async (_layout, document, matchingPhrase, wide) => {
            const observer = wide ? mockExplorerResizeObserver() : null;
            try {
                renderStatefulDocument(document);
                const explorer = await screen.findByTestId('explorer', {}, { timeout: 5000 });
                if (observer !== null) {
                    setWideExplorer(explorer, observer.callbacks);
                }

                // A user selection opens / moves the detail and takes focus.
                fireEvent.click(screen.getAllByTestId('explorer-operation')[1]);
                await waitFor(() => expect(screen.getByTestId('explorer-operation-heading')).toHaveFocus());

                // Browser Back clears the selected operation; the detail later unmounts through
                // zero results and mounts again when the search matches. On the wide layout the
                // detail pane stays visible through all of this, so a remount that wrongly took
                // focus would steal it from the search.
                fireEvent.click(screen.getByTestId('host-clear-operation'));
                const search = screen.getByTestId('explorer-search');
                search.focus();
                fireEvent.change(search, { target: { value: 'zzzqqq' } });
                expect(screen.queryByTestId('explorer-operation-heading')).not.toBeInTheDocument();

                fireEvent.change(search, { target: { value: matchingPhrase } });

                const heading = await screen.findByTestId('explorer-operation-heading');
                expect(search).toHaveFocus();
                expect(heading).not.toHaveFocus();
            } finally {
                observer?.restore();
            }
        }
    );

    it.each([
        ['OpenAPI 3', ZAAS, 'loginUsingPOST'],
        ['Swagger 2', API_CATALOG, 'getAllAPIContainersUsingGET'],
    ])(
        'moves focus to the heading when Next and another row are chosen while the detail is already open (%s)',
        async (_shape, document, initialKey) => {
            renderStatefulDocument(document, initialKey);
            await screen.findByTestId('explorer', {}, { timeout: 5000 });
            const heading = screen.getByTestId('explorer-operation-heading');
            expect(heading).not.toHaveFocus();

            const next = screen.getByTestId('explorer-next');
            next.focus();
            fireEvent.click(next);
            await waitFor(() => expect(screen.getByTestId('explorer-operation-heading')).toHaveFocus());

            const row = screen.getAllByTestId('explorer-operation')[1];
            row.focus();
            fireEvent.click(row);
            await waitFor(() => expect(screen.getByTestId('explorer-operation-heading')).toHaveFocus());
        }
    );

    it('breaks the route path after each slash without changing its text', async () => {
        await openExplorer(API_CATALOG);
        const path = screen.getByTestId('explorer-route').querySelector('.explorer-route-path');
        expect(path?.textContent).toBe('/apicatalog/api/v1/containers');
        expect(path?.querySelectorAll('wbr').length).toBe(4);
    });

    it('copies the route path and reports that it was copied', async () => {
        const writeText = jest.fn().mockResolvedValue(undefined);
        Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText } });
        await openExplorer(API_CATALOG);

        fireEvent.click(screen.getByTestId('explorer-copy-route'));

        expect(writeText).toHaveBeenCalledWith('/apicatalog/api/v1/containers');
        expect(await screen.findByTestId('explorer-copy-status')).toHaveTextContent('Copied');
        expect(screen.queryByTestId('explorer-route-fallback')).not.toBeInTheDocument();
    });

    it('falls back to selectable text when the clipboard refuses the copy', async () => {
        const writeText = jest.fn().mockRejectedValue(new Error('denied'));
        Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText } });
        await openExplorer(API_CATALOG);

        fireEvent.click(screen.getByTestId('explorer-copy-route'));

        const fallback = await screen.findByTestId('explorer-route-fallback');
        const input = within(fallback).getByTestId('explorer-route-fallback-input');
        expect(input).toHaveValue('/apicatalog/api/v1/containers');
        expect(input).toHaveFocus();
        expect(input).toHaveAttribute('readonly');
    });

    it.each([
        ['validateUsingGET', 'Cookie or bearer token'],
        ['loginUsingPOST', 'Basic authentication'],
    ])('shows the authentication requirements of %s', async (operationKey, label) => {
        await openExplorer(ZAAS, operationKey);

        const authentication = await screen.findByTestId('explorer-authentication');
        expect(authentication).toHaveTextContent(label);
    });

    it("opens Swagger UI's auth dialog from the Details button of the authentication row", async () => {
        await openExplorer(ZAAS, 'validateUsingGET');
        const details = screen.getByTestId('explorer-api-details');
        expect(details).toHaveAttribute('aria-expanded', 'false');

        fireEvent.click(await screen.findByTestId('explorer-auth-details'));

        expect(await screen.findByText('Available authorizations')).toBeInTheDocument();
        expect(details).toHaveAttribute('aria-expanded', 'true');
    });

    it('shows no authentication row when neither the operation nor the document declares security', async () => {
        await openExplorer(API_CATALOG);

        expect(await screen.findByTestId('explorer-route')).toBeInTheDocument();
        expect(screen.queryByTestId('explorer-authentication')).not.toBeInTheDocument();
        expect(screen.queryByTestId('explorer-auth-details')).not.toBeInTheDocument();
    });

    it('marks a deprecated operation and leaves the marker off the others', async () => {
        renderDocument(withDeprecated('/zaas/api/v1/auth/logout', 'post'));
        await screen.findByTestId('explorer', {}, { timeout: 5000 });

        expect(screen.queryByTestId('explorer-deprecated')).not.toBeInTheDocument();

        fireEvent.click(screen.getAllByTestId('explorer-operation')[4]);
        expect(await screen.findByTestId('explorer-deprecated')).toHaveTextContent('Deprecated');
        expect(screen.getByTestId('explorer-operation-heading')).toHaveTextContent(
            'Invalidate mainframe user session.'
        );

        fireEvent.click(screen.getAllByTestId('explorer-operation')[0]);
        await waitFor(() => expect(screen.queryByTestId('explorer-deprecated')).not.toBeInTheDocument());
    });

    it('lists the Swagger 2 parameters stacked with name, type, location, Required and description', async () => {
        await openExplorer(API_CATALOG, 'getAPIContainerByIdUsingGET');

        const parameters = await screen.findByTestId('explorer-parameters');
        const rows = within(parameters).getAllByTestId('explorer-parameter');
        expect(rows).toHaveLength(1);
        expect(rows[0]).toHaveTextContent('id');
        expect(rows[0]).toHaveTextContent('string');
        expect(rows[0]).toHaveTextContent('path');
        expect(rows[0]).toHaveTextContent('Required');
        expect(within(rows[0]).getByText('id', { selector: '.explorer-parameter-description' })).toBeInTheDocument();
    });

    it('shows a Swagger 2 formData parameter as a parameter row', async () => {
        renderDocument(
            withFormDataParameter('/apicatalog/api/v1/containers/{id}', 'get', {
                name: 'file',
                in: 'formData',
                type: 'file',
                required: true,
                description: 'The file to upload.',
            }),
            { operationKey: 'getAPIContainerByIdUsingGET' }
        );
        const parameters = await screen.findByTestId('explorer-parameters');
        const rows = await waitFor(() => {
            const found = within(parameters).getAllByTestId('explorer-parameter');
            expect(found).toHaveLength(2);
            return found;
        });
        const formData = rows.find((row) => row.textContent?.includes('file')) as HTMLElement;
        expect(formData).toHaveTextContent('file');
        expect(formData).toHaveTextContent('formData');
        expect(formData).toHaveTextContent('Required');
        expect(formData).toHaveTextContent('The file to upload.');
    });

    it('renders the OpenAPI 3 request body fields beside the example the document declares', async () => {
        await openExplorer(ZAAS, 'GenerateTicketUsingPOST');

        const body = await screen.findByTestId('explorer-request-body');
        expect(body).toHaveTextContent(
            'Specifies the name of the application for which the passticket should be generated.'
        );
        const fields = within(body).getByTestId('explorer-body-fields');
        expect(fields).toHaveTextContent('applicationName');
        expect(fields).toHaveTextContent('string');
        expect(fields).toHaveTextContent('Required');
        const example = within(body).getByTestId('explorer-body-example');
        expect(example).toHaveTextContent('Example · application/json');
        expect(example).toHaveTextContent('ZOWEAPPL');
    });

    it('generates the request body example from the schema when the document declares none', async () => {
        await openExplorer(ZAAS, 'access-token-generate-POST');

        const example = await screen.findByTestId('explorer-body-example');
        expect(example).toHaveTextContent('"scopes"');
        expect(example).toHaveTextContent('"validity"');
        const fields = screen.getByTestId('explorer-body-fields');
        expect(fields).toHaveTextContent('validity');
        expect(fields).toHaveTextContent('scopes');
    });

    it('walks the filtered operation list with Previous and Next and reports the position', async () => {
        await openExplorer(ZAAS);

        fireEvent.change(screen.getByTestId('explorer-method-filter'), { target: { value: 'post' } });
        const filtered = screen
            .getAllByTestId('explorer-operation')
            .map((row) => row.getAttribute('data-operation-id'));
        expect(filtered).toEqual([
            'loginUsingPOST',
            'GenerateTicketUsingPOST',
            'RefreshTokenUsingPOST',
            'logoutUsingPOST',
            'access-token-generate-POST',
        ]);

        // The default selection is the first operation of the filtered list.
        expect(screen.getByTestId('explorer-operation-heading')).toHaveTextContent(
            'Authenticate mainframe user credentials and return authentication token.'
        );
        expect(screen.getByTestId('explorer-position')).toHaveTextContent('1 of 5');
        expect(screen.getByTestId('explorer-prev')).toBeDisabled();
        expect(screen.getByTestId('explorer-next')).toBeEnabled();

        // Next walks the filtered list: the operation after this one in the document is a GET.
        fireEvent.click(screen.getByTestId('explorer-next'));
        await waitFor(() =>
            expect(screen.getByTestId('explorer-operation-heading')).toHaveTextContent(
                'Generate a passticket for the user associated with a token.'
            )
        );
        expect(screen.getByTestId('explorer-position')).toHaveTextContent('2 of 5');
        expect(screen.getByTestId('explorer-prev')).toBeEnabled();

        fireEvent.click(screen.getByTestId('explorer-prev'));
        await waitFor(() => expect(screen.getByTestId('explorer-position')).toHaveTextContent('1 of 5'));

        for (let step = 0; step < 4; step += 1) {
            fireEvent.click(screen.getByTestId('explorer-next'));
        }
        await waitFor(() => expect(screen.getByTestId('explorer-position')).toHaveTextContent('5 of 5'));
        expect(screen.getByTestId('explorer-next')).toBeDisabled();
        expect(screen.getByTestId('explorer-operation-heading')).toHaveTextContent(
            'Authenticate mainframe user credentials and return personal access token.'
        );
    });

    it('tells when the selected operation is outside the current filter and clears the filters', async () => {
        await openExplorer(ZAAS, 'validateUsingGET');

        fireEvent.change(screen.getByTestId('explorer-search'), { target: { value: 'ticket' } });
        expect(screen.getAllByTestId('explorer-operation')).toHaveLength(2);
        expect(screen.getByTestId('explorer-position')).toHaveTextContent('Outside the current filter');
        expect(screen.queryByTestId('explorer-next')).not.toBeInTheDocument();

        fireEvent.click(screen.getByTestId('explorer-clear-filters-detail'));
        expect(screen.getByTestId('explorer-search')).toHaveValue('');
        expect(screen.getAllByTestId('explorer-operation')).toHaveLength(6);
        expect(screen.getByTestId('explorer-position')).toHaveTextContent('2 of 6');
    });
});

describe('OpenAPI Explorer responses by status code (E5)', () => {
    it('lists the OpenAPI 3 responses as a status button group with the first 2xx response pressed', async () => {
        renderDocument(ZAAS, { operationKey: 'GenerateTicketUsingPOST' });
        const responses = await screen.findByTestId('explorer-responses', {}, { timeout: 5000 });
        await within(responses).findByTestId('explorer-response-media-type', {}, { timeout: 5000 });

        const statuses = within(responses).getAllByTestId('explorer-status');
        expect(statuses.map((button) => button.getAttribute('data-status'))).toEqual([
            '200',
            '400',
            '401',
            '403',
            '500',
        ]);
        expect(statuses[0]).toHaveAttribute('aria-pressed', 'true');
        expect(statuses[1]).toHaveAttribute('aria-pressed', 'false');

        const response = within(responses).getByTestId('explorer-response');
        expect(response).toHaveTextContent('OK');
        expect(within(response).getByTestId('explorer-response-media-type')).toHaveTextContent('application/json');
        expect(within(response).getByTestId('explorer-response-example')).toHaveAttribute('aria-pressed', 'true');
        expect(within(response).getByTestId('explorer-response-example-body')).toHaveTextContent('ZOWEAPPL');
        expect(within(response).getByTestId('explorer-response-schema')).toHaveAttribute('aria-pressed', 'false');

        fireEvent.click(within(response).getByTestId('explorer-response-schema'));
        expect(within(response).getByTestId('explorer-response-schema')).toHaveAttribute('aria-pressed', 'true');
        expect(within(response).getByTestId('explorer-response-example')).toHaveAttribute('aria-pressed', 'false');
        expect(within(response).queryByTestId('explorer-response-example-body')).not.toBeInTheDocument();
        const schemaBody = within(response).getByTestId('explorer-response-schema-body');
        expect(schemaBody).toHaveTextContent('ticket');
        expect(schemaBody).toHaveTextContent('applicationName');
    });

    it('switches to a response without a body and says so', async () => {
        renderDocument(ZAAS, { operationKey: 'GenerateTicketUsingPOST' });
        const responses = await screen.findByTestId('explorer-responses', {}, { timeout: 5000 });

        const unauthorized = within(responses)
            .getAllByTestId('explorer-status')
            .find((button) => button.getAttribute('data-status') === '401');
        fireEvent.click(unauthorized as HTMLElement);

        expect(unauthorized).toHaveAttribute('aria-pressed', 'true');
        const response = within(responses).getByTestId('explorer-response');
        expect(response).toHaveAttribute('data-status', '401');
        expect(await within(response).findByTestId('explorer-response-empty', {}, { timeout: 5000 })).toHaveTextContent(
            'No response body.'
        );
        expect(response).toHaveTextContent('Zowe token is not provided, is invalid or is expired.');
        expect(within(response).queryByTestId('explorer-response-example')).not.toBeInTheDocument();
        expect(within(response).queryByTestId('explorer-response-schema')).not.toBeInTheDocument();
    });

    it('shows a Swagger 2 response from its schema and the produces media type', async () => {
        renderDocument(API_CATALOG, { operationKey: 'getAPIContainerByIdUsingGET' });
        const responses = await screen.findByTestId('explorer-responses', {}, { timeout: 5000 });
        await within(responses).findByTestId('explorer-response-media-type', {}, { timeout: 5000 });

        expect(
            within(responses)
                .getAllByTestId('explorer-status')
                .map((button) => button.getAttribute('data-status'))
        ).toEqual(['200', '401', '403', '404']);
        const response = within(responses).getByTestId('explorer-response');
        expect(response).toHaveTextContent('OK');
        expect(within(response).getByTestId('explorer-response-media-type')).toHaveTextContent(
            'application/json;charset=UTF-8'
        );
        expect(within(response).getByTestId('explorer-response-example')).toHaveAttribute('aria-pressed', 'true');
        expect(within(response).getByTestId('explorer-response-example-body')).toHaveTextContent('activeServices');

        fireEvent.click(within(response).getByTestId('explorer-response-schema'));
        const schemaBody = within(response).getByTestId('explorer-response-schema-body');
        expect(schemaBody).toHaveTextContent('activeServices');
        expect(schemaBody).toHaveTextContent('totalServices');
    });

    it.each([
        ['Swagger 2', API_CATALOG, 'getAPIContainerByIdUsingGET', '404', 'Not Found'],
        ['OpenAPI 3', ZAAS, 'GenerateTicketUsingPOST', '400', 'Incorrect applicationName parameter.'],
    ])('says when an %s response declares no body or schema', async (_shape, document, key, status, description) => {
        renderDocument(document, { operationKey: key });
        const responses = await screen.findByTestId('explorer-responses', {}, { timeout: 5000 });

        const button = within(responses)
            .getAllByTestId('explorer-status')
            .find((entry) => entry.getAttribute('data-status') === status);
        fireEvent.click(button as HTMLElement);

        const response = within(responses).getByTestId('explorer-response');
        expect(await within(response).findByTestId('explorer-response-empty', {}, { timeout: 5000 })).toHaveTextContent(
            'No response body.'
        );
        expect(response).toHaveTextContent(description);
    });

    it('offers the media types of a response that declares several and switches between them', async () => {
        renderDocument(
            withResponseContent('/zaas/api/v1/auth/query', 'get', '200', {
                'application/json': { schema: { $ref: '#/components/schemas/Authentication' } },
                'text/plain': { schema: { type: 'string' } },
            }),
            { operationKey: 'validateUsingGET' }
        );
        const responses = await screen.findByTestId('explorer-responses', {}, { timeout: 5000 });
        const response = within(responses).getByTestId('explorer-response');

        const select = await within(response).findByTestId(
            'explorer-response-media-type-select',
            {},
            { timeout: 5000 }
        );
        expect(select).toHaveValue('application/json');
        expect(within(response).queryByTestId('explorer-response-media-type')).not.toBeInTheDocument();

        fireEvent.change(select, { target: { value: 'text/plain' } });
        expect(select).toHaveValue('text/plain');
        expect(within(response).getByTestId('explorer-response-example-body')).toHaveTextContent('string');
    });
});

describe('OpenAPI Explorer schemas view (E7)', () => {
    it('searches the schema names of the OpenAPI 3 document and clears the filter', async () => {
        await openExplorer(ZAAS);
        fireEvent.click(screen.getByTestId('explorer-schemas-tab'));

        expect(screen.getByTestId('explorer-schemas-tab')).toHaveTextContent('Schemas (11)');
        expect(screen.getAllByTestId('explorer-schema')).toHaveLength(11);

        fireEvent.change(screen.getByTestId('explorer-schema-search'), { target: { value: 'jwk' } });
        expect(screen.getAllByTestId('explorer-schema').map((node) => node.getAttribute('data-schema-name'))).toEqual([
            'JWKSet',
            'JWK',
        ]);

        fireEvent.change(screen.getByTestId('explorer-schema-search'), { target: { value: 'zzz' } });
        expect(screen.queryAllByTestId('explorer-schema')).toHaveLength(0);
        const empty = screen.getByTestId('explorer-schema-empty');
        expect(empty).toHaveTextContent('No schema matches the current filter.');
        fireEvent.click(within(empty).getByRole('button', { name: 'Clear filters' }));
        expect(screen.getAllByTestId('explorer-schema')).toHaveLength(11);
        expect(screen.getByTestId('explorer-schema-search')).toHaveValue('');
    });

    it("shows a Swagger 2 definition with Swagger UI's model component and returns to the list on Back", async () => {
        await openExplorer(API_CATALOG);
        fireEvent.click(screen.getByTestId('explorer-schemas-tab'));
        expect(screen.getByTestId('explorer-schema-hint')).toBeInTheDocument();
        expect(screen.queryByTestId('explorer-schema-detail')).not.toBeInTheDocument();

        const row = screen
            .getAllByTestId('explorer-schema')
            .find((node) => node.getAttribute('data-schema-name') === 'APIContainer');
        fireEvent.click(row as HTMLElement);

        const detail = await screen.findByTestId('explorer-schema-detail');
        expect(within(detail).getByTestId('explorer-schema-heading')).toHaveTextContent('APIContainer');
        const model = within(detail).getByTestId('explorer-schema-model');
        // Swagger UI's own model component: a model table for a Swagger 2 definition.
        expect(model.querySelector('table.model')).not.toBeNull();
        expect(model).toHaveTextContent('activeServices');
        expect(model).toHaveTextContent('services');
        expect(row).toHaveAttribute('aria-current', 'true');
        expect(screen.getByTestId('explorer-back')).toHaveTextContent('Back to schemas');

        fireEvent.click(screen.getByTestId('explorer-back'));
        expect(screen.queryByTestId('explorer-schema-detail')).not.toBeInTheDocument();
        expect(screen.getByTestId('explorer-schema-hint')).toBeInTheDocument();
        expect(row).not.toHaveAttribute('aria-current');
    });

    it('lists the operations that use an OpenAPI 3 schema and opens the chosen operation', async () => {
        await openExplorer(ZAAS);
        fireEvent.click(screen.getByTestId('explorer-schemas-tab'));
        fireEvent.click(
            screen
                .getAllByTestId('explorer-schema')
                .find((node) => node.getAttribute('data-schema-name') === 'TicketRequest') as HTMLElement
        );

        const usedBy = await screen.findAllByTestId('explorer-schema-used-by');
        expect(usedBy.map((node) => node.getAttribute('data-operation-id'))).toEqual(['GenerateTicketUsingPOST']);
        expect(usedBy[0]).toHaveTextContent('/zaas/api/v1/auth/ticket');
        const model = screen.getByTestId('explorer-schema-model');
        expect(model.querySelector('table.model')).not.toBeNull();
        expect(model.querySelector('.model-title')).not.toBeNull();
        expect(model).toHaveTextContent('applicationName');

        fireEvent.click(usedBy[0]);
        expect(screen.getByTestId('explorer-operations-tab')).toHaveAttribute('aria-selected', 'true');
        expect(await screen.findByTestId('explorer-operation-heading')).toHaveTextContent(
            'Generate a passticket for the user associated with a token.'
        );
        expect(screen.getAllByTestId('explorer-operation')[2]).toHaveAttribute('aria-current', 'true');
    });

    it('lists the operations that use a Swagger 2 definition reached through another definition', async () => {
        await openExplorer(API_CATALOG);
        fireEvent.click(screen.getByTestId('explorer-schemas-tab'));
        fireEvent.click(
            screen
                .getAllByTestId('explorer-schema')
                .find((node) => node.getAttribute('data-schema-name') === 'APIService') as HTMLElement
        );

        const usedBy = await screen.findAllByTestId('explorer-schema-used-by');
        expect(usedBy.map((node) => node.getAttribute('data-operation-id'))).toEqual([
            'getAllAPIContainersUsingGET',
            'getAPIContainerByIdUsingGET',
        ]);
        fireEvent.click(usedBy[1]);
        expect(screen.getByTestId('explorer-operations-tab')).toHaveAttribute('aria-selected', 'true');
        const heading = await screen.findByTestId('explorer-operation-heading');
        expect(heading).toHaveTextContent('Retrieves a specific dashboard tile information');
        await waitFor(() => expect(heading).toHaveFocus());
    });

    it('says when no operation in the Swagger 2 document uses the selected definition', async () => {
        await openExplorer(API_CATALOG);
        fireEvent.click(screen.getByTestId('explorer-schemas-tab'));
        fireEvent.click(
            screen
                .getAllByTestId('explorer-schema')
                .find((node) => node.getAttribute('data-schema-name') === 'Application') as HTMLElement
        );

        expect(await screen.findByTestId('explorer-schema-unused')).toHaveTextContent(
            'No operation in this document references this schema.'
        );
        expect(screen.queryAllByTestId('explorer-schema-used-by')).toHaveLength(0);
    });

    it('moves focus to the heading when a Used by row opens its operation', async () => {
        await openExplorer(ZAAS);
        fireEvent.click(screen.getByTestId('explorer-schemas-tab'));
        fireEvent.click(
            screen
                .getAllByTestId('explorer-schema')
                .find((node) => node.getAttribute('data-schema-name') === 'TicketRequest') as HTMLElement
        );
        const usedBy = await screen.findAllByTestId('explorer-schema-used-by');
        usedBy[0].focus();

        fireEvent.click(usedBy[0]);

        await waitFor(() => expect(screen.getByTestId('explorer-operation-heading')).toHaveFocus());
    });

    it('says when no operation in the document uses the selected schema', async () => {
        await openExplorer(ZAAS);
        fireEvent.click(screen.getByTestId('explorer-schemas-tab'));
        fireEvent.click(
            screen
                .getAllByTestId('explorer-schema')
                .find((node) => node.getAttribute('data-schema-name') === 'JWK') as HTMLElement
        );

        expect(await screen.findByTestId('explorer-schema-unused')).toHaveTextContent(
            'No operation in this document references this schema.'
        );
        expect(screen.queryAllByTestId('explorer-schema-used-by')).toHaveLength(0);
    });
});

describe('OpenAPI Explorer keyboard shortcuts', () => {
    it('focuses the operation search with / and leaves it alone while typing in a field', async () => {
        await openExplorer(ZAAS);
        const search = screen.getByTestId('explorer-search');
        expect(search).not.toHaveFocus();

        fireEvent.keyDown(document.body, { key: '/' });
        expect(search).toHaveFocus();

        // Inside a form field `/` is a character, not a shortcut.
        const methodFilter = screen.getByTestId('explorer-method-filter');
        methodFilter.focus();
        fireEvent.keyDown(methodFilter, { key: '/' });
        expect(methodFilter).toHaveFocus();
        expect(search).not.toHaveFocus();
    });

    it('focuses the schema search with / on the Schemas tab', async () => {
        await openExplorer(ZAAS);
        fireEvent.click(screen.getByTestId('explorer-schemas-tab'));
        const schemaSearch = screen.getByTestId('explorer-schema-search');

        fireEvent.keyDown(document.body, { key: '/' });

        expect(schemaSearch).toHaveFocus();
    });

    it('opens the first operation of the filtered list with Enter in the search', async () => {
        const onOperationChange = jest.fn();
        renderDocument(ZAAS, { operationKey: 'validateUsingGET', onOperationChange });
        await screen.findByTestId('explorer', {}, { timeout: 5000 });

        const search = screen.getByTestId('explorer-search');
        fireEvent.change(search, { target: { value: 'ticket' } });
        expect(screen.getAllByTestId('explorer-operation').map((row) => row.getAttribute('data-operation-id'))).toEqual(
            ['GenerateTicketUsingPOST', 'RefreshTokenUsingPOST']
        );

        fireEvent.keyDown(search, { key: 'Enter' });

        expect(onOperationChange).toHaveBeenLastCalledWith('GenerateTicketUsingPOST', undefined);
    });

    it('walks the filtered list with the arrow keys outside form fields and ignores them inside', async () => {
        const onOperationChange = jest.fn();
        renderDocument(ZAAS, { operationKey: 'GenerateTicketUsingPOST', onOperationChange });
        await screen.findByTestId('explorer', {}, { timeout: 5000 });

        // The filter hides the document-order neighbours of GenerateTicketUsingPOST: the search
        // leaves [GenerateTicket, RefreshToken], so ArrowLeft has nowhere to go and ArrowRight
        // reaches the filtered neighbour instead of the unfiltered document order.
        const search = screen.getByTestId('explorer-search');
        fireEvent.change(search, { target: { value: 'ticket' } });
        expect(screen.getAllByTestId('explorer-operation').map((row) => row.getAttribute('data-operation-id'))).toEqual(
            ['GenerateTicketUsingPOST', 'RefreshTokenUsingPOST']
        );

        fireEvent.keyDown(document.body, { key: 'ArrowLeft' });
        expect(onOperationChange).not.toHaveBeenCalled();

        fireEvent.keyDown(document.body, { key: 'ArrowRight' });
        expect(onOperationChange).toHaveBeenLastCalledWith('RefreshTokenUsingPOST', undefined);

        onOperationChange.mockClear();
        fireEvent.keyDown(search, { key: 'ArrowRight' });
        fireEvent.keyDown(screen.getByTestId('explorer-method-filter'), { key: 'ArrowLeft' });
        expect(onOperationChange).not.toHaveBeenCalled();
    });

    it('goes back to the list with Esc on the narrow layout and does nothing when the detail is beside the list', async () => {
        const onOperationChange = jest.fn();
        renderDocument(ZAAS, { operationKey: 'GenerateTicketUsingPOST', onOperationChange });
        const explorer = await screen.findByTestId('explorer', {}, { timeout: 5000 });
        // The Esc shortcut follows the measured layout: wait for the measurement, not a timer.
        await waitFor(() => expect(explorer).toHaveClass('explorer-narrow', 'explorer-has-op'));

        fireEvent.keyDown(document.body, { key: 'Escape' });
        expect(onOperationChange).toHaveBeenLastCalledWith(null, { replace: true });
        expect(screen.getByTestId('explorer')).not.toHaveClass('explorer-has-op');
    });

    it('judges Esc by the width the Explorer has when the key is pressed, not by a stale measurement', async () => {
        const onOperationChange = jest.fn();
        renderDocument(ZAAS, { operationKey: 'GenerateTicketUsingPOST', onOperationChange });
        const explorer = await screen.findByTestId('explorer', {}, { timeout: 5000 });

        // The container query reflows from the real width; a key pressed before the resize
        // observer delivers the change must not be judged against the layout the Explorer had.
        Object.defineProperty(explorer, 'clientWidth', { configurable: true, value: 1100 });
        fireEvent.keyDown(document.body, { key: 'Escape' });

        expect(onOperationChange).not.toHaveBeenCalled();
        expect(explorer).toHaveClass('explorer-has-op');
    });

    it('ignores Esc when the Explorer is wide enough to show the list beside the detail', async () => {
        const observer = mockExplorerResizeObserver();
        try {
            const onOperationChange = jest.fn();
            renderDocument(ZAAS, { operationKey: 'GenerateTicketUsingPOST', onOperationChange });
            const explorer = await screen.findByTestId('explorer', {}, { timeout: 5000 });
            setWideExplorer(explorer, observer.callbacks);

            expect(explorer).not.toHaveClass('explorer-narrow');
            fireEvent.keyDown(document.body, { key: 'Escape' });

            expect(onOperationChange).not.toHaveBeenCalled();
            expect(explorer).toHaveClass('explorer-has-op');
        } finally {
            observer.restore();
        }
    });

    it('focuses the operation search with / and leaves it alone while typing in a field (Swagger 2)', async () => {
        await openExplorer(API_CATALOG);
        const search = screen.getByTestId('explorer-search');
        expect(search).not.toHaveFocus();

        fireEvent.keyDown(document.body, { key: '/' });
        expect(search).toHaveFocus();

        const methodFilter = screen.getByTestId('explorer-method-filter');
        methodFilter.focus();
        fireEvent.keyDown(methodFilter, { key: '/' });
        expect(methodFilter).toHaveFocus();
        expect(search).not.toHaveFocus();
    });

    it('opens the first operation of the filtered Swagger 2 list with Enter in the search', async () => {
        const onOperationChange = jest.fn();
        renderDocument(API_CATALOG, { operationKey: 'getAllAPIContainersUsingGET', onOperationChange });
        await screen.findByTestId('explorer', {}, { timeout: 5000 });

        const search = screen.getByTestId('explorer-search');
        fireEvent.change(search, { target: { value: 'documentation' } });
        expect(screen.getAllByTestId('explorer-operation').map((row) => row.getAttribute('data-operation-id'))).toEqual(
            ['getApiDocInfoUsingGET']
        );
        fireEvent.keyDown(search, { key: 'Enter' });
        expect(onOperationChange).toHaveBeenLastCalledWith('getApiDocInfoUsingGET', undefined);
    });

    it('walks the filtered Swagger 2 list with the arrow keys outside form fields and ignores them inside', async () => {
        const onOperationChange = jest.fn();
        renderDocument(API_CATALOG, { operationKey: 'getAPIContainerByIdUsingGET', onOperationChange });
        await screen.findByTestId('explorer', {}, { timeout: 5000 });

        // The filter hides getApiDocInfoUsingGET, the document-order successor of
        // getAPIContainerByIdUsingGET: the search leaves [getAllAPIContainers, getAPIContainerById],
        // so ArrowRight has nowhere to go and ArrowLeft reaches the filtered neighbour.
        const search = screen.getByTestId('explorer-search');
        fireEvent.change(search, { target: { value: 'dashboard' } });
        expect(screen.getAllByTestId('explorer-operation').map((row) => row.getAttribute('data-operation-id'))).toEqual(
            ['getAllAPIContainersUsingGET', 'getAPIContainerByIdUsingGET']
        );

        fireEvent.keyDown(document.body, { key: 'ArrowRight' });
        expect(onOperationChange).not.toHaveBeenCalled();

        fireEvent.keyDown(document.body, { key: 'ArrowLeft' });
        expect(onOperationChange).toHaveBeenLastCalledWith('getAllAPIContainersUsingGET', undefined);

        onOperationChange.mockClear();
        fireEvent.keyDown(search, { key: 'ArrowRight' });
        fireEvent.keyDown(screen.getByTestId('explorer-method-filter'), { key: 'ArrowLeft' });
        expect(onOperationChange).not.toHaveBeenCalled();
    });

    it('goes back to the list with Esc on the narrow layout (Swagger 2)', async () => {
        const onOperationChange = jest.fn();
        renderDocument(API_CATALOG, { operationKey: 'getAPIContainerByIdUsingGET', onOperationChange });
        const explorer = await screen.findByTestId('explorer', {}, { timeout: 5000 });
        await waitFor(() => expect(explorer).toHaveClass('explorer-narrow', 'explorer-has-op'));

        fireEvent.keyDown(document.body, { key: 'Escape' });

        expect(onOperationChange).toHaveBeenLastCalledWith(null, { replace: true });
        expect(screen.getByTestId('explorer')).not.toHaveClass('explorer-has-op');
    });

    it('clears the selected schema with Esc on the Schemas tab', async () => {
        await openExplorer(ZAAS);
        fireEvent.click(screen.getByTestId('explorer-schemas-tab'));
        fireEvent.click(
            screen
                .getAllByTestId('explorer-schema')
                .find((node) => node.getAttribute('data-schema-name') === 'TicketRequest') as HTMLElement
        );
        expect(await screen.findByTestId('explorer-schema-detail')).toBeInTheDocument();

        fireEvent.keyDown(document.body, { key: 'Escape' });

        expect(screen.queryByTestId('explorer-schema-detail')).not.toBeInTheDocument();
        expect(screen.getByTestId('explorer-schema-hint')).toBeInTheDocument();
    });

    it('lists the shortcuts in the API details disclosure', async () => {
        await openExplorer(ZAAS);
        const toggle = screen.getByTestId('explorer-api-details');
        const panel = document.getElementById(toggle.getAttribute('aria-controls') ?? '');
        const shortcuts = within(panel as HTMLElement).getByTestId('explorer-shortcuts');

        expect(shortcuts).toHaveTextContent('/');
        expect(shortcuts).toHaveTextContent('Focus the search');
        expect(shortcuts).toHaveTextContent('Enter');
        expect(shortcuts).toHaveTextContent('←');
        expect(shortcuts).toHaveTextContent('→');
        expect(shortcuts).toHaveTextContent('Esc');
        expect(shortcuts).toHaveTextContent('Back to the list (narrow layout)');
    });
});
