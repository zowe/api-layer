/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { codeSnippetsFor, transformSwaggerToCurrentHost, updateCsrfHeader } from './swaggerTransforms';
import type { ApiInfo } from '../../api/catalog';

const LOCALHOST = { protocol: 'http:', host: 'localhost' };

function api(overrides: Partial<ApiInfo> = {}): ApiInfo {
    return {
        apiId: 'zowe.apiml.rest',
        gatewayUrl: 'api/v1',
        version: '1.0.0',
        swaggerUrl: null,
        graphqlUrl: null,
        documentationUrl: null,
        codeSnippet: [],
        defaultApi: false,
        ...overrides,
    };
}

describe('Swagger host transform', () => {
    it('sets the document host and points non-gateway servers at the current origin', () => {
        const document = {
            openapi: '3.0.0',
            servers: [{ url: 'https://bad.com/enabler/api/v1', description: 'main' }],
        };

        const result = transformSwaggerToCurrentHost<Record<string, unknown>>(
            document,
            { basePath: '/enabler/api/v1' },
            LOCALHOST
        );

        expect(result.host).toEqual('localhost');
        expect(result.servers).toEqual([{ url: 'http://localhost/enabler/api/v1', description: 'main' }]);
        expect(document.servers[0].url).toEqual('https://bad.com/enabler/api/v1');
    });

    it('keeps the service base path in front of a gateway server path', () => {
        const document = { servers: [{ url: 'https://bad.com/gateway/api/v1' }] };

        expect(
            transformSwaggerToCurrentHost<Record<string, unknown>>(document, { basePath: '/' }, LOCALHOST).servers
        ).toEqual([{ url: 'http://localhost/gateway/api/v1' }]);
        expect(
            transformSwaggerToCurrentHost<Record<string, unknown>>(document, { basePath: '/gateway/api/v1' }, LOCALHOST)
                .servers
        ).toEqual([{ url: 'http://localhost/gateway/api/v1/gateway/api/v1' }]);
    });

    it('treats a relative server entry as a path below the current origin and leaves documents without servers alone', () => {
        expect(
            transformSwaggerToCurrentHost<Record<string, unknown>>(
                { servers: [{ url: '/relative/api' }] },
                { basePath: '/svc' },
                LOCALHOST
            ).servers
        ).toEqual([{ url: 'http://localhost/relative/api' }]);
        expect(
            transformSwaggerToCurrentHost<Record<string, unknown>>({ openapi: '3.0.0' }, { basePath: '' }, LOCALHOST)
        ).toEqual({
            openapi: '3.0.0',
            host: 'localhost',
        });
    });
});

describe('Swagger document download link', () => {
    const EXTERNAL_ORIGIN = 'https://dvipa.example.com:10010';
    const documentPath = (version: string) => `/apicatalog/api/v1/apidoc/apicatalog/zowe.apiml.apicatalog%20${version}`;
    const description = (version: string) =>
        `[Other documentation](${EXTERNAL_ORIGIN}/docs)\n\n[Swagger/OpenAPI JSON Document](${EXTERNAL_ORIGIN}${documentPath(
            version
        )})`;

    it('points the appended Swagger/OpenAPI JSON Document link at the current origin and keeps the encoded path', () => {
        const document = {
            openapi: '3.1.0',
            info: { title: 'API Catalog', description: description('1.0.0') },
        };

        const result = transformSwaggerToCurrentHost<Record<string, unknown>>(
            document,
            { basePath: '/svc' },
            LOCALHOST
        );
        const info = result.info as { description: string };

        expect(info.description).toEqual(
            `[Other documentation](${EXTERNAL_ORIGIN}/docs)\n\n[Swagger/OpenAPI JSON Document](http://localhost${documentPath(
                '1.0.0'
            )})`
        );
    });

    it('leaves every other description link, and the link outside the end of the description, untouched', () => {
        const otherLinks = `[Other documentation](${EXTERNAL_ORIGIN}/docs) [Gateway](https://dvipa.example.com:10010/gateway/api/v1)`;
        const notAtTheEnd = `[Swagger/OpenAPI JSON Document](${EXTERNAL_ORIGIN}${documentPath(
            '1.0.0'
        )})\n\nMore text after the download link`;

        [otherLinks, notAtTheEnd, `[Swagger/OpenAPI JSON Document](${EXTERNAL_ORIGIN}/docs)`].forEach(
            (descriptionText) => {
                const document = { openapi: '3.1.0', info: { title: 'API Catalog', description: descriptionText } };

                const result = transformSwaggerToCurrentHost<Record<string, unknown>>(
                    document,
                    { basePath: '/svc' },
                    LOCALHOST
                );

                expect((result.info as { description: string }).description).toEqual(descriptionText);
            }
        );
    });

    it('leaves a missing info, a non-string description and a description without the link alone', () => {
        [
            { openapi: '3.0.0' },
            { openapi: '3.0.0', info: { title: 'API Catalog' } },
            { openapi: '3.0.0', info: { title: 'API Catalog', description: 42 } },
            { openapi: '3.0.0', info: null },
        ].forEach((document) => {
            expect(
                transformSwaggerToCurrentHost<Record<string, unknown>>(document, { basePath: '/svc' }, LOCALHOST)
            ).toEqual({ ...document, host: 'localhost' });
        });
    });

    it('does not mutate the input document, including its nested info and servers', () => {
        const document = {
            openapi: '3.1.0',
            info: { title: 'API Catalog', description: description('1.0.0') },
            servers: [{ url: 'https://bad.com/enabler/api/v1' }],
        };
        const snapshot = JSON.stringify(document);

        const result = transformSwaggerToCurrentHost<Record<string, unknown>>(
            document,
            { basePath: '/svc' },
            LOCALHOST
        );

        expect(JSON.stringify(document)).toEqual(snapshot);
        expect(result.info).not.toBe(document.info);
        expect(result.servers).not.toBe(document.servers);
    });
});

describe('Swagger XSRF request interceptor', () => {
    beforeEach(() => {
        Object.defineProperty(document, 'cookie', {
            configurable: true,
            get: () => 'XSRF-TOKEN=test-csrf-token',
        });
    });

    afterEach(() => {
        Object.defineProperty(document, 'cookie', {
            configurable: true,
            get: () => '',
        });
    });

    it('adds the X-XSRF-TOKEN header for non-GET requests when the cookie is present', () => {
        const request = { method: 'POST', headers: {} as Record<string, string> };
        expect(updateCsrfHeader(request).headers['X-XSRF-TOKEN']).toEqual('test-csrf-token');
        const put = { method: 'PUT', headers: {} as Record<string, string> };
        expect(updateCsrfHeader(put).headers['X-XSRF-TOKEN']).toEqual('test-csrf-token');
    });

    it('does not add the header for GET requests', () => {
        const request = { method: 'GET', headers: {} as Record<string, string> };
        expect(updateCsrfHeader(request).headers['X-XSRF-TOKEN']).toBeUndefined();
    });

    it('does not add the header when the XSRF-TOKEN cookie is absent', () => {
        Object.defineProperty(document, 'cookie', {
            configurable: true,
            get: () => '',
        });
        const request = { method: 'POST', headers: {} as Record<string, string> };
        expect(updateCsrfHeader(request).headers['X-XSRF-TOKEN']).toBeUndefined();
    });

    it('returns the original request object', () => {
        const request = { method: 'POST', headers: {} as Record<string, string> };
        expect(updateCsrfHeader(request)).toBe(request);
    });
});

describe('configured code snippets', () => {
    const snippets = { endpoint: '/test', language: 'java', codeBlock: 'code' };

    it('uses the snippets of the selected API key first', () => {
        const service = {
            defaultApiVersion: 'api v1',
            apis: {
                'api v1': api({ codeSnippet: [{ codeBlock: 'default' }] }),
                'api v2': api({ version: '2.0.0', codeSnippet: [snippets] }),
            },
        };
        expect(codeSnippetsFor(service, 'api v2')).toEqual([snippets]);
    });

    it('falls back to the default API version and then to the default map entry', () => {
        expect(
            codeSnippetsFor(
                {
                    defaultApiVersion: 'api v1',
                    apis: { 'api v1': api({ codeSnippet: [snippets] }) },
                },
                'api v2'
            )
        ).toEqual([snippets]);
        expect(
            codeSnippetsFor(
                {
                    defaultApiVersion: null,
                    apis: { default: api({ codeSnippet: [snippets] }) },
                },
                null
            )
        ).toEqual([snippets]);
        expect(codeSnippetsFor({ defaultApiVersion: null, apis: {} }, null)).toEqual([]);
    });
});
