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
import { normaliseRefreshMessage, parseRefreshBody, refreshStaticApis } from './staticApi';

function response(body: string, status = 200, contentType = 'application/json', statusText = ''): Response {
    return {
        ok: status >= 200 && status < 300,
        status,
        statusText,
        headers: { get: (name: string) => (name.toLowerCase() === 'content-type' ? contentType : null) },
        text: () => Promise.resolve(body),
    } as unknown as Response;
}

function createClient(handler: () => Promise<Response>) {
    const fetchImpl = jest.fn(() => handler());
    const client = new ApiClient({
        baseUrl: () => 'http://gateway.test/apicatalog/api/v1',
        fetchImpl: fetchImpl as unknown as typeof fetch,
    });
    return { client, fetchImpl };
}

const SUCCESS_BODY = JSON.stringify({
    errors: [],
    instances: [{ instanceId: 'STATIC-localhost:staticclient:10012' }],
    additionalServiceMetadata: {},
    registeredServices: ['STATIC-localhost:staticclient:10012', 'STATIC-localhost:mockzosmf:10013'],
});

describe('static API refresh contract', () => {
    it('sends one body-less POST and reports the confirmed registered services', async () => {
        const { client, fetchImpl } = createClient(() => Promise.resolve(response(SUCCESS_BODY)));

        const result = await refreshStaticApis(client);

        expect(result).toEqual({
            kind: 'success',
            status: 200,
            registeredServices: ['STATIC-localhost:staticclient:10012', 'STATIC-localhost:mockzosmf:10013'],
            messages: [],
            warnings: [],
        });
        const [url, init] = fetchImpl.mock.calls[0] as unknown as [string, RequestInit];
        expect(url).toEqual('http://gateway.test/apicatalog/api/v1/static-api/refresh');
        expect(init.method).toEqual('POST');
        expect(init.body).toBeUndefined();
        expect(init.credentials).toEqual('include');
        expect(fetchImpl).toHaveBeenCalledTimes(1);
    });

    it('reads the server errors from the serialized Message shape of the registration result', async () => {
        const body = JSON.stringify({
            errors: [
                {
                    convertedText: 'Gateway route conflict in staticclient',
                    messageTemplate: {
                        key: 'org.zowe.apiml.discovery.staticDefinitions.badGatewayRoute',
                        number: 'ZWESR012',
                        type: 'ERROR',
                        text: 'Gateway route conflict in %s',
                    },
                },
            ],
            instances: [],
            additionalServiceMetadata: {},
            registeredServices: ['staticclient'],
        });
        const { client } = createClient(() => Promise.resolve(response(body)));

        const result = await refreshStaticApis(client);

        expect(result.kind).toEqual('reported-errors');
        if (result.kind === 'reported-errors') {
            expect(result.registeredServices).toEqual(['staticclient']);
            expect(result.errors).toHaveLength(1);
            expect(result.errors[0].messageNumber).toEqual('ZWESR012E');
            expect(result.errors[0].messageContent).toEqual('Gateway route conflict in staticclient');
            expect(result.errors[0].messageType).toEqual('ERROR');
            expect(result.errors[0].messageKey).toEqual('org.zowe.apiml.discovery.staticDefinitions.badGatewayRoute');
        }
    });

    it('keeps informational messages and warnings of a confirmed refresh', async () => {
        const body = JSON.stringify({
            errors: [],
            messages: [
                { messageNumber: 'ZWEAM600I', messageContent: 'Static definitions reloaded', messageType: 'INFO' },
            ],
            warnings: [
                { messageNumber: 'ZWEAM601W', messageContent: 'Skipped an empty route', messageType: 'WARNING' },
            ],
            instances: [],
            registeredServices: [],
        });
        const { client } = createClient(() => Promise.resolve(response(body)));

        const result = await refreshStaticApis(client);

        expect(result.kind).toEqual('success');
        if (result.kind === 'success') {
            expect(result.messages).toEqual([
                { messageNumber: 'ZWEAM600I', messageContent: 'Static definitions reloaded', messageType: 'INFO' },
            ]);
            expect(result.warnings).toEqual([
                { messageNumber: 'ZWEAM601W', messageContent: 'Skipped an empty route', messageType: 'WARNING' },
            ]);
        }
    });

    it('treats an ERROR-typed message as a reported failure even when the errors array is empty', async () => {
        const body = JSON.stringify({
            errors: [],
            messages: [{ messageNumber: 'ZWEAC706E', messageContent: 'Service not located', messageType: 'ERROR' }],
            registeredServices: [],
        });
        const { client } = createClient(() => Promise.resolve(response(body)));

        const result = await refreshStaticApis(client);

        expect(result.kind).toEqual('reported-errors');
        if (result.kind === 'reported-errors') {
            expect(result.errors[0].messageNumber).toEqual('ZWEAC706E');
            expect(result.errors[0].messageContent).toEqual('Service not located');
        }
    });

    it('reports a permission refusal separately from an operation failure', async () => {
        const body = JSON.stringify({
            messages: [{ messageNumber: 'ZWEAS102E', messageContent: 'The request was refused', messageType: 'ERROR' }],
        });
        const { client } = createClient(() => Promise.resolve(response(body, 403, 'application/json', 'Forbidden')));

        const result = await refreshStaticApis(client);

        expect(result.kind).toEqual('permission');
        if (result.kind === 'permission') {
            expect(result.status).toEqual(403);
            expect(result.errors[0].messageNumber).toEqual('ZWEAS102E');
        }
    });

    it('reports an expired session as unauthenticated', async () => {
        const { client } = createClient(() =>
            Promise.resolve(response(JSON.stringify({ messages: [] }), 401, 'application/json'))
        );

        const result = await refreshStaticApis(client);

        expect(result).toEqual({ kind: 'unauthenticated', status: 401, errors: [] });
    });

    it('reports an operation failure with the APIML message number and content', async () => {
        const body = JSON.stringify({
            messages: [
                {
                    messageNumber: 'ZWEAC706E',
                    messageContent: 'Service not located, discovery',
                    messageComponent: 'apiml-catalog',
                    messageInstanceId: 'catalog-1',
                },
            ],
        });
        const { client } = createClient(() =>
            Promise.resolve(response(body, 503, 'application/json', 'Service Unavailable'))
        );

        const result = await refreshStaticApis(client);

        expect(result.kind).toEqual('failed');
        if (result.kind === 'failed') {
            expect(result.status).toEqual(503);
            expect(result.summary).toEqual('ZWEAC706E: Service not located, discovery');
            expect(result.errors[0].messageComponent).toEqual('apiml-catalog');
            expect(result.errors[0].messageInstanceId).toEqual('catalog-1');
        }
    });

    it('keeps a non-JSON failure body as the failure summary instead of throwing', async () => {
        const { client } = createClient(() =>
            Promise.resolve(response('<html><body>Gateway down</body></html>', 502, 'text/html', 'Bad Gateway'))
        );

        const result = await refreshStaticApis(client);

        expect(result.kind).toEqual('failed');
        if (result.kind === 'failed') {
            expect(result.status).toEqual(502);
            expect(result.summary).toContain('502');
            expect(result.summary).toContain('Gateway down');
            expect(result.errors).toEqual([]);
        }
    });

    it('does not confirm a 2xx answer whose body is not JSON', async () => {
        const { client } = createClient(() => Promise.resolve(response('<html>proxy page</html>', 200, 'text/html')));

        const result = await refreshStaticApis(client);

        expect(result.kind).toEqual('failed');
        if (result.kind === 'failed') {
            expect(result.status).toEqual(200);
            expect(result.summary).toContain('not a JSON result');
        }
    });

    it('does not confirm an answer without a result body', async () => {
        const { client } = createClient(() => Promise.resolve(response('', 204, 'application/json')));

        const result = await refreshStaticApis(client);

        expect(result.kind).toEqual('failed');
        if (result.kind === 'failed') {
            expect(result.status).toEqual(204);
            expect(result.summary).toContain('without a result');
        }
    });

    it('reports an unreachable gateway without an HTTP answer', async () => {
        const { client } = createClient(() => Promise.reject(new Error('Failed to fetch')));

        const result = await refreshStaticApis(client);

        expect(result).toEqual({
            kind: 'unreachable',
            summary: 'The request could not be sent. Check your network connection or VPN.',
        });
    });

    it('reads APIML messages and plain string errors from legacy error bodies', () => {
        expect(normaliseRefreshMessage('raw failure text')).toEqual({ messageContent: 'raw failure text' });
        expect(normaliseRefreshMessage({ nothing: 'useful' })).toBeNull();
        expect(parseRefreshBody('not an object')).toEqual({
            errors: [],
            messages: [],
            warnings: [],
            registeredServices: [],
        });
        expect(parseRefreshBody({ errors: ['first', 7, null], registeredServices: ['a', '', 2] })).toEqual({
            errors: [{ messageContent: 'first' }],
            messages: [],
            warnings: [],
            registeredServices: ['a'],
        });
    });
});
