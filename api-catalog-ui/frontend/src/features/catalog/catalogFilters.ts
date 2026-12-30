/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import type { CatalogContainer, CatalogService } from '../../api/catalog';

/** Normalized service status: anything other than UP or DOWN is "unknown". */
export type CatalogStatusKey = 'UP' | 'DOWN' | 'UNKNOWN';

/** Filters of the catalog list; they live in the URL (`?q=&status=&sso=`, brief §3 "URL contract"). */
export interface CatalogFilters {
    q: string;
    status: '' | CatalogStatusKey;
    sso: boolean;
}

export const EMPTY_FILTERS: CatalogFilters = { q: '', status: '', sso: false };

function toSearch(params: URLSearchParams | string): URLSearchParams {
    if (typeof params !== 'string') {
        return params;
    }
    const trimmed = params.startsWith('?') ? params.slice(1) : params;
    return new URLSearchParams(trimmed);
}

/** Read the filters from a location search string or URLSearchParams. Unknown values are ignored. */
export function parseCatalogFilters(params: URLSearchParams | string): CatalogFilters {
    const search = toSearch(params);
    const rawStatus = (search.get('status') ?? '').toUpperCase();
    let status: CatalogFilters['status'] = '';
    if (rawStatus === 'UP' || rawStatus === 'DOWN' || rawStatus === 'UNKNOWN') {
        status = rawStatus;
    }
    return {
        q: search.get('q') ?? '',
        status,
        sso: search.get('sso') === 'true',
    };
}

/** Serialize the filters into the URL query, dropping empty values so the URL stays shareable and short. */
export function catalogFilterParams(filters: CatalogFilters): URLSearchParams {
    const params = new URLSearchParams();
    if (filters.q !== '') {
        params.set('q', filters.q);
    }
    if (filters.status !== '') {
        params.set('status', filters.status);
    }
    if (filters.sso) {
        params.set('sso', 'true');
    }
    return params;
}

export function hasActiveFilters(filters: CatalogFilters): boolean {
    return filters.q !== '' || filters.status !== '' || filters.sso;
}

export function statusKey(status: string | null | undefined): CatalogStatusKey {
    if (status === 'UP') {
        return 'UP';
    }
    if (status === 'DOWN') {
        return 'DOWN';
    }
    return 'UNKNOWN';
}

/** Status is conveyed in text, never by colour or icon alone (brief §5 "Discovery"). */
export function statusLabel(status: string | null | undefined): string {
    switch (statusKey(status)) {
        case 'UP':
            return 'Running';
        case 'DOWN':
            return 'Unavailable';
        default:
            return 'Unknown';
    }
}

export function ssoLabel(service: { sso: boolean }): string {
    return service.sso ? 'Supported' : 'Not supported';
}

export interface CatalogRow {
    service: CatalogService;
    container: CatalogContainer;
    statusKey: CatalogStatusKey;
    statusLabel: string;
}

function apiInfoFor(service: CatalogService, version: string | null | undefined) {
    if (version !== null && version !== undefined && service.apis[version]) {
        return service.apis[version];
    }
    if (service.apis.default) {
        return service.apis.default;
    }
    const firstKey = Object.keys(service.apis)[0];
    return firstKey === undefined ? undefined : service.apis[firstKey];
}

/**
 * The API base path a client uses for the service. The registered `basePath` wins; when the
 * service has none, the path is built from the gateway prefix the registration carries — the
 * service id (`apiml2` for a secondary gateway, giving `/apiml2/gateway/api/v1`) plus the API's
 * `gatewayUrl`. Nothing is hardcoded, so any registered gateway prefix resolves from data.
 */
export function apiBasePath(service: CatalogService, selectedVersion?: string | null): string {
    if (service.basePath !== '') {
        return service.basePath;
    }
    const info = apiInfoFor(service, selectedVersion ?? service.defaultApiVersion);
    const gatewayUrl = info?.gatewayUrl ?? '';
    return gatewayUrl === '' ? `/${service.serviceId}` : `/${service.serviceId}/${gatewayUrl}`;
}

/** Distinct API ids the service provides, in registration order. */
export function apiIds(service: CatalogService): string[] {
    const ids: string[] = [];
    Object.keys(service.apis).forEach((key) => {
        const apiId = service.apis[key]?.apiId;
        if (apiId !== null && apiId !== undefined && !ids.includes(apiId)) {
            ids.push(apiId);
        }
    });
    return ids;
}

export interface DocumentationLink {
    apiId: string;
    url: string;
}

/** Related documentation URLs the registration carries (`apis[*].documentationUrl`). */
export function documentationLinks(service: CatalogService): DocumentationLink[] {
    const links: DocumentationLink[] = [];
    Object.keys(service.apis).forEach((key) => {
        const info = service.apis[key];
        if (info && info.documentationUrl !== null && !links.some((link) => link.url === info.documentationUrl)) {
            links.push({ apiId: info.apiId ?? key, url: info.documentationUrl });
        }
    });
    return links;
}

/** The GraphQL endpoint a service advertises through any of its APIs, when it has one. */
export function graphqlUrl(service: CatalogService): string | null {
    const key = Object.keys(service.apis).find((entry) => {
        const info = service.apis[entry];
        return info !== null && info !== undefined && info.graphqlUrl !== null;
    });
    if (key === undefined) {
        return null;
    }
    return service.apis[key]?.graphqlUrl ?? null;
}

function matchesSearch(service: CatalogService, query: string): boolean {
    if (query === '') {
        return true;
    }
    const needle = query.toLowerCase();
    return service.title.toLowerCase().includes(needle) || service.serviceId.toLowerCase().includes(needle);
}

function matchesStatus(service: CatalogService, status: CatalogFilters['status']): boolean {
    return status === '' || statusKey(service.status) === status;
}

function matchesSso(service: CatalogService, ssoOnly: boolean): boolean {
    return !ssoOnly || service.sso;
}

function compareRows(left: CatalogRow, right: CatalogRow): number {
    const byTitle = left.service.title.localeCompare(right.service.title);
    return byTitle !== 0 ? byTitle : left.service.serviceId.localeCompare(right.service.serviceId);
}

/** Total number of registered services across all tiles. */
export function countCatalogServices(containers: CatalogContainer[]): number {
    return containers.reduce((total, container) => total + container.services.length, 0);
}

/**
 * Flatten the tiles into alphabetical rows and apply the search (title or service id, case
 * insensitive), status and SSO filters together. The tile stays on every row so its metadata and
 * grouping relationship survive the flattening.
 */
export function buildCatalogRows(containers: CatalogContainer[], filters: CatalogFilters): CatalogRow[] {
    const rows: CatalogRow[] = [];
    containers.forEach((container) => {
        container.services.forEach((service) => {
            if (
                matchesSearch(service, filters.q) &&
                matchesStatus(service, filters.status) &&
                matchesSso(service, filters.sso)
            ) {
                rows.push({
                    service,
                    container,
                    statusKey: statusKey(service.status),
                    statusLabel: statusLabel(service.status),
                });
            }
        });
    });
    return rows.sort(compareRows);
}
