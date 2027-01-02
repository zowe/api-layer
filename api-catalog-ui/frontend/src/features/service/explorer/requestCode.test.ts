/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { File as NodeFile } from 'node:buffer';
import { fromJS, Map as ImmutableMap } from 'immutable';
import {
    DEFAULT_LANGUAGE,
    generateRequestCode,
    languageByKey,
    normalizeRequest,
    previewRequest,
    REQUEST_CODE_LANGUAGES,
    redactRequest,
    sensitiveNames,
    staticExamples,
    toHar,
} from './requestCode';
import type { RequestModel } from './requestCode';

const URL_WITH_VALUE = 'https://catalog.test/apicatalog/api/v1/apidoc/gateway';

function getRequest(overrides: Partial<RequestModel> = {}): RequestModel {
    return {
        method: 'GET',
        url: URL_WITH_VALUE,
        headers: [['accept', 'application/json']],
        body: { kind: 'none' },
        ...overrides,
    };
}

describe('request code languages', () => {
    it('offers the three cURL variants as shell commands and eight generated clients', () => {
        expect(REQUEST_CODE_LANGUAGES.filter((language) => language.group === 'Shell').map((l) => l.label)).toEqual([
            'cURL (bash)',
            'cURL (PowerShell)',
            'cURL (CMD)',
        ]);
        expect(REQUEST_CODE_LANGUAGES.filter((language) => language.group !== 'Shell')).toHaveLength(8);
        expect(new Set(REQUEST_CODE_LANGUAGES.map((language) => language.key)).size).toBe(11);
        expect(languageByKey(DEFAULT_LANGUAGE)?.label).toBe('cURL (bash)');
        expect(languageByKey('unknown')).toBeUndefined();
    });
});

describe('generateRequestCode', () => {
    const generated = REQUEST_CODE_LANGUAGES.filter((language) => language.httpsnippet !== undefined);

    it.each(generated.map((language) => [language.label, language.key]))(
        '%s uses the URL of the entered values, not the document example',
        (_label, key) => {
            const code = generateRequestCode(key, getRequest(), {});
            expect(code).toContain('/apicatalog/api/v1/apidoc/gateway');
            expect(code).not.toContain('//apicatalog');
        }
    );

    // The Catalog's Content-Security-Policy has no 'unsafe-eval': a generator that compiles code at
    // run time with `new Function` (ajv behind httpsnippet 2's har-validator) fails in the browser
    // although it passes here.
    it.each([
        ['GET without body', getRequest()],
        [
            'POST with a JSON body',
            {
                ...getRequest(),
                method: 'POST',
                headers: [['Content-Type', 'application/json']] as [string, string][],
                body: { kind: 'text' as const, text: '{"a":1}' },
            },
        ],
    ])('generates every language without evaluating code at run time (%s)', (_name, request) => {
        const OriginalFunction = globalThis.Function;
        const blocked = function blockedEval() {
            throw new EvalError("Refused to evaluate a string as JavaScript because 'unsafe-eval' is not allowed");
        };
        blocked.prototype = OriginalFunction.prototype;
        jest.isolateModules(() => {
            // A fresh module graph, so no generator reuses code compiled by the tests above.
            // eslint-disable-next-line global-require
            const fresh = require('./requestCode') as typeof import('./requestCode');
            globalThis.Function = blocked as unknown as FunctionConstructor;
            try {
                const missing = fresh.REQUEST_CODE_LANGUAGES.filter((language) => language.httpsnippet !== undefined)
                    .filter((language) => fresh.generateRequestCode(language.key, request, {}) === null)
                    .map((language) => language.key);
                expect(missing).toEqual([]);
            } finally {
                globalThis.Function = OriginalFunction;
            }
        });
    });

    it.each(
        REQUEST_CODE_LANGUAGES.filter((language) => language.httpsnippet !== undefined).map((language) => [
            language.label,
            language.key,
        ])
    )('%s keeps {name} and <api-key> placeholders of the URL as written', (_label, key) => {
        const code = generateRequestCode(
            key,
            { ...getRequest(), url: 'https://catalog.test/api/widgets/{id}?q={q}&key=<api-key>' },
            {}
        );
        expect(code).toContain('/api/widgets/{id}');
        expect(code).toContain('{q}');
        expect(code).toContain('<api-key>');
        expect(code).not.toMatch(/__placeholder_\d+__/);
    });

    it('sends the method, headers and the text body to the generated client', () => {
        const code = generateRequestCode(
            'python',
            getRequest({
                method: 'POST',
                headers: [
                    ['accept', 'application/json'],
                    ['Content-Type', 'application/json'],
                ],
                body: { kind: 'text', text: '{"name":"w1"}' },
            }),
            {}
        );
        expect(code).toContain('"POST"');
        expect(code).toContain('{\\"name\\":\\"w1\\"}');
        expect(code).toContain('\'Content-Type\': "application/json"');
    });

    it('passes the cURL variants to Swagger UI own generators as an Immutable request', () => {
        const curl = jest.fn(() => 'curl -X GET');
        const code = generateRequestCode('curl_bash', getRequest({ body: { kind: 'text', text: 'payload' } }), {
            requestSnippetGenerator_curl_bash: curl,
        });
        expect(code).toBe('curl -X GET');
        const request = (curl.mock.calls[0] as unknown[])[0] as ImmutableMap<string, unknown>;
        expect(request.get('url')).toBe(URL_WITH_VALUE);
        expect(request.get('method')).toBe('GET');
        expect((request.get('headers') as ImmutableMap<string, string>).get('accept')).toBe('application/json');
        expect(request.get('body')).toBe('payload');
    });

    it('gives Swagger UI form fields as an ordered map and files as curl file references', () => {
        const curl = jest.fn(() => 'curl');
        generateRequestCode(
            'curl_cmd',
            getRequest({
                method: 'POST',
                body: {
                    kind: 'form',
                    fields: [
                        { name: 'name', value: 'w1' },
                        { name: 'file', fileName: 'widget.bin' },
                    ],
                },
            }),
            { requestSnippetGenerator_curl_cmd: curl }
        );
        const body = ((curl.mock.calls[0] as unknown[])[0] as ImmutableMap<string, unknown>).get(
            'body'
        ) as ImmutableMap<string, string>;
        expect(body.toJS()).toEqual({ name: 'w1', file: '@widget.bin' });
    });

    it('returns null when the generator is missing or fails', () => {
        expect(generateRequestCode('curl_bash', getRequest(), {})).toBeNull();
        expect(generateRequestCode('unknown', getRequest(), {})).toBeNull();
        expect(generateRequestCode('python', getRequest({ url: 'not a url' }), {})).toBeNull();
    });
});

describe('toHar', () => {
    it('describes the request with its headers and text body', () => {
        expect(
            toHar(
                getRequest({
                    method: 'PUT',
                    headers: [['Content-Type', 'application/json; charset=utf-8']],
                    body: { kind: 'text', text: '{}' },
                })
            )
        ).toEqual({
            method: 'PUT',
            url: URL_WITH_VALUE,
            httpVersion: 'HTTP/1.1',
            headers: [{ name: 'Content-Type', value: 'application/json; charset=utf-8' }],
            queryString: [],
            cookies: [],
            headersSize: -1,
            bodySize: -1,
            postData: { mimeType: 'application/json; charset=utf-8', text: '{}' },
        });
    });

    it('describes form fields as HAR params and leaves a request without a body without postData', () => {
        const har = toHar(
            getRequest({
                method: 'POST',
                headers: [['content-type', 'multipart/form-data']],
                body: {
                    kind: 'form',
                    fields: [
                        { name: 'file', fileName: 'a.txt' },
                        { name: 'n', value: '1' },
                    ],
                },
            })
        );
        expect(har.postData).toEqual({
            mimeType: 'multipart/form-data',
            params: [
                { name: 'file', fileName: 'a.txt' },
                { name: 'n', value: '1' },
            ],
        });
        expect(toHar(getRequest()).postData).toBeUndefined();
    });
});

describe('normalizeRequest', () => {
    it('keeps the URL, upper-cases the method and lists the headers', () => {
        expect(
            normalizeRequest({
                url: URL_WITH_VALUE,
                method: 'get',
                headers: { accept: 'application/json' },
                credentials: 'same-origin',
            })
        ).toEqual(getRequest());
    });

    it('reads string bodies as text, objects as JSON and FormData as form fields', () => {
        expect(normalizeRequest({ url: URL_WITH_VALUE, method: 'post', body: 'a=1' }).body).toEqual({
            kind: 'text',
            text: 'a=1',
        });
        expect(normalizeRequest({ url: URL_WITH_VALUE, method: 'post', body: { a: 1 } }).body).toEqual({
            kind: 'text',
            text: '{"a":1}',
        });
        const form = new FormData();
        form.append('name', 'w1');
        // The test environment's FormData is undici's, which keeps only its own runtime's File.
        form.append('file', new NodeFile(['x'], 'widget.bin') as unknown as Blob);
        expect(normalizeRequest({ url: URL_WITH_VALUE, method: 'post', body: form }).body).toEqual({
            kind: 'form',
            fields: [
                { name: 'name', value: 'w1' },
                { name: 'file', fileName: 'widget.bin' },
            ],
        });
    });
});

describe('redaction', () => {
    it('names the apiKey headers, query parameters and cookies of the security schemes', () => {
        expect(
            sensitiveNames({
                basicAuth: { type: 'http', scheme: 'basic' },
                headerKey: { type: 'apiKey', in: 'header', name: 'X-API-Key' },
                queryKey: { type: 'apiKey', in: 'query', name: 'api_key' },
                cookieKey: { type: 'apiKey', in: 'cookie', name: 'apimlAuthenticationToken' },
            })
        ).toEqual({ headers: ['x-api-key'], query: ['api_key'] });
        expect(sensitiveNames(undefined)).toEqual({ headers: [], query: [] });
    });

    it('replaces credentials with placeholders and keeps the authentication scheme', () => {
        const { request, redacted } = redactRequest(
            getRequest({
                url: `${URL_WITH_VALUE}?api_key=secret-1&page=2`,
                headers: [
                    ['Authorization', 'Basic VVNFUjp2YWxpZFBhc3N3b3Jk'],
                    ['Cookie', 'apimlAuthenticationToken=jwt'],
                    ['X-API-Key', 'secret-2'],
                    ['X-XSRF-TOKEN', 'token-1'],
                    ['accept', '*/*'],
                ],
            }),
            { headers: ['x-api-key'], query: ['api_key'] }
        );
        expect(redacted).toBe(true);
        expect(request.url).toBe(`${URL_WITH_VALUE}?api_key=<api-key>&page=2`);
        expect(request.headers).toEqual([
            ['Authorization', 'Basic <credentials>'],
            ['Cookie', '<cookie>'],
            ['X-API-Key', '<api-key>'],
            ['X-XSRF-TOKEN', '<xsrf-token>'],
            ['accept', '*/*'],
        ]);
        expect(JSON.stringify(request)).not.toMatch(/secret|jwt|VVNFUj|token-1/);
    });

    it('reports an untouched request as not redacted', () => {
        const { request, redacted } = redactRequest(getRequest(), { headers: [], query: [] });
        expect(redacted).toBe(false);
        expect(request).toEqual(getRequest());
    });
});

describe('staticExamples', () => {
    it('lists the configured examples of the operation path, with or without a query', () => {
        const snippets = [
            { endpoint: '/widgets', language: 'java', codeBlock: 'java code' },
            { endpoint: '/widgets?page=1', language: 'python', codeBlock: 'python code' },
            { endpoint: '/orders', language: 'java', codeBlock: 'other' },
            { endpoint: '/widgets', language: 'go' },
            'not a snippet',
        ];
        expect(staticExamples(snippets, '/widgets')).toEqual([
            { key: 'example-0', label: 'java · service example', code: 'java code' },
            { key: 'example-1', label: 'python · service example', code: 'python code' },
        ]);
        expect(staticExamples(undefined, '/widgets')).toEqual([]);
    });
});

describe('previewRequest', () => {
    function system(overrides: Record<string, unknown> = {}) {
        const buildRequest = jest.fn<Record<string, unknown>, [Record<string, unknown>]>(() => ({
            url: 'https://catalog.test/api/widgets/w1',
            method: 'GET',
            headers: { accept: '*/*' },
        }));
        const operation = fromJS({ operationId: 'getWidget', parameters: [] });
        return {
            buildRequest,
            props: {
                fn: { buildRequest },
                specSelectors: {
                    specJsonWithResolvedSubtrees: () => fromJS({ paths: { '/widgets/{id}': { get: {} } } }),
                    contentTypeValues: () =>
                        fromJS({ requestContentType: 'application/json', responseContentType: '*/*' }),
                    parameterValues: () => fromJS({ 'path.id': 'w1' }),
                    operationScheme: () => 'https',
                    isOAS3: () => true,
                    url: () => '',
                    securityDefinitions: () => fromJS({ basicAuth: { type: 'http', scheme: 'basic' } }),
                    security: () => fromJS([{ basicAuth: [] }]),
                    specResolvedSubtree: () => operation,
                },
                oas3Selectors: {
                    selectedServer: () => 'https://catalog.test/api',
                    serverVariables: () => fromJS({}),
                    requestContentType: () => 'application/json',
                    responseContentType: () => 'application/json',
                    requestBodyValue: () => '{"name":"w1"}',
                    requestBodyInclusionSetting: () => fromJS({}),
                },
                authSelectors: { authorized: () => fromJS({ basicAuth: { value: { username: 'u', password: 'p' } } }) },
                ...overrides,
            },
        };
    }

    it('builds the request from the values entered in Swagger UI, as Execute does', () => {
        const { props, buildRequest } = system();
        expect(previewRequest(props, '/widgets/{id}', 'get')).toEqual({
            request: {
                method: 'GET',
                url: 'https://catalog.test/api/widgets/w1',
                headers: [['accept', '*/*']],
                body: { kind: 'none' },
            },
            missing: [],
        });
        const options = (buildRequest.mock.calls[0] as unknown[])[0] as Record<string, unknown>;
        expect(options).toMatchObject({
            pathName: '/widgets/{id}',
            method: 'get',
            operationId: 'getWidget',
            parameters: { 'path.id': 'w1' },
            scheme: 'https',
            server: 'https://catalog.test/api',
            serverVariables: {},
            requestContentType: 'application/json',
            responseContentType: 'application/json',
            requestBody: '{"name":"w1"}',
            securities: {
                authorized: { basicAuth: { value: { username: 'u', password: 'p' } } },
                definitions: { basicAuth: { type: 'http', scheme: 'basic' } },
                specSecurity: [{ basicAuth: [] }],
            },
        });
        expect(options.contextUrl).toBe(window.location.href);
    });

    it('keeps the Swagger 2 content types and skips the OpenAPI 3 server and body', () => {
        const { props, buildRequest } = system();
        (props.specSelectors as Record<string, unknown>).isOAS3 = () => false;
        previewRequest(props, '/widgets/{id}', 'get');
        const options = (buildRequest.mock.calls[0] as unknown[])[0] as Record<string, unknown>;
        expect(options.requestContentType).toBe('application/json');
        expect(options.responseContentType).toBe('*/*');
        expect(options.server).toBeUndefined();
        expect(options.requestBody).toBeUndefined();
    });

    it('drops the form fields that are empty and not included explicitly', () => {
        const { props, buildRequest } = system();
        const oas3 = props.oas3Selectors as Record<string, unknown>;
        oas3.requestBodyValue = () => fromJS({ name: { value: 'w1' }, empty: { value: '' }, kept: { value: '' } });
        oas3.requestBodyInclusionSetting = () => fromJS({ kept: true });
        previewRequest(props, '/widgets/{id}', 'get');
        const options = (buildRequest.mock.calls[0] as unknown[])[0] as Record<string, unknown>;
        expect(options.requestBody).toEqual({ name: 'w1', kept: '' });
    });

    it('fills required parameters without a value with {name} placeholders and reports them', () => {
        const { props, buildRequest } = system();
        buildRequest.mockImplementation((options: Record<string, unknown>) => {
            const parameters = options.parameters as Record<string, string>;
            return {
                url: `https://catalog.test/api/widgets/${encodeURIComponent(parameters['path.id'])}?q=${encodeURIComponent(
                    parameters['query.q']
                )}`,
                method: 'GET',
                headers: { 'X-Tenant': parameters['header.X-Tenant'] },
            };
        });
        const selectors = props.specSelectors as Record<string, unknown>;
        selectors.specJsonWithResolvedSubtrees = () =>
            fromJS({
                paths: {
                    '/widgets/{id}': {
                        parameters: [{ name: 'id', in: 'path', required: true }],
                        get: {},
                    },
                },
            });
        selectors.specResolvedSubtree = () =>
            fromJS({
                operationId: 'getWidget',
                parameters: [
                    { name: 'q', in: 'query', required: true },
                    { name: 'X-Tenant', in: 'header', required: true },
                    { name: 'optional', in: 'query' },
                    { name: 'body', in: 'body', required: true },
                ],
            });
        selectors.parameterValues = () => fromJS({ 'path.id': '', 'query.optional': '' });

        expect(previewRequest(props, '/widgets/{id}', 'get')).toEqual({
            request: {
                method: 'GET',
                url: 'https://catalog.test/api/widgets/{id}?q={q}',
                headers: [['X-Tenant', '{X-Tenant}']],
                body: { kind: 'none' },
            },
            missing: ['id', 'q', 'X-Tenant'],
        });
    });

    it('returns null when Swagger UI cannot build the request', () => {
        const { props } = system({
            fn: {
                buildRequest: () => {
                    throw new Error('bad body');
                },
            },
        });
        expect(previewRequest(props, '/widgets/{id}', 'get')).toBeNull();
        expect(previewRequest({}, '/widgets/{id}', 'get')).toBeNull();
    });
});
