/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import type { CatalogService } from '../../api/catalog';

export interface SwaggerLocation {
    protocol: string;
    host: string;
}

export interface SwaggerRequest {
    method: string;
    headers: Record<string, string>;
}

function getCookie(name: string): string | undefined {
    const value = `; ${document.cookie}`;
    const parts = value.split(`; ${name}=`);
    if (parts.length === 2) {
        return parts.pop()?.split(';').shift();
    }
    return undefined;
}

/**
 * Swagger UI request interceptor: adds the XSRF token of the Catalog page to every non-GET
 * request. GET requests are left untouched and a missing cookie adds no header.
 */
export function updateCsrfHeader<T extends SwaggerRequest>(request: T): T {
    const csrfToken = getCookie('XSRF-TOKEN');
    if (csrfToken && request.method !== 'GET') {
        request.headers['X-XSRF-TOKEN'] = csrfToken;
    }
    return request;
}

// OpenApiUtil appends this Markdown link to the description. Keep the download on the origin
// where the user signed in, even when the document advertises a different gateway address.
const catalogDocumentLink =
    /(\[Swagger\/OpenAPI JSON Document\]\()https?:\/\/[^/\s)]+(\/apicatalog\/api\/v1\/apidoc\/\S+\))$/;

/**
 * Point the document's host and servers at the current page. Gateway server paths keep the
 * service base path in front so a call from the browser stays on the Gateway route; any other
 * server keeps its path, and an entry that is not a URL is treated as a path below the origin.
 * The Markdown download link `OpenApiUtil` appends to the description is moved to the current
 * origin as well, so the document opens on the host the user signed in on; every other link in
 * the description stays as the service published it. The input document is not mutated: the
 * returned copy (including its `info`) belongs to the query cache.
 */
export function transformSwaggerToCurrentHost<T extends Record<string, unknown>>(
    swagger: T,
    service: Pick<CatalogService, 'basePath'> | null | undefined,
    location: SwaggerLocation = window.location
): T {
    const origin = `${location.protocol}//${location.host}`;
    const basePath = service?.basePath === '/' ? '' : service?.basePath || '';
    const result: Record<string, unknown> = { ...swagger, host: location.host };

    const { info } = swagger;
    if (typeof info === 'object' && info !== null && !Array.isArray(info)) {
        const entry = info as Record<string, unknown>;
        const { description } = entry;
        result.info =
            typeof description === 'string'
                ? { ...entry, description: description.replace(catalogDocumentLink, `$1${origin}$2`) }
                : { ...entry };
    }

    if (Array.isArray(swagger.servers)) {
        result.servers = swagger.servers.map((server) => {
            if (typeof server !== 'object' || server === null) {
                return server;
            }
            const entry = server as Record<string, unknown>;
            const rawUrl = typeof entry.url === 'string' ? entry.url : '';
            try {
                const parsed = new URL(rawUrl);
                if (parsed.pathname.includes('gateway')) {
                    return { ...entry, url: origin + basePath + parsed.pathname };
                }
                return { ...entry, url: origin + parsed.pathname };
            } catch {
                return { ...entry, url: origin + rawUrl };
            }
        });
    }
    return result as T;
}

/**
 * Configured code snippets of the selected API key. When the key has no snippet list the service
 * default API (and then the `default` map entry) is used, exactly as the Swagger wrapper did.
 */
export function codeSnippetsFor(
    service: Pick<CatalogService, 'apis' | 'defaultApiVersion'>,
    selectedKey: string | null
): unknown[] {
    const selected = selectedKey === null ? undefined : service.apis[selectedKey];
    if (selected !== undefined && selected !== null && Array.isArray(selected.codeSnippet)) {
        return selected.codeSnippet;
    }
    const fallbackKeys = [service.defaultApiVersion, 'default'];
    for (let index = 0; index < fallbackKeys.length; index += 1) {
        const key = fallbackKeys[index];
        const info = key === null ? undefined : service.apis[key];
        if (info !== undefined && info !== null && Array.isArray(info.codeSnippet)) {
            return info.codeSnippet;
        }
    }
    return [];
}
