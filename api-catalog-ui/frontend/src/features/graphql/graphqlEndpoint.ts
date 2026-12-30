/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

export interface GraphqlOrigin {
    protocol: string;
    host: string;
}

/**
 * Turn the GraphQL URL a service advertises in its registration metadata into the same-origin URL
 * of the Gateway route that reaches it.
 *
 * The metadata URL is written by the service for the Gateway (or for a direct deployment), so its
 * host and port are meaningless to the browser. Only the path is kept and it is resolved against
 * the Catalog origin, which keeps registered gateway prefixes such as `/apiml2` in front of the
 * service base path. A relative value (`graphql`, `graphql/v1`) is read as a path below the
 * origin. Query and fragment are dropped: they are not part of the routed path and must never
 * carry a secret into a request the browser makes.
 *
 * Returns null when there is no usable URL, so the caller can show a diagnostic instead of
 * requesting the origin root.
 */
export function graphqlEndpointUrl(
    graphqlUrlValue: string | null | undefined,
    location: GraphqlOrigin = window.location
): string | null {
    const raw = typeof graphqlUrlValue === 'string' ? graphqlUrlValue.trim() : '';
    if (raw === '') {
        return null;
    }
    const origin = `${location.protocol}//${location.host}`;
    let parsed: URL;
    try {
        parsed = new URL(raw, origin);
    } catch {
        return null;
    }
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
        return null;
    }
    if (parsed.pathname === '' || parsed.pathname === '/') {
        return null;
    }
    return `${origin}${parsed.pathname}`;
}
