/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { fireEvent, screen, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import type { CatalogContainer, CatalogService } from '../../api/catalog';
import { renderWithQueryClient } from '../../app/test-utils';
import SwaggerView from './SwaggerView';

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
    props: Partial<{ operationKey: string | null; onOperationChange: jest.Mock }> = {}
) {
    global.fetch = jest.fn(() => Promise.resolve(jsonResponse(document))) as unknown as typeof fetch;
    return renderWithQueryClient(
        <SwaggerView service={SERVICE} tiles={TILES} apiKey={KEY} documentKey={null} generation={1} {...props} />
    );
}

function operationIds(): string[] {
    return screen.getAllByTestId('explorer-operation').map((row) => row.getAttribute('data-operation-id') ?? '');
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
        expect(within(explorer).queryByText(/API Version:/i)).not.toBeInTheDocument();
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
