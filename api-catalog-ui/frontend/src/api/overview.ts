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

/** Public read-only overview route, relative to the Catalog API base (brief §3). */
export const OVERVIEW_PATH = '/overview';

/** Version and build number of one product; either value is null when it cannot be read. */
export interface OverviewBuildInfo {
    version: string | null;
    build: string | null;
}

/**
 * Public, read-only summary of the running API ML (mirrors the `CatalogOverview` DTO served by
 * `GET /apicatalog/api/v1/overview`). Every reading is an observation: a value the server could not
 * read is `null`, and `instanceCount` is `0` only for a successful discovery lookup with no instance.
 */
export interface CatalogOverview {
    authenticationReady: boolean | null;
    instanceCount: number | null;
    apiMl: OverviewBuildInfo | null;
    zowe: OverviewBuildInfo | null;
}

function isRecord(value: unknown): value is Record<string, unknown> {
    return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function nullableText(value: unknown): string | null {
    return typeof value === 'string' && value.trim() !== '' ? value : null;
}

function toBuildInfo(value: unknown): OverviewBuildInfo | null {
    if (!isRecord(value)) {
        return null;
    }
    const info: OverviewBuildInfo = { version: nullableText(value.version), build: nullableText(value.build) };
    return info.version === null && info.build === null ? null : info;
}

/**
 * Validate the wire payload into the overview shape. Unknown fields are dropped and a reading of the
 * wrong type becomes `null` (unknown), never a guess; a non-object body is an error.
 */
export function normalizeOverview(value: unknown): CatalogOverview {
    if (!isRecord(value)) {
        throw new ApiError('The overview response is not a JSON object', { status: 200 });
    }
    const count =
        typeof value.instanceCount === 'number' && Number.isFinite(value.instanceCount) ? value.instanceCount : null;
    return {
        authenticationReady: typeof value.authenticationReady === 'boolean' ? value.authenticationReady : null,
        instanceCount: count === null ? null : Math.trunc(count),
        apiMl: toBuildInfo(value.apiMl),
        zowe: toBuildInfo(value.zowe),
    };
}

/** Load the public overview. The request carries no credentials beyond the browser session and reads no protected data. */
export async function fetchOverview(client: ApiClient = apiClient, signal?: AbortSignal): Promise<CatalogOverview> {
    const result = await client.getJson<unknown>(OVERVIEW_PATH, signal === undefined ? {} : { signal });
    if (result.kind !== 'data') {
        throw new ApiError('The overview response was empty', { status: result.status });
    }
    return normalizeOverview(result.data);
}
