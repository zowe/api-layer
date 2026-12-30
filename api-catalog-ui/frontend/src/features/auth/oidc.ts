/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import getBaseUrl from '../../helpers/urls';

/** Providers the Catalog can sign in with. An empty list (204 or no providers) means username/password only. */
export async function fetchOidcProviders(
    fetchImpl: typeof fetch = (...args) => fetch(...args),
    baseUrl: string = String(getBaseUrl(undefined, undefined))
): Promise<string[]> {
    let response: Response;
    try {
        response = await fetchImpl(`${baseUrl}/oidc/provider`, {
            method: 'GET',
            credentials: 'include',
            headers: { 'X-Requested-With': 'XMLHttpRequest' },
        });
    } catch {
        return [];
    }
    // 204 is the documented "no OIDC providers configured" answer: there is no body to parse.
    if (response.status === 204 || !response.ok) {
        return [];
    }
    try {
        const body: unknown = await response.json();
        return Array.isArray(body)
            ? body.filter((provider): provider is string => typeof provider === 'string' && provider.trim() !== '')
            : [];
    } catch {
        return [];
    }
}

/**
 * Gateway authorization redirect for an OIDC provider. The `returnUrl` is built from the current
 * application URL only — origin and path, without the hash or any client-supplied value — so the
 * Gateway returns the browser to the Catalog shell and can never be pointed at another site.
 */
export function gatewayAuthorizationUrl(
    provider: string,
    location: Pick<Location, 'origin' | 'pathname'> = window.location
): string {
    const returnUrl = `${location.origin}${location.pathname}`;
    return `/gateway/oauth2/authorization/${encodeURIComponent(provider)}?returnUrl=${encodeURIComponent(returnUrl)}`;
}
