/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { act, fireEvent, screen, waitFor } from '@testing-library/react';
import '@testing-library/jest-dom';
import type { CatalogContainer, CatalogService } from '../../api/catalog';
import { renderWithQueryClient } from '../../app/test-utils';
import { ExplorerPlugin } from './explorer/ExplorerPlugin';
import SwaggerView from './SwaggerView';

const mockSwaggerProps: Array<Record<string, unknown>> = [];

jest.mock('swagger-ui-react', () => {
    const React = jest.requireActual('react');
    function MockSwagger(props: Record<string, unknown>) {
        mockSwaggerProps.push(props);
        const info = (props.spec as { info?: { title?: string } } | undefined)?.info;
        return React.createElement('div', { 'data-testid': 'swagger-ui' }, info?.title ?? 'untitled');
    }
    MockSwagger.presets = { apis: ['apis-preset'] };
    return { __esModule: true, default: MockSwagger };
});

const KEY_V1 = 'api.rest v1.0.0';
const KEY_V2 = 'api.rest v2.0.0';

function apiInfo(version: string, title: string) {
    return {
        apiId: 'api.rest',
        gatewayUrl: 'api/v1',
        version,
        swaggerUrl: null,
        graphqlUrl: null,
        documentationUrl: null,
        codeSnippet: [{ endpoint: '/test', language: 'java', codeBlock: title }],
        defaultApi: version === '1.0.0',
    };
}

function service(overrides: Partial<CatalogService> = {}): CatalogService {
    return {
        serviceId: 'svc',
        title: 'Service',
        description: '',
        tileDescription: '',
        status: 'UP',
        secured: true,
        baseUrl: 'https://host:10010/svc',
        homePageUrl: '',
        basePath: '/svc/api/v1',
        apiDoc: null,
        defaultApiVersion: KEY_V1,
        apiDocErrorMessage: null,
        apiVersions: [KEY_V1, KEY_V2],
        sso: false,
        ssoAllInstances: false,
        apis: {
            [KEY_V1]: apiInfo('1.0.0', 'v1'),
            [KEY_V2]: apiInfo('2.0.0', 'v2'),
        },
        instances: [],
        ...overrides,
    };
}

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

function jsonResponse(body: unknown, status = 200): Response {
    return {
        ok: status >= 200 && status < 300,
        status,
        statusText: '',
        headers: { get: () => 'application/json' },
        text: () => Promise.resolve(body === undefined ? '' : JSON.stringify(body)),
    } as unknown as Response;
}

function documentFor(title: string) {
    return {
        openapi: '3.0.0',
        info: { title, version: '1.0.0' },
        servers: [{ url: 'https://bad.com/enabler/api/v1' }],
        paths: {},
    };
}

interface PendingRequest {
    url: string;
    resolve: (response: Response) => void;
}

function installSplitFetch(): PendingRequest[] {
    const pending: PendingRequest[] = [];
    global.fetch = jest.fn(
        (input: RequestInfo | URL) =>
            new Promise<Response>((resolve) => {
                pending.push({ url: String(input), resolve });
            })
    ) as unknown as typeof fetch;
    return pending;
}

describe('SwaggerView', () => {
    beforeEach(() => {
        mockSwaggerProps.length = 0;
        Object.defineProperty(document, 'cookie', { configurable: true, get: () => '' });
    });

    it('fetches the default document once, transforms its servers and wires Swagger UI options', async () => {
        const fetchMock: jest.Mock = jest.fn(() => Promise.resolve(jsonResponse(documentFor('Default API'))));
        global.fetch = fetchMock as unknown as typeof fetch;
        renderWithQueryClient(
            <SwaggerView service={service()} tiles={TILES} apiKey={KEY_V1} documentKey={null} generation={1} />
        );

        expect(await screen.findByTestId('swagger-ui')).toHaveTextContent('Default API');
        expect(fetchMock).toHaveBeenCalledTimes(1);
        expect(String(fetchMock.mock.calls[0][0])).toContain('/apidoc/svc');
        expect(String(fetchMock.mock.calls[0][0])).not.toContain(encodeURIComponent(KEY_V1));

        const props = mockSwaggerProps[mockSwaggerProps.length - 1];
        const spec = props.spec as { host?: string; servers?: Array<{ url: string }> };
        expect(spec.host).toEqual('localhost');
        expect(spec.servers).toEqual([{ url: 'http://localhost/enabler/api/v1' }]);
        expect(props.layout).toEqual('ExplorerLayout');
        expect(props.docExpansion).toEqual('full');
        expect(props.filter).toBeUndefined();
        expect(props.requestSnippetsEnabled).toBe(true);
        expect(props.presets).toEqual([['apis-preset']]);
        expect(props.url).toBeUndefined();
        expect(props.responseInterceptor).toBeUndefined();
        expect(typeof props.requestInterceptor).toBe('function');

        Object.defineProperty(document, 'cookie', { configurable: true, get: () => 'XSRF-TOKEN=token-1' });
        const request = (props.requestInterceptor as (req: unknown) => { headers: Record<string, string> })({
            method: 'POST',
            headers: {},
        });
        expect(request.headers['X-XSRF-TOKEN']).toEqual('token-1');

        const plugins = props.plugins as Array<Record<string, unknown>>;
        expect(plugins).toHaveLength(1);
        expect(plugins[0]).toBe(ExplorerPlugin);
        const explorerPlugin = plugins[0] as {
            statePlugins: { spec: { wrapSelectors: { allowTryItOutFor: () => () => boolean } } };
            components: { ExplorerLayout: unknown };
        };
        expect(explorerPlugin.statePlugins.spec.wrapSelectors.allowTryItOutFor()()).toBe(true);
        expect(typeof explorerPlugin.components.ExplorerLayout).toBe('function');
    });

    it('requests the selected API key document through its encoded path', async () => {
        const fetchMock: jest.Mock = jest.fn(() => Promise.resolve(jsonResponse(documentFor('Rest v2'))));
        global.fetch = fetchMock as unknown as typeof fetch;

        renderWithQueryClient(
            <SwaggerView service={service()} tiles={TILES} apiKey={KEY_V2} documentKey={KEY_V2} generation={1} />
        );

        expect(await screen.findByTestId('swagger-ui')).toHaveTextContent('Rest v2');
        expect(String(fetchMock.mock.calls[0][0])).toContain('/apidoc/svc/api.rest%20v2.0.0');
    });

    it('shows a loading state, then an error with an explicit retry that loads the document', async () => {
        const pending = installSplitFetch();
        renderWithQueryClient(
            <SwaggerView service={service()} tiles={TILES} apiKey={KEY_V1} documentKey={null} generation={1} />
        );

        expect(screen.getByTestId('swagger-loading')).toHaveTextContent('Loading API documentation…');
        await waitFor(() => expect(pending).toHaveLength(1));
        await act(async () => {
            pending[0].resolve(
                jsonResponse({ messages: [{ messageNumber: 'ZWEAC104E', messageContent: 'Doc missing' }] }, 404)
            );
        });

        expect(await screen.findByTestId('swagger-error')).toHaveTextContent('Doc missing');
        fireEvent.click(screen.getByTestId('swagger-retry'));
        await waitFor(() => expect(pending).toHaveLength(2));
        await act(async () => {
            pending[1].resolve(jsonResponse(documentFor('Recovered API')));
        });
        expect(await screen.findByTestId('swagger-ui')).toHaveTextContent('Recovered API');
        expect(screen.queryByTestId('swagger-error')).not.toBeInTheDocument();
    });

    it('reports a 401 document refusal to the session expiry callback', async () => {
        global.fetch = jest.fn(() =>
            Promise.resolve(
                jsonResponse({ messages: [{ messageNumber: 'ZWEAT412E', messageContent: 'Expired' }] }, 401)
            )
        ) as unknown as typeof fetch;
        const onUnauthorized = jest.fn();

        renderWithQueryClient(
            <SwaggerView
                service={service()}
                tiles={TILES}
                apiKey={KEY_V1}
                documentKey={null}
                generation={1}
                onUnauthorized={onUnauthorized}
            />
        );

        expect(await screen.findByTestId('swagger-error')).toHaveTextContent('ZWEAT412E');
        await waitFor(() => expect(onUnauthorized).toHaveBeenCalledTimes(1));
    });

    it('keeps one document request across a service poll and never shows an older selection after switching', async () => {
        const pending = installSplitFetch();
        const firstService = service();
        const view = renderWithQueryClient(
            <SwaggerView service={firstService} tiles={TILES} apiKey={KEY_V1} documentKey={KEY_V1} generation={1} />
        );

        expect(screen.getByTestId('swagger-loading')).toBeInTheDocument();
        await waitFor(() => expect(pending).toHaveLength(1));
        expect(pending[0].url).toContain('/apidoc/svc/api.rest%20v1.0.0');

        // A poll delivers a fresh service object with the same ids; it must not start another fetch.
        view.rerender(
            <SwaggerView service={service()} tiles={TILES} apiKey={KEY_V1} documentKey={KEY_V1} generation={1} />
        );
        expect(pending).toHaveLength(1);

        view.rerender(
            <SwaggerView service={service()} tiles={TILES} apiKey={KEY_V2} documentKey={KEY_V2} generation={1} />
        );
        await waitFor(() => expect(pending).toHaveLength(2));
        expect(pending[1].url).toContain('/apidoc/svc/api.rest%20v2.0.0');

        await act(async () => {
            pending[1].resolve(jsonResponse(documentFor('Version 2')));
        });
        expect(await screen.findByTestId('swagger-ui')).toHaveTextContent('Version 2');

        await act(async () => {
            pending[0].resolve(jsonResponse(documentFor('Version 1')));
        });
        expect(screen.getByTestId('swagger-ui')).toHaveTextContent('Version 2');
        expect(screen.queryByText('Version 1')).not.toBeInTheDocument();
    });

    it('prefers the service apiDocErrorMessage when the document request fails', async () => {
        global.fetch = jest.fn(() =>
            Promise.resolve(jsonResponse({ messages: [{ messageNumber: 'ZWEAC104E', messageContent: 'Detail' }] }, 404))
        ) as unknown as typeof fetch;

        renderWithQueryClient(
            <SwaggerView
                service={service({ apiDocErrorMessage: 'Failed to fetch API documentation: invalid definition' })}
                tiles={TILES}
                apiKey={KEY_V1}
                documentKey={null}
                generation={1}
            />
        );

        expect(await screen.findByTestId('swagger-error-message')).toHaveTextContent(
            'Failed to fetch API documentation: invalid definition'
        );
    });

    it('distinguishes a missing document from a document that is not OpenAPI', async () => {
        const fetchMock = jest
            .fn()
            .mockResolvedValueOnce(
                jsonResponse({ messages: [{ messageNumber: 'ZWEAC104E', messageContent: 'Doc missing' }] }, 404)
            )
            .mockResolvedValueOnce(jsonResponse({ status: 'ok' }));
        global.fetch = fetchMock as unknown as typeof fetch;

        renderWithQueryClient(
            <SwaggerView service={service()} tiles={TILES} apiKey={KEY_V1} documentKey={null} generation={1} />
        );

        const missing = await screen.findByTestId('swagger-error');
        expect(missing).toHaveAttribute('data-diagnostic-kind', 'missing-document');
        expect(missing).toHaveTextContent('API document not found');
        expect(screen.getByTestId('swagger-error-number')).toHaveTextContent('ZWEAC104E');
        expect(missing).toHaveTextContent('The service does not publish API documentation for this selection.');
        expect(screen.getByTestId('swagger-error-copy')).toBeInTheDocument();

        fireEvent.click(screen.getByTestId('swagger-retry'));

        await waitFor(() =>
            expect(screen.getByTestId('swagger-error')).toHaveAttribute('data-diagnostic-kind', 'invalid-document')
        );
        expect(screen.getByTestId('swagger-error')).toHaveTextContent('API document could not be read');
        expect(screen.queryByTestId('swagger-ui')).not.toBeInTheDocument();
    });

    it('reports an unreachable catalog as a lost connection', async () => {
        global.fetch = jest.fn(() => Promise.reject(new Error('offline'))) as unknown as typeof fetch;

        renderWithQueryClient(
            <SwaggerView service={service()} tiles={TILES} apiKey={KEY_V1} documentKey={null} generation={1} />
        );

        const error = await screen.findByTestId('swagger-error');
        expect(error).toHaveAttribute('data-diagnostic-kind', 'connectivity');
        expect(error).toHaveTextContent('Connection lost');
        expect(error).toHaveTextContent('Check your network connection or VPN');
        expect(screen.getByTestId('swagger-retry')).toBeInTheDocument();
    });
});
