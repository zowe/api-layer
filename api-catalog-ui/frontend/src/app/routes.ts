/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

/**
 * Hash-router path contract (brief §3 "URL contract").
 *
 * Builders encode every path segment and query value exactly once with
 * `encodeURIComponent`, so a value that already contains `%`, `&`, `+`, `#` or a space
 * survives a build -> router -> parse round trip (the router decodes the segment once).
 * Query values follow `application/x-www-form-urlencoded`-safe percent encoding with
 * `%20` for spaces, not `+`, so the URL stays unambiguous in a hash fragment.
 */
export const ROUTE_PATHS = {
    overview: '/',
    login: '/login',
    catalog: '/catalog',
    service: '/service/:serviceId',
    compare: '/service/:serviceId/compare',
    onboarding: '/onboarding',
} as const;

export interface CatalogRouteQuery {
    /** Free-text search. Empty or missing values are omitted. */
    q?: string;
    /** Status filter (UP, DOWN, UNKNOWN). Empty or missing values are omitted. */
    status?: string;
    /** SSO filter; only a true value is written, because "off" is the default view. */
    sso?: boolean;
}

export interface ServiceRouteOptions {
    /** Optional API key selection (`version` query value). */
    version?: string;
    /** Selected operation key (`op` query value); omitted when empty. */
    op?: string;
}

/** Query values of the service route: the selected API version and the selected operation. */
export interface ServiceRouteQuery {
    version: string | null;
    op: string | null;
}

export interface CompareRouteOptions {
    from: string;
    to: string;
}

export type QueryValue = string | number | boolean | undefined | null;

/** Encode one path segment (or query key/value) exactly once. */
export function encodeSegment(value: string): string {
    return encodeURIComponent(value);
}

/**
 * Build a query string from the defined, non-empty values. Returns an empty string when
 * nothing is left, so callers can append `?${query}` unconditionally.
 */
export function buildQueryString(params: Record<string, QueryValue>): string {
    const parts: string[] = [];
    Object.keys(params).forEach((key) => {
        const value = params[key];
        if (value === undefined || value === null || value === '') {
            return;
        }
        parts.push(`${encodeSegment(key)}=${encodeSegment(String(value))}`);
    });
    return parts.join('&');
}

/** Append a query string (when non-empty) to an already-built path. */
export function withQuery(path: string, params: Record<string, QueryValue>): string {
    const query = buildQueryString(params);
    return query === '' ? path : `${path}?${query}`;
}

/** Decode a location search (with or without the leading `?`) into a plain record. */
export function parseQueryString(search: string): Record<string, string> {
    const result: Record<string, string> = {};
    new URLSearchParams(search).forEach((value, key) => {
        result[key] = value;
    });
    return result;
}

/** `/` — public Overview. */
export function overviewPath(): string {
    return ROUTE_PATHS.overview;
}

/** `/#/login` — authentication entry. */
export function loginPath(): string {
    return ROUTE_PATHS.login;
}

/** `/#/catalog?q=…&status=…&sso=true` — shareable Catalog filters. */
export function catalogPath(query: CatalogRouteQuery = {}): string {
    return withQuery(ROUTE_PATHS.catalog, {
        q: query.q,
        status: query.status,
        sso: query.sso === true ? true : undefined,
    });
}

/** `/#/service/{serviceId}` with optional `version` and `op` query values. */
export function servicePath(serviceId: string, options: ServiceRouteOptions = {}): string {
    return withQuery(`/service/${encodeSegment(serviceId)}`, { version: options.version, op: options.op });
}

/**
 * Read the service route query (`?version=…&op=…`) from a location search. Values are decoded
 * exactly once, so an operation key with spaces or `{braces}` round-trips through `servicePath`.
 */
export function parseServiceRouteQuery(search: string): ServiceRouteQuery {
    const params = parseQueryString(search);
    const version = params.version ?? '';
    const op = params.op ?? '';
    return { version: version === '' ? null : version, op: op === '' ? null : op };
}

/** `/#/service/{serviceId}/compare?from=…&to=…` — ordered comparison pair. */
export function comparePath(serviceId: string, options: CompareRouteOptions): string {
    return withQuery(`/service/${encodeSegment(serviceId)}/compare`, { from: options.from, to: options.to });
}

/** `/#/onboarding` — protected wizard; draft values stay out of the URL. */
export function onboardingPath(): string {
    return ROUTE_PATHS.onboarding;
}

/** `href` for a hash-routed link (for example `#/catalog?q=cache`). */
export function toHashHref(path: string): string {
    return `#${path}`;
}
