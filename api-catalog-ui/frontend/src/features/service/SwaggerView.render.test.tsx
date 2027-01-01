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
import type { CatalogService } from '../../api/catalog';
import { renderWithQueryClient } from '../../app/test-utils';
import SwaggerView from './SwaggerView';

const EXTERNAL_ORIGIN = 'https://dvipa.example.com:10010';
const DEFAULT_KEY = 'zowe.apiml.apicatalog v1.0.0';
const SELECTED_KEY = 'zowe.apiml.apicatalog v2.0.0';

function documentPath(version: string): string {
    return `/apicatalog/api/v1/apidoc/apicatalog/zowe.apiml.apicatalog%20${version}`;
}

function description(version: string): string {
    return `[Other documentation](${EXTERNAL_ORIGIN}/docs)\n\n[Swagger/OpenAPI JSON Document](${EXTERNAL_ORIGIN}${documentPath(
        version
    )})`;
}

function tryItOutDocument(): Record<string, unknown> {
    return {
        openapi: '3.0.3',
        info: { title: 'API Catalog', version: '2.0.0', description: description('2.0.0') },
        servers: [{ url: `${EXTERNAL_ORIGIN}/apicatalog/api/v1` }],
        paths: {
            '/apidoc/apicatalog': {
                get: { summary: 'Get document', responses: { 200: { description: 'OK' } } },
            },
        },
    };
}

function jsonResponse(body: unknown): Response {
    return {
        ok: true,
        status: 200,
        statusText: '',
        headers: { get: () => 'application/json' },
        text: () => Promise.resolve(JSON.stringify(body)),
    } as unknown as Response;
}

const service: CatalogService = {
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
    defaultApiVersion: 'zowe.apiml.gateway v1.0.0',
    apiDocErrorMessage: null,
    apiVersions: ['zowe.apiml.gateway v1.0.0'],
    sso: false,
    ssoAllInstances: false,
    apis: {
        'zowe.apiml.gateway v1.0.0': {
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

const catalogService = (): CatalogService => ({
    ...service,
    serviceId: 'apicatalog',
    title: 'API Catalog',
    basePath: '/',
    apiDoc: null,
    defaultApiVersion: DEFAULT_KEY,
    apiVersions: [DEFAULT_KEY, SELECTED_KEY],
    apis: {
        [DEFAULT_KEY]: {
            apiId: 'zowe.apiml.apicatalog',
            gatewayUrl: 'apicatalog/api/v1',
            version: '1.0.0',
            swaggerUrl: null,
            graphqlUrl: null,
            documentationUrl: null,
            codeSnippet: [],
            defaultApi: true,
        },
        [SELECTED_KEY]: {
            apiId: 'zowe.apiml.apicatalog',
            gatewayUrl: 'apicatalog/api/v1',
            version: '2.0.0',
            swaggerUrl: null,
            graphqlUrl: null,
            documentationUrl: null,
            codeSnippet: [],
            defaultApi: false,
        },
    },
});

describe('SwaggerView with the real Swagger UI', () => {
    it('renders the transformed document in Swagger UI', async () => {
        global.fetch = jest.fn(() =>
            Promise.resolve(
                jsonResponse({
                    openapi: '3.0.0',
                    info: { title: 'API Gateway', version: '1.0.0' },
                    servers: [{ url: 'https://bad.com/gateway/api/v1' }],
                    paths: {},
                })
            )
        ) as unknown as typeof fetch;

        renderWithQueryClient(
            <SwaggerView
                service={service}
                tiles={[]}
                apiKey="zowe.apiml.gateway v1.0.0"
                documentKey={null}
                generation={1}
            />
        );

        expect(await screen.findByText(/Servers/, {}, { timeout: 5000 })).toBeInTheDocument();
        expect(
            await screen.findByText(/http:\/\/localhost\/gateway\/api\/v1/, {}, { timeout: 5000 })
        ).toBeInTheDocument();
    });

    it.each([{ swagger: '2.0' }, { openapi: '3.1.0' }])(
        'renders the download link on the signed-in origin for the default %j document',
        async (format) => {
            global.fetch = jest.fn(() =>
                Promise.resolve(
                    jsonResponse({
                        ...format,
                        info: { title: 'API Catalog', version: '1.0.0', description: description('1.0.0') },
                        paths: {},
                    })
                )
            ) as unknown as typeof fetch;

            renderWithQueryClient(
                <SwaggerView
                    service={catalogService()}
                    tiles={[]}
                    apiKey={DEFAULT_KEY}
                    documentKey={null}
                    generation={1}
                />
            );

            const link = await screen.findByRole(
                'link',
                { name: 'Swagger/OpenAPI JSON Document', hidden: true },
                { timeout: 5000 }
            );
            expect(link).toHaveAttribute('href', window.location.origin + documentPath('1.0.0'));
            expect(screen.getByRole('link', { name: 'Other documentation', hidden: true })).toHaveAttribute(
                'href',
                `${EXTERNAL_ORIGIN}/docs`
            );
        }
    );

    it.each([{ swagger: '2.0' }, { openapi: '3.1.0' }])(
        'renders the download link on the signed-in origin for a selected %j version',
        async (format) => {
            const fetchMock: jest.Mock = jest.fn(() =>
                Promise.resolve(
                    jsonResponse({
                        ...format,
                        info: { title: 'Selected API', version: '2.0.0', description: description('2.0.0') },
                        paths: {},
                    })
                )
            );
            global.fetch = fetchMock as unknown as typeof fetch;

            renderWithQueryClient(
                <SwaggerView
                    service={catalogService()}
                    tiles={[]}
                    apiKey={SELECTED_KEY}
                    documentKey={SELECTED_KEY}
                    generation={1}
                />
            );

            const link = await screen.findByRole(
                'link',
                { name: 'Swagger/OpenAPI JSON Document', hidden: true },
                { timeout: 5000 }
            );
            expect(link).toHaveAttribute('href', window.location.origin + documentPath('2.0.0'));
            expect(String(fetchMock.mock.calls[0][0])).toContain('/apidoc/apicatalog/zowe.apiml.apicatalog%20v2.0.0');
        }
    );

    it.each([
        ['application/json', JSON.stringify(tryItOutDocument()), `${EXTERNAL_ORIGIN}${documentPath('2.0.0')}`],
        ['text/plain', 'Service is up', 'Service is up'],
    ])('keeps a Try it out %s response exactly as the service returned it', async (contentType, body, expected) => {
        const fetchMock: jest.Mock = jest
            .fn()
            .mockResolvedValueOnce(jsonResponse(tryItOutDocument()))
            .mockResolvedValueOnce(new Response(body, { headers: { 'Content-Type': contentType } }));
        global.fetch = fetchMock as unknown as typeof fetch;

        renderWithQueryClient(
            <SwaggerView
                service={catalogService()}
                tiles={[]}
                apiKey={SELECTED_KEY}
                documentKey={SELECTED_KEY}
                generation={1}
            />
        );

        // The operation detail owns Try it out (E5): its trigger opens the E6 side sheet, where
        // Swagger UI's own try-it-out sends the request and renders the live response. Swagger UI
        // resolves the operation subtree asynchronously and an unresolved operation cannot be
        // executed, so wait for the detail's response body (rendered once resolved) first.
        await screen.findByTestId('explorer-response-empty', {}, { timeout: 5000 });
        fireEvent.click(screen.getByTestId('explorer-try'));
        const sheet = await screen.findByTestId('explorer-sheet');
        fireEvent.click(within(sheet).getByRole('button', { name: 'Execute' }));

        await waitFor(() => expect(sheet.querySelector('.live-responses-table')).toHaveTextContent(expected));
        const lastCall = fetchMock.mock.calls[fetchMock.mock.calls.length - 1];
        expect(String(lastCall[0])).toEqual(`${window.location.origin}/apicatalog/api/v1/apidoc/apicatalog`);
    });

    it('renders the selected operation detail of the document instead of a Swagger UI opblock', async () => {
        global.fetch = jest.fn(() => Promise.resolve(jsonResponse(tryItOutDocument()))) as unknown as typeof fetch;

        renderWithQueryClient(
            <SwaggerView
                service={catalogService()}
                tiles={[]}
                apiKey={SELECTED_KEY}
                documentKey={SELECTED_KEY}
                generation={1}
            />
        );

        // The Explorer renders the document's own operation detail (E5); Try it out is its sheet (E6).
        const heading = await screen.findByTestId('explorer-operation-heading', {}, { timeout: 10000 });
        expect(heading).toHaveTextContent('Get document');
        expect(screen.getByTestId('explorer-route')).toHaveTextContent('/apidoc/apicatalog');
        expect(screen.getByTestId('explorer-try')).toBeInTheDocument();
    });
});
