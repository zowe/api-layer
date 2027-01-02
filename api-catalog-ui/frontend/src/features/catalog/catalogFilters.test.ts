/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import type { CatalogContainer, CatalogService } from '../../api/catalog';
import {
    EMPTY_FILTERS,
    apiBasePath,
    apiIds,
    buildCatalogRows,
    catalogFilterParams,
    countCatalogServices,
    documentationLinks,
    graphqlUrl,
    hasActiveFilters,
    parseCatalogFilters,
    ssoLabel,
    statusKey,
    statusLabel,
} from './catalogFilters';
import { catalogReturnPath, rememberCatalogSearch, resetCatalogMemory } from './catalogMemory';

function service(overrides: Partial<CatalogService>): CatalogService {
    return {
        serviceId: 'svc',
        title: 'Service',
        description: '',
        tileDescription: '',
        status: 'UP',
        secured: true,
        baseUrl: 'https://host/svc',
        homePageUrl: '',
        basePath: '',
        apiDoc: null,
        defaultApiVersion: 'v1',
        apiDocErrorMessage: null,
        apiVersions: ['v1'],
        sso: false,
        ssoAllInstances: false,
        apis: {},
        instances: [],
        ...overrides,
    };
}

function container(id: string, services: CatalogService[]): CatalogContainer {
    return {
        id,
        title: `Tile ${id}`,
        description: '',
        version: '1.0.0',
        status: 'UP',
        sso: false,
        hideServiceInfo: false,
        totalServices: null,
        activeServices: null,
        customStyleConfig: null,
        services,
    };
}

const CONTAINERS: CatalogContainer[] = [
    container('static', [
        service({ serviceId: 'zosmf', title: 'z/OSMF', status: 'UP', sso: false }),
        service({ serviceId: 'apicatalog', title: 'API Catalog', status: 'UP', sso: true }),
        service({ serviceId: 'apigateway', title: 'API Gateway', status: 'DOWN', sso: true }),
    ]),
    container('sample', [service({ serviceId: 'sample', title: 'Sample Service', status: 'weird', sso: false })]),
];

describe('catalog URL filters', () => {
    it('reads q, status and sso from the URL', () => {
        expect(parseCatalogFilters('?q=cache&status=UP&sso=true')).toEqual({ q: 'cache', status: 'UP', sso: true });
        expect(parseCatalogFilters(new URLSearchParams('q=a+b&status=down'))).toEqual({
            q: 'a b',
            status: 'DOWN',
            sso: false,
        });
    });

    it('ignores unknown status values and an empty query', () => {
        expect(parseCatalogFilters('')).toEqual(EMPTY_FILTERS);
        expect(parseCatalogFilters('?status=broken&sso=false')).toEqual(EMPTY_FILTERS);
    });

    it('writes only the active values, so the URL stays shareable', () => {
        expect(catalogFilterParams(EMPTY_FILTERS).toString()).toEqual('');
        expect(catalogFilterParams({ q: 'cache', status: 'UP', sso: true }).toString()).toEqual(
            'q=cache&status=UP&sso=true'
        );
        expect(catalogFilterParams({ q: '', status: 'DOWN', sso: false }).toString()).toEqual('status=DOWN');
        expect(hasActiveFilters({ q: '', status: '', sso: true })).toBe(true);
        expect(hasActiveFilters(EMPTY_FILTERS)).toBe(false);
    });

    it('round-trips a query with special characters', () => {
        const filters = { q: 'a&b=c d', status: 'UNKNOWN' as const, sso: true };
        expect(parseCatalogFilters(catalogFilterParams(filters))).toEqual(filters);
    });
});

describe('status and SSO labels', () => {
    it('distinguishes UP, DOWN and unknown in text', () => {
        expect(statusKey('UP')).toEqual('UP');
        expect(statusKey('DOWN')).toEqual('DOWN');
        expect(statusKey('STARTING')).toEqual('UNKNOWN');
        expect(statusKey(undefined)).toEqual('UNKNOWN');
        expect(statusLabel('UP')).toEqual('Running');
        expect(statusLabel('DOWN')).toEqual('Unavailable');
        expect(statusLabel('weird')).toEqual('Unknown');
        expect(statusLabel(null)).toEqual('Unknown');
    });

    it('labels SSO support in text', () => {
        expect(ssoLabel({ sso: true })).toEqual('Supported');
        expect(ssoLabel({ sso: false })).toEqual('Not supported');
    });
});

describe('service metadata helpers', () => {
    it('uses the registered base path when there is one', () => {
        expect(apiBasePath(service({ basePath: '/apicatalog/api/v1' }))).toEqual('/apicatalog/api/v1');
    });

    it('builds the base path from the registered gateway prefix when the registration carries no base path', () => {
        const apiml2 = service({
            serviceId: 'apiml2',
            apis: {
                default: {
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
        });
        expect(apiBasePath(apiml2)).toEqual('/apiml2/gateway/api/v1');
        expect(apiBasePath(service({ serviceId: 'bare' }))).toEqual('/bare');
    });

    it('renders the base path the server registers for the primary and an additional gateway', () => {
        // ContainerService.createAPIServiceFromInstance registers "/" for the primary gateway and
        // "/<apimlId>" for an additional one (ContainerServiceTest pins "/apimlid").
        const primary = service({
            serviceId: 'gateway',
            title: 'API Gateway',
            basePath: '/',
            apis: {
                default: {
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
        });
        const apiml2 = service({
            serviceId: 'apiml2',
            title: 'API Gateway (apiml2)',
            basePath: '/apiml2',
            apis: {
                default: {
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
        });
        expect(apiBasePath(primary)).toEqual('/');
        expect(apiBasePath(apiml2)).toEqual('/apiml2');
    });

    it('prefers api info of the selected version and falls back to default', () => {
        const svc = service({
            serviceId: 'multi',
            defaultApiVersion: 'v1',
            apis: {
                v1: {
                    apiId: 'api',
                    gatewayUrl: 'gateway/api/v1',
                    version: '1.0.0',
                    swaggerUrl: null,
                    graphqlUrl: null,
                    documentationUrl: null,
                    codeSnippet: [],
                    defaultApi: true,
                },
                v2: {
                    apiId: 'api',
                    gatewayUrl: 'gateway/api/v2',
                    version: '2.0.0',
                    swaggerUrl: null,
                    graphqlUrl: null,
                    documentationUrl: null,
                    codeSnippet: [],
                    defaultApi: false,
                },
            },
        });
        expect(apiBasePath(svc, 'v2')).toEqual('/multi/gateway/api/v2');
        expect(apiBasePath(svc)).toEqual('/multi/gateway/api/v1');
    });

    it('lists distinct API ids and documentation links from the registration', () => {
        const svc = service({
            apis: {
                a: {
                    apiId: 'zowe.apiml.a',
                    gatewayUrl: 'a',
                    version: '1.0.0',
                    swaggerUrl: null,
                    graphqlUrl: null,
                    documentationUrl: 'https://docs.example/a',
                    codeSnippet: [],
                    defaultApi: true,
                },
                b: {
                    apiId: 'zowe.apiml.a',
                    gatewayUrl: 'b',
                    version: '2.0.0',
                    swaggerUrl: null,
                    graphqlUrl: 'graphql',
                    documentationUrl: 'https://docs.example/a',
                    codeSnippet: [],
                    defaultApi: false,
                },
                c: {
                    apiId: 'zowe.apiml.c',
                    gatewayUrl: 'c',
                    version: '3.0.0',
                    swaggerUrl: null,
                    graphqlUrl: null,
                    documentationUrl: 'https://docs.example/c',
                    codeSnippet: [],
                    defaultApi: false,
                },
            },
        });
        expect(apiIds(svc)).toEqual(['zowe.apiml.a', 'zowe.apiml.c']);
        expect(documentationLinks(svc)).toEqual([
            { apiId: 'zowe.apiml.a', url: 'https://docs.example/a' },
            { apiId: 'zowe.apiml.c', url: 'https://docs.example/c' },
        ]);
        expect(graphqlUrl(svc)).toEqual('graphql');
        expect(graphqlUrl(service({}))).toBeNull();
    });
});

describe('catalog rows', () => {
    it('lists every service of every tile in alphabetical order with its tile', () => {
        const rows = buildCatalogRows(CONTAINERS, EMPTY_FILTERS);
        expect(rows.map((row) => row.service.serviceId)).toEqual(['apicatalog', 'apigateway', 'sample', 'zosmf']);
        expect(rows.map((row) => row.statusLabel)).toEqual(['Running', 'Unavailable', 'Unknown', 'Running']);
        expect(rows[0].container.id).toEqual('static');
        expect(rows[3].container.id).toEqual('static');
        expect(countCatalogServices(CONTAINERS)).toEqual(4);
    });

    it('searches title and id case-insensitively', () => {
        expect(
            buildCatalogRows(CONTAINERS, { q: 'catalog', status: '', sso: false }).map((r) => r.service.serviceId)
        ).toEqual(['apicatalog']);
        expect(
            buildCatalogRows(CONTAINERS, { q: 'Z/OSMF', status: '', sso: false }).map((r) => r.service.serviceId)
        ).toEqual(['zosmf']);
        expect(
            buildCatalogRows(CONTAINERS, { q: 'SAMPLE', status: '', sso: false }).map((r) => r.service.serviceId)
        ).toEqual(['sample']);
        expect(
            buildCatalogRows(CONTAINERS, { q: 'gateway', status: '', sso: false }).map((r) => r.service.serviceId)
        ).toEqual(['apigateway']);
    });

    it('combines the status and SSO filters', () => {
        expect(
            buildCatalogRows(CONTAINERS, { q: '', status: 'DOWN', sso: true }).map((r) => r.service.serviceId)
        ).toEqual(['apigateway']);
        expect(
            buildCatalogRows(CONTAINERS, { q: '', status: 'DOWN', sso: false }).map((r) => r.service.serviceId)
        ).toEqual(['apigateway']);
        expect(
            buildCatalogRows(CONTAINERS, { q: '', status: 'UP', sso: true }).map((r) => r.service.serviceId)
        ).toEqual(['apicatalog']);
        expect(
            buildCatalogRows(CONTAINERS, { q: '', status: 'UNKNOWN', sso: false }).map((r) => r.service.serviceId)
        ).toEqual(['sample']);
        expect(
            buildCatalogRows(CONTAINERS, { q: 'api', status: 'UP', sso: false }).map((r) => r.service.serviceId)
        ).toEqual(['apicatalog']);
    });

    it('returns no rows when nothing matches', () => {
        expect(buildCatalogRows(CONTAINERS, { q: 'nothing', status: '', sso: false })).toEqual([]);
        expect(buildCatalogRows([], EMPTY_FILTERS)).toEqual([]);
    });
});

describe('catalog return memory', () => {
    beforeEach(() => resetCatalogMemory());

    it('keeps the last catalog search for the back link of the service details', () => {
        expect(catalogReturnPath()).toEqual('/catalog');
        rememberCatalogSearch('?q=cache&status=UP&sso=true');
        expect(catalogReturnPath()).toEqual('/catalog?q=cache&status=UP&sso=true');
        rememberCatalogSearch('');
        expect(catalogReturnPath()).toEqual('/catalog');
    });

    it('normalizes a search without the leading question mark', () => {
        rememberCatalogSearch('q=cache');
        expect(catalogReturnPath()).toEqual('/catalog?q=cache');
    });
});
