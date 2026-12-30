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

type VersionedService = Pick<CatalogService, 'apiVersions' | 'defaultApiVersion' | 'apis'>;

/**
 * The API keys (`<apiId> v<version>`) a service offers. The server lists them; when the list is
 * absent the keys of the normalized `apis` map are used instead, so a missing list does not hide
 * the selectable versions.
 */
export function apiVersionKeys(service: VersionedService): string[] {
    const listed = service.apiVersions.filter((entry) => typeof entry === 'string' && entry.trim() !== '');
    if (listed.length > 0) {
        return listed;
    }
    return Object.keys(service.apis).filter((key) => key !== 'default');
}

/** Major version of a key the way the Catalog server reads it (first integer in the version). */
function majorVersion(key: string, apiId: string | null | undefined): number {
    const id = apiId ?? key.split(' v')[0];
    const version = id !== undefined && key.startsWith(`${id} `) ? key.slice(id.length + 1) : key;
    const firstField = version.replace(/^v/, '').split(/[^0-9a-zA-Z]/)[0] ?? '';
    const digits = firstField.replace(/\D/g, '');
    return digits === '' ? -1 : Number.parseInt(digits, 10);
}

/**
 * Resolve the default API key of a service: the declared default, the entry the API map marks as
 * default, the API flagged `defaultApi`, then the highest major version (the server's fallback).
 */
export function defaultVersionKey(service: VersionedService): string | null {
    const versions = apiVersionKeys(service);
    if (versions.length === 0) {
        return null;
    }
    const declared = service.defaultApiVersion;
    if (declared !== null && declared !== '' && versions.includes(declared)) {
        return declared;
    }
    const defaultEntry = service.apis.default;
    if (defaultEntry !== undefined && defaultEntry !== null) {
        const candidate = `${defaultEntry.apiId ?? ''} v${defaultEntry.version ?? ''}`;
        if (defaultEntry.apiId !== null && defaultEntry.version !== null && versions.includes(candidate)) {
            return candidate;
        }
    }
    const flagged = versions.find((key) => service.apis[key]?.defaultApi === true);
    if (flagged !== undefined) {
        return flagged;
    }
    let best = versions[0];
    let bestMajor = majorVersion(best, service.apis[best]?.apiId);
    versions.forEach((key) => {
        const major = majorVersion(key, service.apis[key]?.apiId);
        if (major > bestMajor) {
            best = key;
            bestMajor = major;
        }
    });
    return best;
}

export interface ApiVersionSelection {
    /** All selectable API keys of the service. */
    versions: string[];
    defaultKey: string | null;
    /** Effective key shown in the UI: the requested key when usable, otherwise the default. */
    key: string | null;
    /**
     * Key used for the document request: the requested key for an explicit valid selection, or
     * `null` for the service's default document endpoint.
     */
    documentKey: string | null;
    /** The key was requested through the URL and is available on the service. */
    explicit: boolean;
    /** The URL carries a version value that cannot be used; replace it with the canonical path. */
    shouldNormalize: boolean;
}

/**
 * Resolve the selected API from the `?version=` value. A missing value shows the default document;
 * an unknown value falls back to the default and asks the caller to normalize the URL instead of
 * leaving a URL that claims a version the page is not showing.
 */
export function resolveApiVersion(service: VersionedService, requested: string | null): ApiVersionSelection {
    const versions = apiVersionKeys(service);
    const defaultKey = defaultVersionKey(service);
    if (requested !== null && requested !== '' && versions.includes(requested)) {
        return {
            versions,
            defaultKey,
            key: requested,
            documentKey: requested,
            explicit: true,
            shouldNormalize: false,
        };
    }
    return {
        versions,
        defaultKey,
        key: defaultKey,
        documentKey: null,
        explicit: false,
        shouldNormalize: requested !== null,
    };
}

export interface ComparePair {
    from: string;
    to: string;
}

/** Default comparison pair: the two most recently listed API versions, ordered older to newer. */
export function defaultComparePair(service: VersionedService): ComparePair | null {
    const versions = apiVersionKeys(service);
    if (versions.length < 2) {
        return null;
    }
    return { from: versions[versions.length - 2], to: versions[versions.length - 1] };
}

export type CompareStatus = 'none' | 'single' | 'same' | 'ready';

export interface CompareSelection {
    versions: string[];
    from: string | null;
    to: string | null;
    status: CompareStatus;
    /** Distinct ordered pair, or null when the comparison cannot be requested. */
    pair: ComparePair | null;
    /** The URL pair differs from the resolved one and should be replaced with it. */
    shouldNormalize: boolean;
}

function pickDifferent(versions: string[], key: string): string {
    return versions.find((candidate) => candidate !== key) ?? key;
}

function pickOther(versions: string[], keep: string, preferred: string[]): string {
    const candidate = preferred.find((entry) => entry !== keep);
    return candidate ?? pickDifferent(versions, keep);
}

/**
 * Resolve the comparison pair from `?from=&to=`. Missing or unknown values fall back to the default
 * pair (or to a version distinct from the one value that is known); two equal versions are reported
 * as `same` so the screen can explain the problem instead of requesting a useless diff.
 */
export function resolveCompareSelection(
    service: VersionedService,
    fromParam: string | null,
    toParam: string | null
): CompareSelection {
    const versions = apiVersionKeys(service);
    if (versions.length === 0) {
        return { versions, from: null, to: null, status: 'none', pair: null, shouldNormalize: false };
    }
    if (versions.length === 1) {
        return { versions, from: versions[0], to: null, status: 'single', pair: null, shouldNormalize: false };
    }
    const defaults = { from: versions[versions.length - 2], to: versions[versions.length - 1] };
    const validFrom = fromParam !== null && fromParam !== '' && versions.includes(fromParam) ? fromParam : null;
    const validTo = toParam !== null && toParam !== '' && versions.includes(toParam) ? toParam : null;

    let from: string;
    let to: string;
    if (validFrom !== null) {
        from = validFrom;
        if (validTo !== null) {
            to = validTo;
        } else {
            to = pickOther(versions, from, [defaults.to, defaults.from]);
        }
    } else if (validTo !== null) {
        to = validTo;
        from = pickOther(versions, to, [defaults.from, defaults.to]);
    } else {
        from = defaults.from;
        to = defaults.to;
    }

    const same = from === to;
    return {
        versions,
        from,
        to,
        status: same ? 'same' : 'ready',
        pair: same ? null : { from, to },
        shouldNormalize: from !== fromParam || to !== toParam,
    };
}
