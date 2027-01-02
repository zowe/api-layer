/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { AUTHORIZATION_BODY, onboardingApi } from './api';

function response(status: number, body = ''): Response {
    return {
        status,
        ok: status >= 200 && status < 300,
        text: () => Promise.resolve(body),
    } as unknown as Response;
}

function installFetch(handler: (url: string, init?: RequestInit) => Promise<Response>) {
    const fetchMock = jest.fn((url: unknown, init?: RequestInit) => handler(String(url), init));
    global.fetch = fetchMock as unknown as typeof fetch;
    return fetchMock;
}

describe('onboarding API', () => {
    afterEach(() => {
        jest.restoreAllMocks();
    });

    it('checks the ZOWE APIML.SERVICES READ permission with a POST and treats only 204 as granted', async () => {
        const fetchMock = installFetch(() => Promise.resolve(response(204)));
        const granted = await onboardingApi.checkAuthorization();
        expect(granted).toEqual({ granted: true });
        expect(String(fetchMock.mock.calls[0][0])).toContain('/gateway/auth/check');
        const init = fetchMock.mock.calls[0][1] as RequestInit;
        expect(init.method).toBe('POST');
        expect(init.credentials).toBe('include');
        expect(JSON.parse(String(init.body))).toEqual(AUTHORIZATION_BODY);
        expect(init.headers).toMatchObject({ 'Content-Type': 'application/json' });

        installFetch(() => Promise.resolve(response(200, '<html>A sign-in page, not an authorization answer</html>')));
        const otherSuccess = await onboardingApi.checkAuthorization();
        expect(otherSuccess.granted).toBe(false);
        expect(otherSuccess.reason).toContain('200');

        installFetch(() => Promise.resolve(response(403)));
        const denied = await onboardingApi.checkAuthorization();
        expect(denied.granted).toBe(false);
        expect(denied.reason).toContain('403');

        installFetch(() => Promise.reject(new Error('offline')));
        const failed = await onboardingApi.checkAuthorization();
        expect(failed.granted).toBe(false);
        expect(failed.reason).toContain('could not be completed');
    });

    it('posts the raw YAML with the Service-Id header to generate and reports 201, 409 and errors', async () => {
        const yaml = 'services:\n  - serviceId: sampleservice\n';
        let fetchMock = installFetch(() =>
            Promise.resolve(response(201, 'The static definition file has been created'))
        );
        const created = await onboardingApi.generateStaticDefinition(yaml, 'sampleservice');
        expect(created.status).toBe('created');
        expect(created.statusCode).toBe(201);
        const url = String(fetchMock.mock.calls[0][0]);
        expect(url).toContain('/static-api/generate');
        const init = fetchMock.mock.calls[0][1] as RequestInit;
        expect(init.method).toBe('POST');
        expect(init.body).toBe(yaml);
        expect(init.headers).toMatchObject({ 'Service-Id': 'sampleservice' });
        expect(init.credentials).toBe('include');

        fetchMock = installFetch(() => Promise.resolve(response(409, 'already exists')));
        const conflict = await onboardingApi.generateStaticDefinition(yaml, 'sampleservice');
        expect(conflict.status).toBe('conflict');
        expect(conflict.statusCode).toBe(409);

        fetchMock = installFetch(() => Promise.resolve(response(500, '  ZWEAC999E: Disk is full  ')));
        const failed = await onboardingApi.generateStaticDefinition(yaml, 'sampleservice');
        expect(failed).toEqual({ status: 'error', statusCode: 500, message: 'ZWEAC999E: Disk is full' });

        fetchMock = installFetch(() => Promise.reject(new Error('offline')));
        const offline = await onboardingApi.generateStaticDefinition(yaml, 'sampleservice');
        expect(offline).toEqual({ status: 'error', statusCode: 0, message: 'The request could not be sent.' });
    });

    it('posts the reviewed YAML and service ID to override', async () => {
        const yaml = 'services:\n  - serviceId: sampleservice\n';
        const fetchMock = installFetch(() => Promise.resolve(response(201)));
        const result = await onboardingApi.overrideStaticDefinition(yaml, 'sampleservice');
        expect(result.status).toBe('created');
        expect(String(fetchMock.mock.calls[0][0])).toContain('/static-api/override');
        const init = fetchMock.mock.calls[0][1] as RequestInit;
        expect(init.method).toBe('POST');
        expect(init.body).toBe(yaml);
        expect(init.headers).toMatchObject({ 'Service-Id': 'sampleservice' });
    });
});
