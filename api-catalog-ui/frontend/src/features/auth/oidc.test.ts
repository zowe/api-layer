/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { fetchOidcProviders, gatewayAuthorizationUrl } from './oidc';

function jsonResponse(body: unknown, status = 200): Response {
    return {
        ok: status >= 200 && status < 300,
        status,
        json: () => Promise.resolve(body),
    } as unknown as Response;
}

describe('OIDC provider discovery', () => {
    it('returns no providers when the catalog answers 204', async () => {
        const fetchMock = jest.fn().mockResolvedValue({ ok: true, status: 204 } as Response);

        await expect(
            fetchOidcProviders(fetchMock as unknown as typeof fetch, 'https://gw/apicatalog/api/v1')
        ).resolves.toEqual([]);
        expect(fetchMock).toHaveBeenCalledWith(
            'https://gw/apicatalog/api/v1/oidc/provider',
            expect.objectContaining({ method: 'GET', credentials: 'include' })
        );
    });

    it('returns the configured providers and drops invalid entries', async () => {
        const fetchMock = jest.fn().mockResolvedValue(jsonResponse(['auth0', '', 3, '  ', 'keycloak']));

        await expect(fetchOidcProviders(fetchMock as unknown as typeof fetch, 'https://gw/catalog')).resolves.toEqual([
            'auth0',
            'keycloak',
        ]);
    });

    it('returns no providers on a failed or unreachable request', async () => {
        const notFound = jest
            .fn()
            .mockResolvedValue({ ok: false, status: 404, json: () => Promise.resolve([]) } as Response);
        const networkError = jest.fn().mockRejectedValue(new Error('network down'));
        const malformed = jest.fn().mockResolvedValue(jsonResponse({ not: 'a list' }));

        await expect(fetchOidcProviders(notFound as unknown as typeof fetch, 'https://gw')).resolves.toEqual([]);
        await expect(fetchOidcProviders(networkError as unknown as typeof fetch, 'https://gw')).resolves.toEqual([]);
        await expect(fetchOidcProviders(malformed as unknown as typeof fetch, 'https://gw')).resolves.toEqual([]);
    });

    it('builds the gateway authorization redirect with only the application URL as returnUrl', () => {
        const absolute = gatewayAuthorizationUrl('auth0', {
            origin: 'https://gw.example',
            pathname: '/apicatalog/ui/v1/index.html',
        });
        const root = gatewayAuthorizationUrl('key cloak', { origin: 'https://gw.example', pathname: '/' });

        expect(absolute).toEqual(
            '/gateway/oauth2/authorization/auth0?returnUrl=https%3A%2F%2Fgw.example%2Fapicatalog%2Fui%2Fv1%2Findex.html'
        );
        expect(root).toEqual('/gateway/oauth2/authorization/key%20cloak?returnUrl=https%3A%2F%2Fgw.example%2F');
    });
});
