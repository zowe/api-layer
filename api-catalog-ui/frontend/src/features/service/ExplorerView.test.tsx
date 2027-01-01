/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import type { CatalogContainer, CatalogService } from '../../api/catalog';
import { renderWithQueryClient } from '../../app/test-utils';
import SwaggerView from './SwaggerView';
import { sheetFocusables } from './explorer/ExplorerTrySheet';

const EXTERNAL_ORIGIN = 'https://dvipa.example.com:10010';
const DOC_PATH = '/apicatalog/api/v1/apidoc/gateway';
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

function openApiDocument(overrides: Record<string, unknown> = {}): Record<string, unknown> {
    return {
        openapi: '3.0.3',
        info: {
            title: 'Widget API',
            version: '2.4.1',
            description: `Widget operations.\n\n[Swagger/OpenAPI JSON Document](${EXTERNAL_ORIGIN}${DOC_PATH})`,
        },
        servers: [{ url: `${EXTERNAL_ORIGIN}/gateway/api/v1` }],
        tags: [{ name: 'Widgets' }, { name: 'Orders' }],
        components: {
            securitySchemes: { basicAuth: { type: 'http', scheme: 'basic' } },
            schemas: { Widget: { type: 'object' }, Order: { type: 'object' } },
        },
        paths: {
            '/widgets': {
                get: {
                    tags: ['Widgets'],
                    summary: 'List widgets',
                    description: 'Returns all widgets of the tenant.',
                    operationId: 'listWidgets',
                    responses: { 200: { description: 'OK' } },
                },
                post: {
                    tags: ['Widgets'],
                    operationId: 'createWidget',
                    responses: { 201: { description: 'Created' } },
                },
            },
            '/widgets/{widgetId}': {
                delete: {
                    tags: ['Widgets'],
                    summary: 'Delete a widget',
                    description: 'Removes the widget permanently.',
                    responses: { 204: { description: 'No content' } },
                },
            },
            '/widgets/export': {
                patch: {
                    tags: ['Widgets'],
                    responses: { 202: { description: 'Accepted' } },
                },
            },
            '/orders': {
                get: {
                    tags: ['Orders'],
                    summary: 'List orders',
                    responses: { 200: { description: 'OK' } },
                },
            },
        },
        ...overrides,
    };
}

/**
 * Gateway-like document whose two DELETE operations in one tag repeat the same operationId (the
 * gateway document declares `accessTokensInvalidateAdminScopeDELETE` twice). Keys of a document
 * must stay unique all the same.
 */
const DUPLICATE_OPERATION_ID_DOCUMENT = {
    openapi: '3.0.3',
    info: { title: 'Gateway API', version: '1.0.0' },
    tags: [{ name: 'Access tokens' }],
    paths: {
        '/auth/access-token/evict': {
            delete: {
                tags: ['Access tokens'],
                operationId: 'invalidateTokenDELETE',
                summary: 'Evict access tokens',
                responses: { 204: { description: 'No content' } },
            },
        },
        '/auth/access-token/generate': {
            post: {
                tags: ['Access tokens'],
                operationId: 'generateTokenPOST',
                summary: 'Generate an access token',
                responses: { 201: { description: 'Created' } },
            },
        },
        '/auth/access-token': {
            get: {
                tags: ['Access tokens'],
                summary: 'List access tokens',
                responses: { 200: { description: 'OK' } },
            },
        },
        '/auth/access-token/scope': {
            delete: {
                tags: ['Access tokens'],
                operationId: 'invalidateTokenDELETE',
                summary: 'Remove the invalidated token scope',
                responses: { 204: { description: 'No content' } },
            },
        },
    },
};

const SWAGGER_TWO_DOCUMENT = {
    swagger: '2.0',
    info: { title: 'Legacy API', version: '1.0.0' },
    basePath: '/legacy/api/v1',
    paths: {
        '/items': {
            get: {
                tags: ['Items'],
                summary: 'List items',
                responses: { 200: { description: 'OK' } },
            },
        },
    },
    definitions: { Item: { type: 'object' }, Page: { type: 'object' } },
};

function jsonResponse(body: unknown): Response {
    return {
        ok: true,
        status: 200,
        statusText: '',
        headers: { get: () => 'application/json' },
        text: () => Promise.resolve(JSON.stringify(body)),
    } as unknown as Response;
}

function renderSwagger(
    document: Record<string, unknown>,
    props: Partial<{ operationKey: string | null; onOperationChange: jest.Mock; onUnauthorized: jest.Mock }> = {}
) {
    global.fetch = jest.fn(() => Promise.resolve(jsonResponse(document))) as unknown as typeof fetch;
    return renderWithQueryClient(
        <SwaggerView service={SERVICE} tiles={TILES} apiKey={KEY} documentKey={null} generation={1} {...props} />
    );
}

/** Fetch mock that serves the document to the Catalog and `tryResponse` to Try it out requests. */
function renderSwaggerWithTryResponse(
    document: Record<string, unknown>,
    tryResponse: () => Response,
    props: Partial<{ onUnauthorized: jest.Mock; service: CatalogService }> = {}
) {
    const fetchMock: jest.Mock = jest.fn((input: RequestInfo | URL) =>
        String(input).includes('/apidoc/') ? Promise.resolve(jsonResponse(document)) : Promise.resolve(tryResponse())
    );
    global.fetch = fetchMock as unknown as typeof fetch;
    renderWithQueryClient(
        <SwaggerView service={SERVICE} tiles={TILES} apiKey={KEY} documentKey={null} generation={1} {...props} />
    );
    return fetchMock;
}

/**
 * Opens the Try it out side sheet of the currently selected operation. Swagger UI resolves the
 * selected operation's subtree asynchronously and the sheet's try it out can only execute once it
 * has: the detail's response body renders only after the resolution, so wait for it first.
 */
async function openTrySheet(): Promise<HTMLElement> {
    await screen.findByTestId('explorer', {}, { timeout: 5000 });
    await screen.findByTestId('explorer-response-empty', {}, { timeout: 5000 });
    fireEvent.click(screen.getByTestId('explorer-try'));
    const sheet = await screen.findByTestId('explorer-sheet');
    await within(sheet).findByRole('button', { name: 'Execute' });
    return sheet;
}

function operationIds(): string[] {
    return screen.getAllByTestId('explorer-operation').map((row) => row.getAttribute('data-operation-id') ?? '');
}

/** Method badge text of every rendered operation row, in list order. */
function rowMethods(): string[] {
    return screen
        .getAllByTestId('explorer-operation')
        .map((row) => (row.querySelector('.explorer-method') as HTMLElement | null)?.textContent ?? '');
}

describe('OpenAPI Explorer layout', () => {
    it('renders the Explorer header with the document title, the API version chip and the format label', async () => {
        renderSwagger(openApiDocument());

        const explorer = await screen.findByTestId('explorer', {}, { timeout: 5000 });
        expect(within(explorer).getByTestId('explorer-title')).toHaveTextContent('Widget API');
        expect(within(explorer).getByTestId('explorer-version')).toHaveTextContent('2.4.1');

        const format = within(explorer).getByTestId('explorer-format');
        expect(format).toHaveTextContent('OpenAPI 3.0.3');
        // The format label names the document format; it is not an API version label.
        expect(format.textContent).not.toMatch(/API Version/i);
        expect(within(explorer).queryByText(/api\s+version\s*:/i)).not.toBeInTheDocument();
    });

    it('names a Swagger 2 document as Swagger 2.0', async () => {
        renderSwagger(SWAGGER_TWO_DOCUMENT as unknown as Record<string, unknown>);

        expect(await screen.findByTestId('explorer-format', {}, { timeout: 5000 })).toHaveTextContent('Swagger 2.0');
    });

    it('keeps the description, instance URL, API ID, servers and Authorize in the API details disclosure', async () => {
        renderSwagger(openApiDocument());

        const explorer = await screen.findByTestId('explorer', {}, { timeout: 5000 });
        const toggle = within(explorer).getByTestId('explorer-api-details');
        expect(toggle).toHaveAttribute('aria-expanded', 'false');
        const panel = document.getElementById(toggle.getAttribute('aria-controls') ?? '');
        expect(panel).not.toBeNull();
        expect(panel).toHaveAttribute('hidden');

        // The disclosure content is in the DOM (and holds the live information), hidden until opened.
        expect(
            within(panel as HTMLElement).getByRole('link', {
                name: 'Swagger/OpenAPI JSON Document',
                hidden: true,
            })
        ).toHaveAttribute('href', window.location.origin + DOC_PATH);
        expect((panel as HTMLElement).querySelector('#instanceUrl')).toHaveTextContent('https://host:10010/');
        expect((panel as HTMLElement).querySelector('#appid')).toHaveTextContent('zowe.apiml.gateway');
        expect(within(panel as HTMLElement).getByText(/Servers/)).toBeInTheDocument();
        expect(within(panel as HTMLElement).getByText(/http:\/\/localhost\/gateway\/api\/v1/)).toBeInTheDocument();
        expect(
            within(panel as HTMLElement).getByRole('button', { name: 'Authorize', hidden: true })
        ).toBeInTheDocument();

        fireEvent.click(toggle);
        expect(toggle).toHaveAttribute('aria-expanded', 'true');
        expect(panel).not.toHaveAttribute('hidden');
        fireEvent.click(toggle);
        expect(toggle).toHaveAttribute('aria-expanded', 'false');
    });

    it('lists every operation grouped by tag in document order with the summary, operationId or method fallbacks', async () => {
        renderSwagger(openApiDocument());
        await screen.findByTestId('explorer', {}, { timeout: 5000 });

        expect(operationIds()).toEqual([
            'listWidgets',
            'createWidget',
            'DELETE /widgets/{widgetId}',
            'PATCH /widgets/export',
            'GET /orders',
        ]);

        const nav = screen.getByTestId('explorer-nav');
        expect(nav).toHaveAttribute('aria-label', 'API documentation');
        expect(screen.getByRole('navigation', { name: 'API documentation' })).toBe(nav);
        const groups = Array.from(nav.querySelectorAll('.explorer-group-title')).map((node) => node.textContent);
        expect(groups).toEqual(['Widgets', 'Orders']);
        expect(within(nav).getByTestId('explorer-operations-tab')).toHaveTextContent('Operations (5)');
        expect(within(nav).getByTestId('explorer-schemas-tab')).toHaveTextContent('Schemas (2)');

        const rows = within(nav).getAllByTestId('explorer-operation');
        expect(rows[0]).toHaveTextContent('GET');
        expect(rows[0]).toHaveTextContent('List widgets');
        expect(rows[0]).toHaveTextContent('/widgets');
        // No summary: the operationId, then `METHOD path` when the document declares neither.
        expect(rows[1]).toHaveTextContent('createWidget');
        expect(rows[2]).toHaveTextContent('Delete a widget');
        expect(rows[2]).toHaveTextContent('/widgets/{widgetId}');
        // No summary and no operationId: the row names `METHOD path`.
        expect(rows[3]).toHaveTextContent('PATCH');
        expect(rows[3]).toHaveTextContent('PATCH /widgets/export');
        expect(rows[3]).toHaveTextContent('/widgets/export');
        expect(rows[4]).toHaveTextContent('List orders');
        expect(rows[4]).toHaveTextContent('/orders');
    });

    it('filters by the filterApis semantics, shows the match count and clears back to the full list', async () => {
        renderSwagger(openApiDocument());
        await screen.findByTestId('explorer', {}, { timeout: 5000 });
        const search = screen.getByTestId('explorer-search');

        // By tag and summary, case-insensitive.
        fireEvent.change(search, { target: { value: 'ORDERS' } });
        expect(operationIds()).toEqual(['GET /orders']);
        expect(screen.getByTestId('explorer-result')).toHaveTextContent('1 operation matches');

        // By description.
        fireEvent.change(search, { target: { value: 'permanently' } });
        expect(operationIds()).toEqual(['DELETE /widgets/{widgetId}']);

        // By operationId and by path.
        fireEvent.change(search, { target: { value: 'createwidget' } });
        expect(operationIds()).toEqual(['createWidget']);
        fireEvent.change(search, { target: { value: '{widgetId}' } });
        expect(operationIds()).toEqual(['DELETE /widgets/{widgetId}']);

        // Method filter combines with the search.
        fireEvent.click(screen.getByTestId('explorer-clear-filters'));
        expect(operationIds()).toHaveLength(5);
        fireEvent.change(screen.getByTestId('explorer-method-filter'), { target: { value: 'get' } });
        expect(operationIds()).toEqual(['listWidgets', 'GET /orders']);
        fireEvent.change(search, { target: { value: 'orders' } });
        expect(operationIds()).toEqual(['GET /orders']);

        // No match: an empty state with its own Clear filters.
        fireEvent.change(search, { target: { value: 'zzz-no-match' } });
        expect(screen.queryAllByTestId('explorer-operation')).toHaveLength(0);
        const empty = screen.getByTestId('explorer-empty');
        expect(empty).toHaveTextContent('No operation matches the current filter.');
        fireEvent.click(within(empty).getByRole('button', { name: 'Clear filters' }));
        expect(operationIds()).toHaveLength(5);
        expect(screen.getByTestId('explorer-search')).toHaveValue('');
        expect(screen.getByTestId('explorer-method-filter')).toHaveValue('');
    });

    it('keeps only the operations of the method filter after clearing a search, with the count the list shows', async () => {
        // No `?op=`, a search, Clear filters and then the method filter: the route the Cypress spec
        // takes on the gateway document. This document has unique operationIds, so it guards the
        // filter route itself (every rendered row carries the selected method, the status line
        // counts the same rows); a document repeating an operationId is the next test.
        renderSwagger(openApiDocument());
        await screen.findByTestId('explorer', {}, { timeout: 5000 });

        fireEvent.change(screen.getByTestId('explorer-search'), { target: { value: 'widgets' } });
        expect(operationIds()).toEqual([
            'listWidgets',
            'createWidget',
            'DELETE /widgets/{widgetId}',
            'PATCH /widgets/export',
        ]);

        fireEvent.click(screen.getByTestId('explorer-clear-filters'));
        expect(operationIds()).toHaveLength(5);

        fireEvent.change(screen.getByTestId('explorer-method-filter'), { target: { value: 'post' } });
        expect(screen.getByTestId('explorer-result')).toHaveTextContent('1 operation matches');
        expect(operationIds()).toEqual(['createWidget']);
        expect(operationIds()).not.toContain('DELETE /widgets/{widgetId}');
        expect(rowMethods()).toEqual(['POST']);

        fireEvent.change(screen.getByTestId('explorer-method-filter'), { target: { value: 'get' } });
        expect(screen.getByTestId('explorer-result')).toHaveTextContent('2 operations match');
        expect(operationIds()).toEqual(['listWidgets', 'GET /orders']);
        expect(operationIds()).not.toContain('createWidget');
        expect(rowMethods()).toEqual(['GET', 'GET']);
    });

    it('keeps every row and selection distinct when the document repeats an operationId', async () => {
        const consoleErrors: string[] = [];
        const errorSpy = jest.spyOn(console, 'error').mockImplementation((...args: unknown[]) => {
            consoleErrors.push(args.map((arg) => String(arg)).join(' '));
        });
        try {
            const onOperationChange = jest.fn();
            renderSwagger(DUPLICATE_OPERATION_ID_DOCUMENT, { onOperationChange });
            await screen.findByTestId('explorer', {}, { timeout: 5000 });

            // The first occurrence keeps the operationId key (`?op=<operationId>` deep links still
            // resolve to it); the repeated one falls back to `<METHOD> <path>`. No duplicate React
            // key warning either.
            expect(operationIds()).toEqual([
                'invalidateTokenDELETE',
                'generateTokenPOST',
                'GET /auth/access-token',
                'DELETE /auth/access-token/scope',
            ]);
            expect(consoleErrors.filter((line) => /same key/i.test(line))).toEqual([]);

            // Method filter: the list renders only the operations of that method, the status line
            // counts the rendered rows, and no DELETE row (orphaned by a colliding key) stays.
            fireEvent.change(screen.getByTestId('explorer-method-filter'), { target: { value: 'post' } });
            expect(screen.getByTestId('explorer-result')).toHaveTextContent('1 operation matches');
            expect(operationIds()).toEqual(['generateTokenPOST']);
            expect(rowMethods()).toEqual(['POST']);
            expect(operationIds()).not.toContain('invalidateTokenDELETE');
            expect(operationIds()).not.toContain('DELETE /auth/access-token/scope');

            fireEvent.change(screen.getByTestId('explorer-method-filter'), { target: { value: 'get' } });
            expect(screen.getByTestId('explorer-result')).toHaveTextContent('1 operation matches');
            expect(operationIds()).toEqual(['GET /auth/access-token']);
            expect(rowMethods()).toEqual(['GET']);

            // Back to the full list: each duplicated operation renders exactly once.
            fireEvent.click(screen.getByTestId('explorer-clear-filters'));
            expect(operationIds()).toHaveLength(4);
            expect(new Set(operationIds()).size).toBe(4);

            // Selecting each of the two operations sharing the operationId pushes its own key.
            const rows = screen.getAllByTestId('explorer-operation');
            fireEvent.click(rows[0]);
            expect(onOperationChange).toHaveBeenLastCalledWith('invalidateTokenDELETE', undefined);
            fireEvent.click(rows[3]);
            expect(onOperationChange).toHaveBeenLastCalledWith('DELETE /auth/access-token/scope', undefined);
        } finally {
            errorSpy.mockRestore();
        }
    });

    it('renders a distinct detail for each operation that shares an operationId', async () => {
        renderSwagger(DUPLICATE_OPERATION_ID_DOCUMENT, { operationKey: 'invalidateTokenDELETE' });
        await screen.findByTestId('explorer', {}, { timeout: 5000 });
        expect(within(screen.getByTestId('explorer-detail')).getByText('Evict access tokens')).toBeInTheDocument();
        // The duplicated id names the first occurrence only.
        expect(screen.getAllByTestId('explorer-operation')[0]).toHaveAttribute('aria-current', 'true');
        expect(screen.getAllByTestId('explorer-operation')[3]).not.toHaveAttribute('aria-current');
    });

    it('selects the second operation of a repeated operationId by its path key', async () => {
        renderSwagger(DUPLICATE_OPERATION_ID_DOCUMENT, { operationKey: 'DELETE /auth/access-token/scope' });
        await screen.findByTestId('explorer', {}, { timeout: 5000 });
        expect(
            within(screen.getByTestId('explorer-detail')).getByText('Remove the invalidated token scope')
        ).toBeInTheDocument();
        expect(
            within(screen.getByTestId('explorer-detail')).queryByText('Evict access tokens')
        ).not.toBeInTheDocument();
        expect(screen.getAllByTestId('explorer-operation')[3]).toHaveAttribute('aria-current', 'true');
        expect(screen.getAllByTestId('explorer-operation')[0]).not.toHaveAttribute('aria-current');
    });

    it('renders the selected operation in the detail pane and marks its row with aria-current', async () => {
        renderSwagger(openApiDocument());
        await screen.findByTestId('explorer', {}, { timeout: 5000 });

        const detail = screen.getByTestId('explorer-detail');
        // Default selection: the first operation of the list.
        expect(within(detail).getByText(/\/widgets/)).toBeInTheDocument();
        expect(screen.getAllByTestId('explorer-operation')[0]).toHaveAttribute('aria-current', 'true');

        fireEvent.click(screen.getAllByTestId('explorer-operation')[4]);

        expect(screen.getAllByTestId('explorer-operation')[4]).toHaveAttribute('aria-current', 'true');
        expect(screen.getAllByTestId('explorer-operation')[0]).not.toHaveAttribute('aria-current');
        expect(within(detail).getByText('List orders')).toBeInTheDocument();
    });

    it('pushes the selected operation through onOperationChange and returns to the list on Back', async () => {
        const onOperationChange = jest.fn();
        renderSwagger(openApiDocument(), { operationKey: 'GET /orders', onOperationChange });
        await screen.findByTestId('explorer', {}, { timeout: 5000 });

        const detail = screen.getByTestId('explorer-detail');
        expect(within(detail).getByText('List orders')).toBeInTheDocument();
        expect(screen.getAllByTestId('explorer-operation')[4]).toHaveAttribute('aria-current', 'true');

        fireEvent.click(screen.getByTestId('explorer-back'));
        expect(onOperationChange).toHaveBeenLastCalledWith(null, { replace: true });
        // The list comes back at once; it does not wait for the URL change around the Explorer.
        expect(screen.getByTestId('explorer')).not.toHaveClass('explorer-has-op');

        fireEvent.click(screen.getAllByTestId('explorer-operation')[1]);
        expect(onOperationChange).toHaveBeenLastCalledWith('createWidget', undefined);
    });

    it('falls back to the first operation when the URL names an operation the document does not declare', async () => {
        renderSwagger(openApiDocument(), { operationKey: 'unknownOperation' });
        await screen.findByTestId('explorer', {}, { timeout: 5000 });

        const explorer = screen.getByTestId('explorer');
        expect(explorer).not.toHaveClass('explorer-has-op');
        expect(screen.getAllByTestId('explorer-operation')[0]).toHaveAttribute('aria-current', 'true');
        expect(within(screen.getByTestId('explorer-detail')).getByText(/\/widgets/)).toBeInTheDocument();
    });

    it('records the default first operation when the URL names an unknown operation or nothing yet', async () => {
        const onOperationChange = jest.fn();
        renderSwagger(openApiDocument(), { operationKey: 'unknownOperation', onOperationChange });
        await screen.findByTestId('explorer', {}, { timeout: 5000 });

        fireEvent.click(screen.getAllByTestId('explorer-operation')[0]);
        expect(onOperationChange).toHaveBeenLastCalledWith('listWidgets', undefined);

        // Clicking the operation the URL already names is not a new selection.
        onOperationChange.mockClear();
        fireEvent.click(screen.getAllByTestId('explorer-operation')[1]);
        expect(onOperationChange).toHaveBeenLastCalledWith('createWidget', undefined);
        expect(onOperationChange).toHaveBeenCalledTimes(1);
    });

    it('opens the first operation from the list when no operation is selected yet', async () => {
        renderSwagger(openApiDocument());
        await screen.findByTestId('explorer', {}, { timeout: 5000 });

        fireEvent.click(screen.getAllByTestId('explorer-operation')[0]);
        expect(screen.getByTestId('explorer')).toHaveClass('explorer-has-op');
        expect(screen.getAllByTestId('explorer-operation')[0]).toHaveAttribute('aria-current', 'true');
    });

    it('lists the schema names on the Schemas tab for both OAS 3 and Swagger 2 documents', async () => {
        renderSwagger(openApiDocument());
        await screen.findByTestId('explorer', {}, { timeout: 5000 });

        fireEvent.click(screen.getByTestId('explorer-schemas-tab'));
        expect(screen.getAllByTestId('explorer-schema').map((node) => node.textContent)).toEqual(['Widget', 'Order']);
        expect(screen.getByTestId('explorer-schemas-tab')).toHaveAttribute('aria-selected', 'true');
        expect(screen.getByTestId('explorer-operations-tab')).toHaveAttribute('aria-selected', 'false');
    });

    it('lists Swagger 2 definitions as schemas and marks the selected operation with the Explorer class', async () => {
        renderSwagger(SWAGGER_TWO_DOCUMENT as unknown as Record<string, unknown>, { operationKey: 'GET /items' });
        await screen.findByTestId('explorer', {}, { timeout: 5000 });

        expect(screen.getByTestId('explorer')).toHaveClass('explorer-has-op');
        fireEvent.click(screen.getByTestId('explorer-schemas-tab'));
        expect(screen.getAllByTestId('explorer-schema').map((node) => node.textContent)).toEqual(['Item', 'Page']);
    });
});

/**
 * Document for the Try it out side sheet (E6): the first operation has no parameters, the second
 * has a JSON request body, the third a path parameter.
 */
function tryItOutDocument(): Record<string, unknown> {
    return openApiDocument({
        paths: {
            '/widgets': {
                get: {
                    tags: ['Widgets'],
                    summary: 'List widgets',
                    operationId: 'listWidgets',
                    responses: { 200: { description: 'OK' } },
                },
                post: {
                    tags: ['Widgets'],
                    summary: 'Create a widget',
                    operationId: 'createWidget',
                    requestBody: {
                        required: true,
                        content: {
                            'application/json': { schema: { $ref: '#/components/schemas/Widget' } },
                        },
                    },
                    responses: { 201: { description: 'Created' } },
                },
            },
            '/widgets/{widgetId}': {
                get: {
                    tags: ['Widgets'],
                    summary: 'Get a widget',
                    operationId: 'getWidget',
                    parameters: [{ name: 'widgetId', in: 'path', required: true, schema: { type: 'string' } }],
                    responses: { 200: { description: 'OK' } },
                },
            },
        },
        components: {
            securitySchemes: { basicAuth: { type: 'http', scheme: 'basic' } },
            schemas: {
                Widget: {
                    type: 'object',
                    properties: { name: { type: 'string' } },
                },
            },
        },
    });
}

const CREDENTIALS_NOTE =
    'Try it out sends requests to the service endpoint with the credentials you authorize here. ' +
    'Those credentials are separate from your API Catalog session, so a 401 from Try it out does ' +
    'not sign you out of the Catalog.';

describe('Explorer Try it out side sheet', () => {
    beforeEach(() => {
        Object.defineProperty(document, 'cookie', { configurable: true, get: () => '' });
    });

    it('opens a labelled modal dialog outside the Explorer that hosts Swagger UI try it out', async () => {
        renderSwagger(tryItOutDocument());
        const sheet = await openTrySheet();

        expect(sheet).toHaveAttribute('role', 'dialog');
        expect(sheet).toHaveAttribute('aria-modal', 'true');
        expect(sheet).toHaveClass('explorer-sheet');
        // The dialog is named by its title and the operation it performs.
        expect(screen.getByRole('dialog', { name: 'Try it out List widgets' })).toBe(sheet);
        expect(sheet).toHaveAttribute('aria-labelledby', 'explorer-sheet-title explorer-sheet-operation');
        expect(within(sheet).getByRole('heading', { name: 'Try it out' })).toHaveAttribute(
            'id',
            'explorer-sheet-title'
        );
        expect(sheet).toHaveTextContent('List widgets');
        // The sheet covers the page, not the Explorer column: it is portalled outside the Explorer.
        expect(screen.getByTestId('explorer')).not.toContainElement(sheet);
        expect(sheet.parentElement).toBe(document.body);
        expect(screen.getByTestId('explorer-sheet-backdrop')).toHaveAttribute('aria-hidden', 'true');
        expect(within(sheet).getByRole('button', { name: 'Close' })).toBeInTheDocument();
    });

    it('moves the credentials note into the sheet verbatim and keeps it out of the page', async () => {
        renderSwagger(tryItOutDocument());
        await screen.findByTestId('explorer', {}, { timeout: 5000 });
        // The note lives in the sheet only; the page around the Explorer no longer repeats it.
        expect(screen.queryByTestId('swagger-credentials-note')).not.toBeInTheDocument();

        const sheet = await openTrySheet();
        const notes = screen.getAllByTestId('swagger-credentials-note');
        expect(notes).toHaveLength(1);
        expect(within(sheet).getByTestId('swagger-credentials-note')).toBe(notes[0]);
        expect(notes[0].textContent?.replace(/\s+/g, ' ').trim()).toBe(CREDENTIALS_NOTE);
    });

    it('renders Swagger UI parameters, request body editor, Execute, Clear, snippets and the live response', async () => {
        renderSwaggerWithTryResponse(
            tryItOutDocument(),
            () => new Response('{"id":"w1"}', { status: 201, headers: { 'Content-Type': 'application/json' } })
        );
        await screen.findByTestId('explorer', {}, { timeout: 5000 });
        // The operation with a JSON request body: parameters, the body editor and Execute.
        fireEvent.click(screen.getAllByTestId('explorer-operation')[1]);
        const sheet = await openTrySheet();
        expect(sheet.querySelector('textarea.body-param__text')).not.toBeNull();
        expect(within(sheet).getByRole('button', { name: 'Execute' })).toBeInTheDocument();

        fireEvent.click(within(sheet).getByRole('button', { name: 'Execute' }));

        // The live response of Swagger UI's own try it out, its Clear and the Catalog's request code.
        await waitFor(() => expect(sheet.querySelector('.live-responses-table')).not.toBeNull());
        expect(sheet.querySelector('.live-responses-table')).toHaveTextContent('201');
        expect(within(sheet).getByRole('button', { name: 'Clear' })).toBeInTheDocument();
        expect(within(sheet).getByTestId('explorer-request-code')).toBeInTheDocument();
    });

    it('requests the path parameter of the selected operation from Swagger UI own editor', async () => {
        const fetchMock = renderSwaggerWithTryResponse(
            tryItOutDocument(),
            () => new Response('{}', { status: 200, headers: { 'Content-Type': 'application/json' } })
        );
        await screen.findByTestId('explorer', {}, { timeout: 5000 });
        fireEvent.click(screen.getAllByTestId('explorer-operation')[2]);
        const sheet = await openTrySheet();

        const parameter = sheet.querySelector('input[placeholder="widgetId"]') as HTMLInputElement;
        expect(parameter).not.toBeNull();
        fireEvent.change(parameter, { target: { value: 'w1' } });
        // Swagger UI commits the edited parameter to its store when the field loses focus.
        fireEvent.blur(parameter);
        fireEvent.click(within(sheet).getByRole('button', { name: 'Execute' }));
        await waitFor(() =>
            expect(String(fetchMock.mock.calls[fetchMock.mock.calls.length - 1][0])).toContain(
                '/gateway/api/v1/widgets/w1'
            )
        );
    });

    it('sends the sheet request through the Catalog XSRF interceptor for a non-GET call', async () => {
        Object.defineProperty(document, 'cookie', { configurable: true, get: () => 'XSRF-TOKEN=token-1' });
        const fetchMock = renderSwaggerWithTryResponse(
            tryItOutDocument(),
            () => new Response('{}', { status: 201, headers: { 'Content-Type': 'application/json' } })
        );
        await screen.findByTestId('explorer', {}, { timeout: 5000 });
        fireEvent.click(screen.getAllByTestId('explorer-operation')[1]);
        const sheet = await openTrySheet();

        fireEvent.click(within(sheet).getByRole('button', { name: 'Execute' }));

        await waitFor(() => expect(sheet.querySelector('.live-responses-table')).not.toBeNull());
        const request = fetchMock.mock.calls[fetchMock.mock.calls.length - 1][1] as RequestInit;
        expect((request.headers as Record<string, string>)['X-XSRF-TOKEN']).toEqual('token-1');
    });

    it('closes on Escape and on Close, returning focus to the explorer-try trigger', async () => {
        renderSwagger(tryItOutDocument());
        const trigger = await screen.findByTestId('explorer-try', {}, { timeout: 5000 });
        fireEvent.click(trigger);
        const sheet = await screen.findByTestId('explorer-sheet');
        await within(sheet).findByRole('button', { name: 'Execute' });
        expect(sheet.contains(document.activeElement)).toBe(true);

        fireEvent.keyDown(document, { key: 'Escape' });
        await waitFor(() => expect(screen.queryByTestId('explorer-sheet')).not.toBeInTheDocument());
        expect(trigger).toHaveFocus();

        fireEvent.click(trigger);
        await screen.findByTestId('explorer-sheet');
        fireEvent.click(screen.getByTestId('explorer-sheet-close'));
        await waitFor(() => expect(screen.queryByTestId('explorer-sheet')).not.toBeInTheDocument());
        expect(trigger).toHaveFocus();
    });

    it('traps Tab and Shift+Tab inside the sheet', async () => {
        renderSwagger(tryItOutDocument());
        const sheet = await openTrySheet();
        const focusables = sheetFocusables(sheet);
        expect(focusables.length).toBeGreaterThan(1);
        const first = focusables[0];
        const last = focusables[focusables.length - 1];

        last.focus();
        fireEvent.keyDown(document, { key: 'Tab' });
        expect(first).toHaveFocus();

        first.focus();
        fireEvent.keyDown(document, { key: 'Tab', shiftKey: true });
        expect(last).toHaveFocus();
    });

    it('closes when another operation is selected, without moving focus to the new trigger', async () => {
        renderSwagger(tryItOutDocument());
        await openTrySheet();

        fireEvent.click(screen.getAllByTestId('explorer-operation')[1]);

        await waitFor(() => expect(screen.queryByTestId('explorer-sheet')).not.toBeInTheDocument());
        expect(screen.getByTestId('explorer-try')).not.toHaveFocus();
        expect(screen.getByTestId('explorer-operation-heading')).toHaveTextContent('Create a widget');
    });

    it('keeps the Explorer keyboard shortcuts inert while the sheet is open', async () => {
        renderSwagger(tryItOutDocument());
        await openTrySheet();

        fireEvent.keyDown(document.body, { key: '/' });
        expect(screen.getByTestId('explorer-search')).not.toHaveFocus();

        fireEvent.keyDown(document, { key: 'Escape' });
        await waitFor(() => expect(screen.queryByTestId('explorer-sheet')).not.toBeInTheDocument());
        fireEvent.keyDown(document.body, { key: '/' });
        expect(screen.getByTestId('explorer-search')).toHaveFocus();
    });

    it('shows a 401 of a Try it out request in the sheet and never expires the Catalog session', async () => {
        const onUnauthorized = jest.fn();
        const fetchMock = renderSwaggerWithTryResponse(
            tryItOutDocument(),
            () =>
                new Response(JSON.stringify({ message: 'Unauthorized' }), {
                    status: 401,
                    headers: { 'Content-Type': 'application/json' },
                }),
            { onUnauthorized }
        );
        const sheet = await openTrySheet();

        fireEvent.click(within(sheet).getByRole('button', { name: 'Execute' }));

        await waitFor(() => expect(sheet.querySelector('.live-responses-table')).not.toBeNull());
        expect(sheet.querySelector('.live-responses-table')).toHaveTextContent('401');
        // The document fetch plus the Try it out request; neither may expire the Catalog session.
        expect(fetchMock).toHaveBeenCalledTimes(2);
        expect(onUnauthorized).not.toHaveBeenCalled();
    });
});

/** Opens the sheet of the `getWidget` operation (path parameter `widgetId`) and returns its request code section. */
async function openGetWidgetCode(
    options: Partial<{ service: CatalogService; document: Record<string, unknown> }> = {}
) {
    const fetchMock = renderSwaggerWithTryResponse(
        options.document ?? tryItOutDocument(),
        () => new Response('{}', { status: 200, headers: { 'Content-Type': 'application/json' } }),
        options.service === undefined ? {} : { service: options.service }
    );
    await screen.findByTestId('explorer', {}, { timeout: 5000 });
    fireEvent.click(screen.getAllByTestId('explorer-operation')[2]);
    const sheet = await openTrySheet();
    const code = within(sheet).getByTestId('explorer-request-code');
    return { fetchMock, sheet, code };
}

function enterWidgetId(sheet: HTMLElement, value: string) {
    const parameter = sheet.querySelector('input[placeholder="widgetId"]') as HTMLInputElement;
    fireEvent.change(parameter, { target: { value } });
    fireEvent.blur(parameter);
}

function codeText(code: HTMLElement): string {
    return within(code).getByTestId('explorer-request-code-output').textContent ?? '';
}

function languageSelect(code: HTMLElement): HTMLSelectElement {
    return within(code).getByRole('combobox', { name: 'Language or client' }) as HTMLSelectElement;
}

describe('Try it out request code', () => {
    const originalClipboard = navigator.clipboard;

    beforeEach(() => {
        window.localStorage.clear();
    });

    afterEach(() => {
        Object.defineProperty(navigator, 'clipboard', { configurable: true, value: originalClipboard });
    });

    it('previews the request of the entered values before Execute, in every language', async () => {
        const { fetchMock, sheet, code } = await openGetWidgetCode();
        expect(within(code).getByRole('heading', { name: 'Request code' })).toBeInTheDocument();
        expect(codeText(code)).toContain('/gateway/api/v1/widgets/{widgetId}');
        expect(within(code).getByTestId('explorer-request-code-note')).toHaveTextContent(
            'Enter widgetId to complete the request.'
        );

        enterWidgetId(sheet, 'w1');

        const select = languageSelect(code);
        const values = Array.from(select.options).map((option) => option.value);
        expect(values).toHaveLength(11);
        values.forEach((value) => {
            fireEvent.change(select, { target: { value } });
            expect(codeText(code)).toContain('/gateway/api/v1/widgets/w1');
        });
        expect(within(code).queryByTestId('explorer-request-code-note')).not.toBeInTheDocument();
        // Only the document was fetched: the preview never sends the request.
        expect(fetchMock).toHaveBeenCalledTimes(1);
    });

    it('groups the languages in a native select that starts on cURL (bash)', async () => {
        const { code } = await openGetWidgetCode();
        const select = languageSelect(code);
        expect(select.value).toBe('curl_bash');
        expect(Array.from(select.querySelectorAll('optgroup')).map((group) => group.label)).toEqual([
            'Shell',
            'Languages and clients',
        ]);
        expect(codeText(code)).toMatch(/^curl -X 'GET'/);
    });

    it('sits between Execute and the server response and replaces Swagger UI snippet tabs', async () => {
        renderSwaggerWithTryResponse(
            tryItOutDocument(),
            () => new Response('{"id":"w1"}', { status: 201, headers: { 'Content-Type': 'application/json' } })
        );
        await screen.findByTestId('explorer', {}, { timeout: 5000 });
        fireEvent.click(screen.getAllByTestId('explorer-operation')[1]);
        const sheet = await openTrySheet();
        const code = within(sheet).getByTestId('explorer-request-code');
        expect(codeText(code)).toContain("-d '{");

        fireEvent.click(within(sheet).getByRole('button', { name: 'Execute' }));
        await waitFor(() => expect(sheet.querySelector('.live-responses-table')).not.toBeNull());

        const execute = within(sheet).getByRole('button', { name: 'Execute' });
        const table = sheet.querySelector('.live-responses-table') as HTMLElement;
        // eslint-disable-next-line no-bitwise
        expect(execute.compareDocumentPosition(code) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
        // eslint-disable-next-line no-bitwise
        expect(code.compareDocumentPosition(table) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
        expect(sheet.querySelector('.request-snippets')).toBeNull();
        expect(sheet.querySelector('.curl-command')).toBeNull();
        expect(within(sheet).getAllByTestId('explorer-request-code')).toHaveLength(1);
    });

    it('remembers the chosen language for the next sheet', async () => {
        const { code } = await openGetWidgetCode();
        fireEvent.change(languageSelect(code), { target: { value: 'python' } });
        expect(codeText(code)).toContain('import http.client');

        fireEvent.click(screen.getByTestId('explorer-sheet-close'));
        await waitFor(() => expect(screen.queryByTestId('explorer-sheet')).not.toBeInTheDocument());
        fireEvent.click(screen.getByTestId('explorer-try'));
        const sheet = await screen.findByTestId('explorer-sheet');
        const reopened = await within(sheet).findByTestId('explorer-request-code');
        expect(languageSelect(reopened).value).toBe('python');
    });

    it('copies the shown code and announces it', async () => {
        const writeText = jest.fn(() => Promise.resolve());
        Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText } });
        const { sheet, code } = await openGetWidgetCode();
        enterWidgetId(sheet, 'w1');

        fireEvent.click(within(code).getByRole('button', { name: 'Copy' }));

        await waitFor(() =>
            expect(within(code).getByTestId('explorer-request-code-status')).toHaveTextContent('Copied to clipboard.')
        );
        expect(writeText).toHaveBeenCalledWith(codeText(code));
        expect(String((writeText.mock.calls[0] as unknown[])[0])).toContain('/widgets/w1');
    });

    it('tells the user to copy by hand when the browser cannot copy', async () => {
        Object.defineProperty(navigator, 'clipboard', { configurable: true, value: undefined });
        const { code } = await openGetWidgetCode();

        fireEvent.click(within(code).getByRole('button', { name: 'Copy' }));

        await waitFor(() =>
            expect(within(code).getByTestId('explorer-request-code-status')).toHaveTextContent(
                'Copying is not available in this browser. Select the code and copy it.'
            )
        );
    });

    it('wraps long lines by default and lets the user turn wrapping off', async () => {
        const { code } = await openGetWidgetCode();
        const wrap = within(code).getByRole('checkbox', { name: 'Wrap lines' });
        const output = within(code).getByTestId('explorer-request-code-output');
        expect(wrap).toBeChecked();
        expect(output).not.toHaveClass('explorer-request-code-nowrap');

        fireEvent.click(wrap);

        expect(wrap).not.toBeChecked();
        expect(output).toHaveClass('explorer-request-code-nowrap');
    });

    it('lists the service examples of the operation apart from the generated code and labels them static', async () => {
        const api = SERVICE.apis[KEY] as NonNullable<CatalogService['apis'][string]>;
        const service: CatalogService = {
            ...SERVICE,
            apis: {
                [KEY]: {
                    ...api,
                    codeSnippet: [
                        {
                            endpoint: '/widgets/{widgetId}',
                            language: 'java',
                            codeBlock: 'Widget widget = client.get();',
                        },
                        { endpoint: '/orders', language: 'java', codeBlock: 'other operation' },
                    ],
                },
            },
        };
        const { code } = await openGetWidgetCode({ service });
        const select = languageSelect(code);
        const group = select.querySelector('optgroup[label="Service examples"]') as HTMLOptGroupElement;
        expect(Array.from(group.querySelectorAll('option')).map((option) => option.textContent)).toEqual([
            'java · service example',
        ]);

        fireEvent.change(select, { target: { value: 'example-0' } });

        expect(codeText(code)).toBe('Widget widget = client.get();');
        expect(within(code).getByTestId('explorer-request-code-note')).toHaveTextContent(
            'Example provided by the service. It does not follow the values entered above.'
        );
    });

    it('replaces authorized credentials with placeholders', async () => {
        // Authorize through Swagger UI's own dialog, opened from the API details disclosure.
        renderSwaggerWithTryResponse(
            { ...tryItOutDocument(), security: [{ basicAuth: [] }] },
            () => new Response('{}', { status: 200 })
        );
        await screen.findByTestId('explorer', {}, { timeout: 5000 });
        fireEvent.click(screen.getByTestId('explorer-api-details'));
        fireEvent.click(within(screen.getByTestId('explorer-authorize')).getByRole('button'));
        await waitFor(() => expect(document.querySelector('input[type="password"]')).not.toBeNull());
        const password = document.querySelector('input[type="password"]') as HTMLInputElement;
        const form = password.closest('form') as HTMLFormElement;
        fireEvent.change(form.querySelector('input[type="text"]') as HTMLInputElement, { target: { value: 'USER' } });
        fireEvent.change(password, { target: { value: 'validPassword' } });
        fireEvent.submit(form);
        fireEvent.click(document.querySelector('.modal-ux .close-modal') as HTMLElement);

        fireEvent.click(screen.getAllByTestId('explorer-operation')[2]);
        const sheet = await openTrySheet();
        const code = within(sheet).getByTestId('explorer-request-code');

        expect(codeText(code)).toContain('Authorization: Basic <credentials>');
        expect(codeText(code)).not.toContain(btoa('USER:validPassword'));
        expect(within(code).getByTestId('explorer-request-code-note')).toHaveTextContent(
            'Credentials are shown as placeholders such as <credentials>.'
        );
    });
});
