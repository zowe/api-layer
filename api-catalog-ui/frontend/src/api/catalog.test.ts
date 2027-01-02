/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { ApiError, isApiError } from './errors';
import { ApiClient } from './http';
import { fetchContainers, fetchService, isServiceNotFound, normalizeContainers, normalizeService } from './catalog';

function jsonResponse(body: unknown, status = 200): Response {
    return {
        ok: status >= 200 && status < 300,
        status,
        statusText: '',
        headers: { get: () => 'application/json' },
        text: () => Promise.resolve(body === undefined ? '' : JSON.stringify(body)),
    } as unknown as Response;
}

function noContentResponse(): Response {
    return { ok: true, status: 204, statusText: '', headers: { get: () => null } } as unknown as Response;
}

function clientFor(response: Response | (() => Response)): ApiClient {
    const fetchImpl = jest.fn(() => Promise.resolve(typeof response === 'function' ? response() : response));
    return new ApiClient({ fetchImpl: fetchImpl as unknown as typeof fetch, baseUrl: () => 'https://gw/api' });
}

const CONTAINER = {
    version: '1.0.0',
    id: 'static',
    title: 'Static API Services',
    status: 'UP',
    description: 'Static definitions',
    sso: true,
    hideServiceInfo: true,
    totalServices: 2,
    activeServices: 1,
    customStyleConfig: { docLink: 'Docs|https://docs.example/guide', headerColor: '#102f60', unknown: 1 },
    services: [
        {
            serviceId: 'apicatalog',
            title: 'API Catalog',
            description: 'Catalog description',
            tileDescription: 'Catalog tile',
            status: 'UP',
            secured: true,
            baseUrl: 'https://host:10010/apicatalog',
            homePageUrl: 'https://host:10010/apicatalog/ui/v1',
            basePath: '/apicatalog/api/v1',
            apiDoc: null,
            defaultApiVersion: 'v1',
            apiVersions: ['v1'],
            sso: true,
            ssoAllInstances: true,
            apis: {
                default: null,
                'zowe.apiml.apicatalog v1': {
                    apiId: 'zowe.apiml.apicatalog',
                    gatewayUrl: 'apicatalog/api/v1',
                    version: '1.0.0',
                    swaggerUrl: 'https://host:10010/apicatalog/v3/api-docs',
                    graphqlUrl: null,
                    documentationUrl: 'https://docs.example/catalog',
                    codeSnippet: [{ custom: true }],
                    defaultApi: true,
                },
            },
            instances: ['localhost:apicatalog:10010'],
        },
    ],
};

describe('catalog API contracts', () => {
    it('normalizes the containers payload and keeps the tile metadata and customization', () => {
        const result = normalizeContainers([CONTAINER]);

        expect(result).toHaveLength(1);
        expect(result[0]).toMatchObject({
            id: 'static',
            title: 'Static API Services',
            description: 'Static definitions',
            version: '1.0.0',
            status: 'UP',
            sso: true,
            hideServiceInfo: true,
            totalServices: 2,
            activeServices: 1,
            customStyleConfig: { docLink: 'Docs|https://docs.example/guide', headerColor: '#102f60' },
        });
        expect(result[0].customStyleConfig).not.toHaveProperty('unknown');
        expect(result[0].services[0]).toMatchObject({
            serviceId: 'apicatalog',
            title: 'API Catalog',
            tileDescription: 'Catalog tile',
            basePath: '/apicatalog/api/v1',
            sso: true,
            ssoAllInstances: true,
            apiVersions: ['v1'],
            defaultApiVersion: 'v1',
            instances: ['localhost:apicatalog:10010'],
        });
        expect(result[0].services[0].apis['zowe.apiml.apicatalog v1']).toEqual({
            apiId: 'zowe.apiml.apicatalog',
            gatewayUrl: 'apicatalog/api/v1',
            version: '1.0.0',
            swaggerUrl: 'https://host:10010/apicatalog/v3/api-docs',
            graphqlUrl: null,
            documentationUrl: 'https://docs.example/catalog',
            codeSnippet: [{ custom: true }],
            defaultApi: true,
        });
        expect(result[0].services[0].apis.default).toBeUndefined();
    });

    it('reads an empty body as an empty registry and rejects a non-list payload', () => {
        expect(normalizeContainers(null)).toEqual([]);
        expect(normalizeContainers([])).toEqual([]);
        expect(() => normalizeContainers({ id: 'x' })).toThrow(ApiError);
        expect(() => normalizeContainers({ id: 'x' })).toThrow('The catalog response is not a list of tiles');
    });

    it('rejects a service payload without a service id', () => {
        expect(() => normalizeService({ title: 'No id' })).toThrow('The service response does not name a service id');
        expect(normalizeService({ title: 'From id' }, 'zosmf').serviceId).toEqual('zosmf');
    });

    it('defensively defaults missing service fields instead of leaking undefined values', () => {
        const service = normalizeService({ serviceId: 'minimal' });
        expect(service).toMatchObject({
            title: '',
            status: 'UNKNOWN',
            secured: false,
            sso: false,
            ssoAllInstances: false,
            apiDoc: null,
            apiVersions: [],
            apis: {},
            instances: [],
        });
    });

    it('fetches containers from the catalog container route', async () => {
        const client = clientFor(jsonResponse([CONTAINER]));
        const containers = await fetchContainers(client);
        expect(containers).toHaveLength(1);
        expect((client as unknown as { fetchImpl: jest.Mock }).fetchImpl).toHaveBeenCalledWith(
            'https://gw/api/containers',
            expect.objectContaining({ method: 'GET', credentials: 'include' })
        );
    });

    it('maps a 204 containers answer to an empty registry', async () => {
        const client = clientFor(noContentResponse());
        await expect(fetchContainers(client)).resolves.toEqual([]);
    });

    it('fetches one service by encoded id and treats 204 as not found', async () => {
        const client = clientFor(jsonResponse({ serviceId: 'my service', title: 'My Service' }));
        const service = await fetchService('my service', client);
        expect(service.serviceId).toEqual('my service');
        expect((client as unknown as { fetchImpl: jest.Mock }).fetchImpl).toHaveBeenCalledWith(
            'https://gw/api/services/my%20service',
            expect.objectContaining({ method: 'GET' })
        );

        const missingClient = clientFor(noContentResponse());
        await expect(fetchService('missing', missingClient)).rejects.toMatchObject({ status: 404 });
    });

    it('reports a 404 response as a not-found ApiError', async () => {
        const client = clientFor(jsonResponse({ messages: [] }, 404));
        let caught: unknown;
        try {
            await fetchService('missing', client);
        } catch (error) {
            caught = error;
        }
        expect(isApiError(caught)).toBe(true);
        expect(isServiceNotFound(caught)).toBe(true);
        expect((caught as ApiError).status).toEqual(404);
        expect(isServiceNotFound(new ApiError('other', { status: 500 }))).toBe(false);
    });
});
