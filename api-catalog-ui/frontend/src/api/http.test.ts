/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { ApiClient } from './http';
import { ApiError, isApiError } from './errors';

interface FakeResponseInit {
    status?: number;
    statusText?: string;
    contentType?: string;
    json?: () => Promise<unknown>;
    text?: () => Promise<string>;
}

function fakeResponse(body: string | null, init: FakeResponseInit = {}): Response {
    const status = init.status ?? 200;
    const contentType = init.contentType ?? 'application/json';
    const text = init.text ?? (() => Promise.resolve(body ?? ''));
    const fake = {
        ok: status >= 200 && status < 300,
        status,
        statusText: init.statusText ?? '',
        headers: { get: (name: string) => (name.toLowerCase() === 'content-type' ? contentType : null) },
        text,
        json: init.json ?? (() => Promise.resolve(JSON.parse(body ?? 'null'))),
    };
    return fake as unknown as Response;
}

type FetchMock = jest.Mock<Promise<Response>, [string, RequestInit]>;

function createFetchMock(...responses: Response[]): FetchMock {
    const mock = jest.fn<Promise<Response>, [string, RequestInit]>();
    responses.forEach((response) => mock.mockResolvedValueOnce(response));
    return mock;
}

function createClient(fetchMock: FetchMock, baseUrl = 'https://gateway.example/apicatalog/api/v1'): ApiClient {
    return new ApiClient({ baseUrl: () => baseUrl, fetchImpl: fetchMock as unknown as typeof fetch });
}

function lastCall(fetchMock: FetchMock): { url: string; init: RequestInit } {
    const [url, init] = fetchMock.mock.calls[fetchMock.mock.calls.length - 1];
    return { url, init };
}

function headersOf(init: RequestInit): Record<string, string> {
    return init.headers as Record<string, string>;
}

describe('ApiClient', () => {
    afterEach(() => {
        window.history.pushState({}, '', '/');
    });

    it('resolves the API base from the Catalog URL configuration for the default client', async () => {
        window.history.pushState({}, '', '/apicatalog/ui/v1/');
        const fetchMock = createFetchMock(fakeResponse('[]'));
        const client = new ApiClient({ fetchImpl: fetchMock as unknown as typeof fetch });

        const result = await client.getJson<unknown[]>('/containers');

        expect(lastCall(fetchMock).url).toEqual('http://localhost/apicatalog/api/v1/containers');
        expect(result).toEqual({ kind: 'data', status: 200, data: [] });
    });

    it('joins the configured base and path without a double slash', async () => {
        const fetchMock = createFetchMock(fakeResponse('{}'));
        const client = createClient(fetchMock, 'https://gateway.example/apicatalog/api/v1/');

        await client.getJson('/containers');

        expect(lastCall(fetchMock).url).toEqual('https://gateway.example/apicatalog/api/v1/containers');
    });

    it('lets one request override the resolved base', async () => {
        const fetchMock = createFetchMock(fakeResponse('{}'));
        const client = createClient(fetchMock);

        await client.getJson('/containers', { baseUrl: 'https://other.example/api' });

        expect(lastCall(fetchMock).url).toEqual('https://other.example/api/containers');
    });

    it('sends the session cookie and the Catalog request headers by default', async () => {
        const fetchMock = createFetchMock(fakeResponse('{}'));
        const client = createClient(fetchMock);

        await client.getJson('/containers');

        const { init } = lastCall(fetchMock);
        expect(init.method).toEqual('GET');
        expect(init.credentials).toEqual('include');
        expect(headersOf(init)).toEqual({
            Accept: 'application/json',
            'X-Requested-With': 'XMLHttpRequest',
        });
    });

    it('serializes a JSON body with the JSON content type', async () => {
        const fetchMock = createFetchMock(fakeResponse('{"ok":true}'));
        const client = createClient(fetchMock);

        const result = await client.postJson<{ ok: boolean }>('/auth/login', { json: { username: 'user' } });

        const { init } = lastCall(fetchMock);
        expect(init.method).toEqual('POST');
        expect(init.body).toEqual('{"username":"user"}');
        expect(headersOf(init)['Content-Type']).toEqual('application/json');
        expect(result).toEqual({ kind: 'data', status: 200, data: { ok: true } });
    });

    it('sends a raw text body with caller headers for static onboarding', async () => {
        const fetchMock = createFetchMock(fakeResponse('{"messages":[]}', { status: 201 }));
        const client = createClient(fetchMock);

        const result = await client.postRaw('/static-api/generate', {
            body: 'serviceId: my-service',
            contentType: 'application/yaml',
            headers: { 'Service-Id': 'my-service' },
        });

        const { init } = lastCall(fetchMock);
        expect(init.body).toEqual('serviceId: my-service');
        expect(headersOf(init)['Content-Type']).toEqual('application/yaml');
        expect(headersOf(init)['Service-Id']).toEqual('my-service');
        expect(result.status).toEqual(201);
    });

    it('decodes JSON responses per contract', async () => {
        const payload = { containers: [{ id: 'c1', services: [] }] };
        const fetchMock = createFetchMock(fakeResponse(JSON.stringify(payload)));
        const client = createClient(fetchMock);

        const result = await client.getJson<typeof payload>('/containers');

        expect(result).toEqual({ kind: 'data', status: 200, data: payload });
    });

    it('decodes HTML and text responses without JSON parsing', async () => {
        const html = '<html><body>diff</body></html>';
        const plain = 'not json at all';
        const fetchMock = createFetchMock(
            fakeResponse(html, { contentType: 'text/html' }),
            fakeResponse(plain, { contentType: 'text/plain' })
        );
        const client = createClient(fetchMock);

        const htmlResult = await client.getHtml('/apidoc/service/api1/api2');
        const textResult = await client.getText('/static-api/file');

        expect(htmlResult).toEqual({ kind: 'data', status: 200, data: html });
        expect(textResult).toEqual({ kind: 'data', status: 200, data: plain });
        expect(headersOf(fetchMock.mock.calls[0][1]).Accept).toEqual('text/html');
        expect(headersOf(fetchMock.mock.calls[1][1]).Accept).toEqual('text/plain');
    });

    it('returns null data for an empty JSON body with status 200', async () => {
        const fetchMock = createFetchMock(fakeResponse(''));
        const client = createClient(fetchMock);

        const result = await client.getJson<{ id: string }>('/gateway/auth/check');

        expect(result).toEqual({ kind: 'data', status: 200, data: null });
    });

    it('reports 204 explicitly and never reads the body', async () => {
        const text = jest.fn(() => Promise.reject(new Error('body must not be read on 204')));
        const fetchMock = createFetchMock(fakeResponse(null, { status: 204, text }));
        const client = createClient(fetchMock);

        const result = await client.postJson<never>('/gateway/auth/check', { json: {} });

        expect(result).toEqual({ kind: 'no-content', status: 204 });
        expect(text).not.toHaveBeenCalled();
    });

    it('rejects an unparsable non-empty JSON body as an ApiError carrying the response status', async () => {
        const body = '{not json';
        const fetchMock = createFetchMock(fakeResponse(body, { status: 201, contentType: 'application/json' }));
        const client = createClient(fetchMock);

        await expect(
            client.postRaw('/static-api/generate', { body: 'serviceId: s', contentType: 'application/yaml' })
        ).rejects.toMatchObject({
            name: 'ApiError',
            status: 201,
            message: 'Invalid JSON response body',
            bodyText: body,
        });
    });

    it('preserves the APIML message number, content and string message type from the server wire format', async () => {
        // Exact shape the server sends (`MessageType` has no @JsonValue, so Jackson writes the enum
        // name); identical to mocked-backend/assets/services/password-expired.json.
        const body = JSON.stringify({
            messages: [
                {
                    messageType: 'ERROR',
                    messageNumber: 'ZWEAT412E',
                    messageContent: 'The password for the specified identity has expired',
                    messageKey: 'org.zowe.apiml.security.platform.errno.EMVSEXPIRE',
                },
            ],
        });
        const fetchMock = createFetchMock(fakeResponse(body, { status: 401, statusText: 'Unauthorized' }));
        const client = createClient(fetchMock);

        const error = await client.getJson('/containers').catch((caught: unknown) => caught);

        expect(isApiError(error)).toBe(true);
        const apiError = error as ApiError;
        expect(apiError.status).toEqual(401);
        expect(apiError.messageNumber).toEqual('ZWEAT412E');
        expect(apiError.messageType).toEqual('ERROR');
        expect(apiError.messageContent).toEqual('The password for the specified identity has expired');
        expect(apiError.messages).toHaveLength(1);
        expect(apiError.messages[0].messageContent).toEqual('The password for the specified identity has expired');
        expect(apiError.messages[0].messageKey).toEqual('org.zowe.apiml.security.platform.errno.EMVSEXPIRE');
        // Gate read by Login.jsx:84 and ErrorDialog.jsx:28.
        expect(apiError.messageNumber && apiError.messageType && apiError.messageContent).toBeTruthy();
        // The summary names the code and content; the raw JSON body must not be echoed as the message.
        expect(apiError.message).toEqual('401 ZWEAT412E: The password for the specified identity has expired');
        // Shape read by the existing error renderer (ErrorFormatter.extractAjaxError) and the login form.
        expect(apiError.response.messages[0].messageNumber).toEqual('ZWEAT412E');
        expect(apiError.response.messages[0].messageContent).toEqual(
            'The password for the specified identity has expired'
        );
    });

    it('keeps accepting the legacy object message type of client-side messages verbatim', async () => {
        const body = JSON.stringify({
            messages: [
                {
                    messageKey: 'org.zowe.apiml.gateway.login.tokenExpired',
                    messageNumber: 'ZWEAT412E',
                    // Client-side constant shape (constants/error-constants.jsx), never sent by the server.
                    messageType: { levelInt: 40, levelStr: 'ERROR', levelChar: 'E' },
                    messageContent: 'The password for the specified identity has expired',
                },
            ],
        });
        const fetchMock = createFetchMock(fakeResponse(body, { status: 401, statusText: 'Unauthorized' }));
        const client = createClient(fetchMock);

        const error = await client.getJson('/containers').catch((caught: unknown) => caught);

        expect(isApiError(error)).toBe(true);
        const apiError = error as ApiError;
        expect(apiError.status).toEqual(401);
        expect(apiError.messageNumber).toEqual('ZWEAT412E');
        expect(apiError.messageType).toEqual({ levelInt: 40, levelStr: 'ERROR', levelChar: 'E' });
        expect(apiError.messageContent).toEqual('The password for the specified identity has expired');
        expect(apiError.message).toEqual('401 ZWEAT412E: The password for the specified identity has expired');
    });

    it('rejects a message whose messageType is neither a string nor an object', async () => {
        const body = JSON.stringify({
            messages: [{ messageNumber: 'ZWEAT412E', messageContent: 'expired', messageType: 42 }],
        });
        const fetchMock = createFetchMock(fakeResponse(body, { status: 401 }));
        const client = createClient(fetchMock);

        const error = (await client.getJson('/containers').catch((caught: unknown) => caught)) as ApiError;

        expect(error.status).toEqual(401);
        expect(error.messages).toEqual([]);
        expect(error.messageNumber).toBeUndefined();
    });

    it('keeps plain-text error bodies as the fallback message', async () => {
        const body = '<html><body>Bad gateway</body></html>';
        const fetchMock = createFetchMock(fakeResponse(body, { status: 502, contentType: 'text/html' }));
        const client = createClient(fetchMock);

        const error = (await client.getJson('/containers').catch((caught: unknown) => caught)) as ApiError;

        expect(error.status).toEqual(502);
        expect(error.messages).toEqual([]);
        expect(error.messageNumber).toBeUndefined();
        expect(error.messageContent).toBeUndefined();
        expect(error.response.message).toEqual(body);
        expect(error.message).toEqual(`502 ${body}`);
    });

    it('reads a JSON error body that only carries a message field', async () => {
        const body = JSON.stringify({ message: 'Gateway error', status: 'BADSERVICE' });
        const fetchMock = createFetchMock(fakeResponse(body, { status: 502 }));
        const client = createClient(fetchMock);

        const error = (await client.getJson('/containers').catch((caught: unknown) => caught)) as ApiError;

        expect(error.messages).toEqual([]);
        expect(error.response.message).toEqual('Gateway error');
        expect(error.message).toEqual('502 Gateway error');
    });

    it('falls back to the HTTP status when the error body is empty', async () => {
        const fetchMock = createFetchMock(fakeResponse('', { status: 503, statusText: 'Service Unavailable' }));
        const client = createClient(fetchMock);

        const error = (await client.getJson('/containers').catch((caught: unknown) => caught)) as ApiError;

        expect(error.status).toEqual(503);
        expect(error.response.message).toBeUndefined();
        expect(error.message).toEqual('503 Service Unavailable');
    });

    it('falls back to the generic status message when the status text is blank', async () => {
        const fetchMock = createFetchMock(fakeResponse('', { status: 503, statusText: '' }));
        const client = createClient(fetchMock);

        const error = (await client.getJson('/containers').catch((caught: unknown) => caught)) as ApiError;

        expect(error.status).toEqual(503);
        expect(error.response.message).toBeUndefined();
        expect(error.message).toEqual('503 Request failed with status 503');
    });

    it('treats a blank JSON message field as absent instead of using it', async () => {
        const fetchMock = createFetchMock(
            fakeResponse(JSON.stringify({ message: '   ' }), { status: 503, statusText: '' })
        );
        const client = createClient(fetchMock);

        const error = (await client.getJson('/containers').catch((caught: unknown) => caught)) as ApiError;

        expect(error.status).toEqual(503);
        expect(error.response.message).toBeUndefined();
        expect(error.message).toEqual('503 Request failed with status 503');
    });

    it('sends a body-less POST with credentials and parses the JSON answer', async () => {
        const fetchMock = createFetchMock(fakeResponse(JSON.stringify({ registeredServices: [] })));
        const client = createClient(fetchMock);

        const result = await client.postEmpty<{ registeredServices: string[] }>('/static-api/refresh');

        expect(result).toEqual({ kind: 'data', status: 200, data: { registeredServices: [] } });
        const [url, init] = fetchMock.mock.calls[0];
        expect(url).toEqual('https://gateway.example/apicatalog/api/v1/static-api/refresh');
        expect(init.method).toEqual('POST');
        expect(init.body).toBeUndefined();
        expect(init.credentials).toEqual('include');
        expect((init.headers as Record<string, string>)['Content-Type']).toBeUndefined();
    });

    it('ignores JSON error bodies whose messages do not follow the APIML contract', async () => {
        const body = JSON.stringify({ messages: [{ messageNumber: 123 }] });
        const fetchMock = createFetchMock(fakeResponse(body, { status: 409 }));
        const client = createClient(fetchMock);

        const error = (await client.getJson('/containers').catch((caught: unknown) => caught)) as ApiError;

        expect(error.status).toEqual(409);
        expect(error.messages).toEqual([]);
        expect(error.response.message).toEqual(body);
    });

    it('wraps a network failure as an ApiError with status 0 and the original cause', async () => {
        const cause = new TypeError('Failed to fetch');
        const fetchMock = jest.fn<Promise<Response>, [string, RequestInit]>();
        fetchMock.mockRejectedValueOnce(cause);
        const client = createClient(fetchMock);

        const error = (await client.getJson('/containers').catch((caught: unknown) => caught)) as ApiError;

        expect(isApiError(error)).toBe(true);
        expect(error.status).toEqual(0);
        expect(error.message).toEqual('Network request failed');
        expect(error.cause).toBe(cause);
    });

    it('rejects with AbortError without calling fetch when the signal is already aborted', async () => {
        const fetchMock = createFetchMock();
        const client = createClient(fetchMock);
        const controller = new AbortController();
        controller.abort();

        await expect(client.getJson('/containers', { signal: controller.signal })).rejects.toMatchObject({
            name: 'AbortError',
        });
        expect(fetchMock).not.toHaveBeenCalled();
    });

    it('propagates the AbortError of an aborted request unchanged', async () => {
        const abortError = new Error('The user aborted a request.');
        abortError.name = 'AbortError';
        const fetchMock = jest.fn<Promise<Response>, [string, RequestInit]>();
        fetchMock.mockRejectedValueOnce(abortError);
        const client = createClient(fetchMock);
        const controller = new AbortController();

        await expect(client.getJson('/containers', { signal: controller.signal })).rejects.toBe(abortError);
        expect(lastCall(fetchMock).init.signal).toBe(controller.signal);
    });
});
