/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { ApiError, isApiError } from './errors';
import { apiClient } from './http';
import type { ApiClient } from './http';

/** Protected catalog routes, relative to the Catalog API base (brief §4). */
export const CONTAINERS_PATH = '/containers';
export const SERVICES_PATH = '/services';

/** One API of a service (`ApiInfo` on the server). */
export interface ApiInfo {
    apiId: string | null;
    gatewayUrl: string | null;
    version: string | null;
    swaggerUrl: string | null;
    graphqlUrl: string | null;
    documentationUrl: string | null;
    /** Code snippets as registered; kept verbatim for the Swagger snippet generator (M4a). */
    codeSnippet: unknown[];
    defaultApi: boolean;
}

/** One service inside a catalog tile (`APIService` on the server). */
export interface CatalogService {
    serviceId: string;
    title: string;
    description: string;
    tileDescription: string;
    status: string;
    secured: boolean;
    baseUrl: string;
    homePageUrl: string;
    basePath: string;
    apiDoc: string | null;
    defaultApiVersion: string | null;
    apiDocErrorMessage: string | null;
    apiVersions: string[];
    sso: boolean;
    ssoAllInstances: boolean;
    apis: Record<string, ApiInfo | null>;
    instances: string[];
}

/** Catalog customization of the first tile (`customStyleConfig` on the server). */
export interface CustomStyleConfig {
    logo?: string;
    headerColor?: string;
    backgroundColor?: string;
    fontFamily?: string;
    textColor?: string;
    docLink?: string;
}

/** One catalog tile with its services (`APIContainer` on the server). */
export interface CatalogContainer {
    id: string;
    title: string;
    description: string;
    version: string;
    status: string;
    sso: boolean;
    hideServiceInfo: boolean;
    totalServices: number | null;
    activeServices: number | null;
    customStyleConfig: CustomStyleConfig | null;
    services: CatalogService[];
}

const STYLE_KEYS: readonly (keyof CustomStyleConfig)[] = [
    'logo',
    'headerColor',
    'backgroundColor',
    'fontFamily',
    'textColor',
    'docLink',
];

function isRecord(value: unknown): value is Record<string, unknown> {
    return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function text(value: unknown, fallback = ''): string {
    return typeof value === 'string' ? value : fallback;
}

function nullableText(value: unknown): string | null {
    return typeof value === 'string' && value.trim() !== '' ? value : null;
}

function bool(value: unknown): boolean {
    return value === true;
}

function stringList(value: unknown): string[] {
    return Array.isArray(value) ? value.filter((entry): entry is string => typeof entry === 'string') : [];
}

function count(value: unknown): number | null {
    return typeof value === 'number' && Number.isFinite(value) ? Math.trunc(value) : null;
}

function normalizeApiInfo(value: unknown): ApiInfo | null {
    if (!isRecord(value)) {
        return null;
    }
    return {
        apiId: nullableText(value.apiId),
        gatewayUrl: nullableText(value.gatewayUrl),
        version: nullableText(value.version),
        swaggerUrl: nullableText(value.swaggerUrl),
        graphqlUrl: nullableText(value.graphqlUrl),
        documentationUrl: nullableText(value.documentationUrl),
        codeSnippet: Array.isArray(value.codeSnippet) ? value.codeSnippet : [],
        defaultApi: bool(value.defaultApi),
    };
}

function normalizeApis(value: unknown): Record<string, ApiInfo | null> {
    const result: Record<string, ApiInfo | null> = {};
    if (!isRecord(value)) {
        return result;
    }
    Object.keys(value).forEach((key) => {
        const info = normalizeApiInfo(value[key]);
        if (info !== null) {
            result[key] = info;
        }
    });
    return result;
}

function normalizeStyleConfig(value: unknown): CustomStyleConfig | null {
    if (!isRecord(value)) {
        return null;
    }
    const result: CustomStyleConfig = {};
    STYLE_KEYS.forEach((key) => {
        const entry = value[key];
        if (typeof entry === 'string' && entry !== '') {
            result[key] = entry;
        }
    });
    return Object.keys(result).length === 0 ? null : result;
}

/** Validate one service payload. A payload without a service id cannot be displayed and is an error. */
export function normalizeService(value: unknown, expectedId?: string): CatalogService {
    if (!isRecord(value)) {
        throw new ApiError('The service response is not a JSON object', { status: 200 });
    }
    const serviceId = text(value.serviceId, expectedId ?? '');
    if (serviceId === '') {
        throw new ApiError('The service response does not name a service id', { status: 200 });
    }
    return {
        serviceId,
        title: text(value.title),
        description: text(value.description),
        tileDescription: text(value.tileDescription),
        status: text(value.status, 'UNKNOWN'),
        secured: bool(value.secured),
        baseUrl: text(value.baseUrl),
        homePageUrl: text(value.homePageUrl),
        basePath: text(value.basePath),
        apiDoc: typeof value.apiDoc === 'string' ? value.apiDoc : null,
        defaultApiVersion: nullableText(value.defaultApiVersion),
        apiDocErrorMessage: nullableText(value.apiDocErrorMessage),
        apiVersions: stringList(value.apiVersions),
        sso: bool(value.sso),
        ssoAllInstances: bool(value.ssoAllInstances),
        apis: normalizeApis(value.apis),
        instances: stringList(value.instances),
    };
}

function normalizeContainer(value: unknown): CatalogContainer | null {
    if (!isRecord(value)) {
        return null;
    }
    const services = Array.isArray(value.services)
        ? value.services.filter(isRecord).map((service) => normalizeService(service))
        : [];
    const id = text(value.id);
    return {
        id,
        title: text(value.title, id),
        description: text(value.description),
        version: text(value.version),
        status: text(value.status, 'UNKNOWN'),
        sso: bool(value.sso),
        hideServiceInfo: bool(value.hideServiceInfo),
        totalServices: count(value.totalServices),
        activeServices: count(value.activeServices),
        customStyleConfig: normalizeStyleConfig(value.customStyleConfig),
        services,
    };
}

/**
 * Validate the `/containers` payload. An empty body (`null` from a 2xx with no body) or an
 * empty list means an empty registry; anything that is not a list is an error.
 */
export function normalizeContainers(value: unknown): CatalogContainer[] {
    if (value === null || value === undefined) {
        return [];
    }
    if (!Array.isArray(value)) {
        throw new ApiError('The catalog response is not a list of tiles', { status: 200 });
    }
    return value
        .map((container) => normalizeContainer(container))
        .filter((container): container is CatalogContainer => container !== null);
}

/** GET `/containers` — tiles with their services. A 204 answer is the empty registry. */
export async function fetchContainers(
    client: ApiClient = apiClient,
    signal?: AbortSignal
): Promise<CatalogContainer[]> {
    const result = await client.getJson<unknown>(CONTAINERS_PATH, signal === undefined ? {} : { signal });
    if (result.kind === 'no-content') {
        return [];
    }
    return normalizeContainers(result.data);
}

export function serviceNotFound(serviceId: string): ApiError {
    return new ApiError(`The service "${serviceId}" was not found`, { status: 404 });
}

export function isServiceNotFound(error: unknown): boolean {
    return isApiError(error) && error.status === 404;
}

/**
 * GET `/services/{id}` — one service with its metadata (and the serialized default document when
 * available). A 204 or an empty body means the service is not registered: that is reported as a
 * 404 `ApiError` so callers handle "missing" and "request failed" separately.
 */
export async function fetchService(
    serviceId: string,
    client: ApiClient = apiClient,
    signal?: AbortSignal
): Promise<CatalogService> {
    const result = await client.getJson<unknown>(
        `${SERVICES_PATH}/${encodeURIComponent(serviceId)}`,
        signal === undefined ? {} : { signal }
    );
    if (result.kind === 'no-content') {
        throw serviceNotFound(serviceId);
    }
    if (result.data === null) {
        throw serviceNotFound(serviceId);
    }
    return normalizeService(result.data, serviceId);
}
