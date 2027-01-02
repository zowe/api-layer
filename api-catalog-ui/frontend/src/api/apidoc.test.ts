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
import { apiDiffPath, apiDocPath, fetchApiDiff, fetchApiDocument } from './apidoc';

function jsonResponse(body: unknown, status = 200): Response {
    return {
        ok: status >= 200 && status < 300,
        status,
        statusText: '',
        headers: { get: () => 'application/json' },
        text: () => Promise.resolve(body === undefined ? '' : JSON.stringify(body)),
    } as unknown as Response;
}

function htmlResponse(body: string, status = 200): Response {
    return {
        ok: status >= 200 && status < 300,
        status,
        statusText: '',
        headers: { get: () => 'text/html' },
        text: () => Promise.resolve(body),
    } as unknown as Response;
}

function noContentResponse(): Response {
    return { ok: true, status: 204, statusText: '', headers: { get: () => null } } as unknown as Response;
}

function clientFor(response: Response): { client: ApiClient; fetchMock: jest.Mock } {
    const fetchMock = jest.fn(() => Promise.resolve(response));
    const client = new ApiClient({
        fetchImpl: fetchMock as unknown as typeof fetch,
        baseUrl: () => 'https://gw/apicatalog/api/v1',
    });
    return { client, fetchMock };
}

describe('API document and comparison contracts', () => {
    it('addresses the default document without a key and encodes the selected key once', () => {
        expect(apiDocPath('gateway')).toEqual('/apidoc/gateway');
        expect(apiDocPath('gateway', null)).toEqual('/apidoc/gateway');
        expect(apiDocPath('my service', 'zowe.apiml.rest v2.0.0')).toEqual(
            '/apidoc/my%20service/zowe.apiml.rest%20v2.0.0'
        );
        expect(apiDocPath('svc', 'api/with/slash')).toEqual('/apidoc/svc/api%2Fwith%2Fslash');
        expect(apiDocPath('svc', '100%')).toEqual('/apidoc/svc/100%25');
    });

    it('builds the ordered comparison path from two encoded keys', () => {
        expect(apiDiffPath('discoverableclient', 'api.rest v1.0.0', 'api.rest v2.0.0')).toEqual(
            '/apidoc/discoverableclient/api.rest%20v1.0.0/api.rest%20v2.0.0'
        );
    });

    it('fetches and returns the default API document JSON object', async () => {
        const { client, fetchMock } = clientFor(jsonResponse({ openapi: '3.0.0', info: { title: 'Default' } }));

        const doc = await fetchApiDocument('gateway', null, client);

        expect(doc).toMatchObject({ openapi: '3.0.0' });
        expect(String(fetchMock.mock.calls[0][0])).toEqual('https://gw/apicatalog/api/v1/apidoc/gateway');
    });

    it('fetches a selected API key through its encoded document path', async () => {
        const { client, fetchMock } = clientFor(jsonResponse({ openapi: '3.0.0', info: { title: 'Rest v2' } }));

        await fetchApiDocument('discoverableclient', 'zowe.apiml.rest v2.0.0', client);

        expect(String(fetchMock.mock.calls[0][0])).toEqual(
            'https://gw/apicatalog/api/v1/apidoc/discoverableclient/zowe.apiml.rest%20v2.0.0'
        );
    });

    it('reports an empty or non-object document as an error instead of rendering nothing', async () => {
        const empty = clientFor(noContentResponse());
        await expect(fetchApiDocument('gateway', null, empty.client)).rejects.toBeInstanceOf(ApiError);

        const blank = clientFor(jsonResponse(undefined));
        await expect(fetchApiDocument('gateway', null, blank.client)).rejects.toMatchObject({ status: 404 });

        const notObject = clientFor(jsonResponse(['openapi']));
        await expect(fetchApiDocument('gateway', null, notObject.client)).rejects.toMatchObject({
            status: 200,
            message: 'The API document is not a JSON object',
        });
    });

    it('fetches the comparison HTML and rejects an empty comparison', async () => {
        const { client, fetchMock } = clientFor(htmlResponse('<html><h1>Api Change Log</h1></html>'));

        const html = await fetchApiDiff('discoverableclient', 'api v1', 'api v2', client);

        expect(html).toContain('Api Change Log');
        expect(String(fetchMock.mock.calls[0][0])).toEqual(
            'https://gw/apicatalog/api/v1/apidoc/discoverableclient/api%20v1/api%20v2'
        );

        const empty = clientFor(noContentResponse());
        try {
            await fetchApiDiff('discoverableclient', 'api v1', 'api v2', empty.client);
            throw new Error('expected the empty comparison to fail');
        } catch (error) {
            expect(isApiError(error)).toBe(true);
            expect((error as ApiError).status).toBe(204);
        }
    });
});
