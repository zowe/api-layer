/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { ApiError } from './errors';
import { apiClient } from './http';
import type { ApiClient } from './http';

/** Protected API Catalog document and comparison routes, relative to the Catalog API base. */
export const APIDOC_PATH = '/apidoc';

/**
 * Path of one API document. Without a key it is the service's default API endpoint; with a key it
 * addresses that exact API (`<apiId> v<version>` as the Catalog lists it). Each segment is encoded
 * once: keys contain a space and may contain a slash.
 */
export function apiDocPath(serviceId: string, apiKey: string | null = null): string {
    const base = `${APIDOC_PATH}/${encodeURIComponent(serviceId)}`;
    return apiKey === null || apiKey === '' ? base : `${base}/${encodeURIComponent(apiKey)}`;
}

/** Path of the server-rendered comparison of two API keys, in order (`from` first, `to` second). */
export function apiDiffPath(serviceId: string, fromKey: string, toKey: string): string {
    return `${apiDocPath(serviceId, fromKey)}/${encodeURIComponent(toKey)}`;
}

function isRecord(value: unknown): value is Record<string, unknown> {
    return typeof value === 'object' && value !== null && !Array.isArray(value);
}

/**
 * GET `/apidoc/{serviceId}` or `/apidoc/{serviceId}/{apiKey}`. The document is an OpenAPI JSON
 * object; an empty response or a body that is not an object cannot be displayed and is reported as
 * an error instead of a blank Swagger UI.
 */
export async function fetchApiDocument(
    serviceId: string,
    apiKey: string | null = null,
    client: ApiClient = apiClient,
    signal?: AbortSignal
): Promise<Record<string, unknown>> {
    const result = await client.getJson<unknown>(apiDocPath(serviceId, apiKey), signal === undefined ? {} : { signal });
    if (result.kind === 'no-content' || result.data === null) {
        throw new ApiError(`The API document for "${serviceId}" is not available`, { status: 404 });
    }
    if (!isRecord(result.data)) {
        throw new ApiError('The API document is not a JSON object', { status: 200 });
    }
    return result.data;
}

/** GET `/apidoc/{serviceId}/{fromKey}/{toKey}` — the server-rendered HTML comparison. */
export async function fetchApiDiff(
    serviceId: string,
    fromKey: string,
    toKey: string,
    client: ApiClient = apiClient,
    signal?: AbortSignal
): Promise<string> {
    const result = await client.getHtml(apiDiffPath(serviceId, fromKey, toKey), signal === undefined ? {} : { signal });
    if (result.kind === 'no-content') {
        throw new ApiError('The API comparison returned no content', { status: 204 });
    }
    return result.data;
}
