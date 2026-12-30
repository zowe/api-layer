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
import { ApiError } from './errors';
import { OVERVIEW_PATH, fetchOverview, normalizeOverview } from './overview';

function response(body: string, status = 200, contentType = 'application/json'): Response {
    return {
        ok: status >= 200 && status < 300,
        status,
        statusText: '',
        headers: { get: (name: string) => (name.toLowerCase() === 'content-type' ? contentType : null) },
        text: () => Promise.resolve(body),
        json: () => Promise.resolve(JSON.parse(body)),
    } as unknown as Response;
}

function clientFor(fetchMock: jest.Mock): ApiClient {
    return new ApiClient({
        baseUrl: () => 'https://gateway.example/apicatalog/api/v1',
        fetchImpl: fetchMock as unknown as typeof fetch,
    });
}

describe('public catalog overview api', () => {
    it('requests /overview relative to the catalog API base', async () => {
        const payload = {
            authenticationReady: true,
            instanceCount: 2,
            apiMl: { version: '3.5.2', build: '427' },
            zowe: null,
        };
        const fetchMock = jest.fn().mockResolvedValue(response(JSON.stringify(payload)));

        const overview = await fetchOverview(clientFor(fetchMock));

        expect(fetchMock).toHaveBeenCalledTimes(1);
        expect(fetchMock.mock.calls[0][0]).toEqual(`https://gateway.example/apicatalog/api/v1${OVERVIEW_PATH}`);
        expect(fetchMock.mock.calls[0][1]).toMatchObject({ method: 'GET', credentials: 'include' });
        expect(overview).toEqual(payload);
    });

    it('keeps a zero instance count as a reading and turns missing readings into null', () => {
        expect(
            normalizeOverview({
                authenticationReady: false,
                instanceCount: 0,
                apiMl: { version: '3.5.2', build: null },
                zowe: { version: null, build: null },
            })
        ).toEqual({
            authenticationReady: false,
            instanceCount: 0,
            apiMl: { version: '3.5.2', build: null },
            zowe: null,
        });
    });

    it('treats wrongly typed readings as unknown instead of guessing', () => {
        expect(
            normalizeOverview({
                authenticationReady: 'yes',
                instanceCount: 'many',
                apiMl: 'unknown',
                zowe: { version: 3, build: '   ' },
                extra: 'field',
            })
        ).toEqual({ authenticationReady: null, instanceCount: null, apiMl: null, zowe: null });
    });

    it('rejects a response body that is not a JSON object', async () => {
        const fetchMock = jest.fn().mockResolvedValue(response('[]'));

        await expect(fetchOverview(clientFor(fetchMock))).rejects.toBeInstanceOf(ApiError);
    });

    it('rejects with the server message when the overview request fails', async () => {
        const body = JSON.stringify({
            messages: [{ messageNumber: 'ZWEAU000E', messageType: 'ERROR', messageContent: 'Unavailable' }],
        });
        const fetchMock = jest.fn().mockResolvedValue(response(body, 503));

        await expect(fetchOverview(clientFor(fetchMock))).rejects.toMatchObject({
            status: 503,
            messageNumber: 'ZWEAU000E',
        });
    });
});
