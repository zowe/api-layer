/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import type { ApiInfo } from '../../api/catalog';
import {
    apiVersionKeys,
    defaultComparePair,
    defaultVersionKey,
    resolveApiVersion,
    resolveCompareSelection,
} from './apiVersions';

function api(overrides: Partial<ApiInfo> = {}): ApiInfo {
    return {
        apiId: 'zowe.apiml.rest',
        gatewayUrl: 'api/v1',
        version: '1.0.0',
        swaggerUrl: null,
        graphqlUrl: null,
        documentationUrl: null,
        codeSnippet: [],
        defaultApi: false,
        ...overrides,
    };
}

function versioned(overrides: Record<string, unknown> = {}) {
    return {
        apiVersions: ['zowe.apiml.ws v1.0.0', 'zowe.apiml.rest v1.0.0', 'zowe.apiml.rest v2.0.0'],
        defaultApiVersion: 'zowe.apiml.rest v1.0.0',
        apis: {
            'zowe.apiml.ws v1.0.0': api({ apiId: 'zowe.apiml.ws' }),
            'zowe.apiml.rest v1.0.0': api({ defaultApi: true }),
            'zowe.apiml.rest v2.0.0': api({ version: '2.0.0' }),
        },
        ...overrides,
    };
}

describe('API version selection', () => {
    it('lists the API keys the server provides and derives them from the api map when missing', () => {
        expect(apiVersionKeys(versioned())).toEqual([
            'zowe.apiml.ws v1.0.0',
            'zowe.apiml.rest v1.0.0',
            'zowe.apiml.rest v2.0.0',
        ]);
        expect(apiVersionKeys(versioned({ apiVersions: [] }))).toEqual([
            'zowe.apiml.ws v1.0.0',
            'zowe.apiml.rest v1.0.0',
            'zowe.apiml.rest v2.0.0',
        ]);
        expect(apiVersionKeys(versioned({ apiVersions: [], apis: { default: api() } }))).toEqual([]);
    });

    it('resolves the default key from the declared default, then the map, then the highest major version', () => {
        expect(defaultVersionKey(versioned())).toEqual('zowe.apiml.rest v1.0.0');
        // the normalized map carries the server's default API entry under `default`
        expect(defaultVersionKey(versioned({ defaultApiVersion: null }))).toEqual('zowe.apiml.rest v1.0.0');
        const noDefaultEntry = versioned({
            defaultApiVersion: null,
            apis: {
                'a.api v1.0.0': api({ apiId: 'a.api', version: '1.0.0' }),
                'a.api v10.0.0': api({ apiId: 'a.api', version: '10.0.0' }),
                'a.api v2.0.0': api({ apiId: 'a.api', version: '2.0.0' }),
            },
            apiVersions: ['a.api v1.0.0', 'a.api v10.0.0', 'a.api v2.0.0'],
        });
        expect(defaultVersionKey(noDefaultEntry)).toEqual('a.api v10.0.0');
        const flagged = versioned({
            defaultApiVersion: null,
            apis: {
                'zowe.apiml.ws v1.0.0': api({ apiId: 'zowe.apiml.ws' }),
                'zowe.apiml.rest v1.0.0': api({ defaultApi: true }),
                'zowe.apiml.rest v2.0.0': api({ version: '2.0.0' }),
            },
        });
        expect(defaultVersionKey(flagged)).toEqual('zowe.apiml.rest v1.0.0');
        expect(defaultVersionKey(versioned({ apiVersions: [], apis: {} }))).toBeNull();
    });

    it('resolves a missing version to the default document and a valid ?version= to its own document', () => {
        expect(resolveApiVersion(versioned(), null)).toMatchObject({
            key: 'zowe.apiml.rest v1.0.0',
            documentKey: null,
            explicit: false,
            shouldNormalize: false,
        });
        expect(resolveApiVersion(versioned(), 'zowe.apiml.rest v2.0.0')).toMatchObject({
            key: 'zowe.apiml.rest v2.0.0',
            documentKey: 'zowe.apiml.rest v2.0.0',
            explicit: true,
            shouldNormalize: false,
        });
    });

    it('falls back to the default and normalizes the URL when the requested version is not provided', () => {
        expect(resolveApiVersion(versioned(), 'missing v9')).toMatchObject({
            key: 'zowe.apiml.rest v1.0.0',
            documentKey: null,
            explicit: false,
            shouldNormalize: true,
        });
        expect(resolveApiVersion(versioned(), '')).toMatchObject({
            key: 'zowe.apiml.rest v1.0.0',
            shouldNormalize: true,
        });
    });

    it('handles a service without any API version', () => {
        const noVersions = versioned({ apiVersions: [], defaultApiVersion: null, apis: { default: api() } });
        expect(resolveApiVersion(noVersions, null)).toMatchObject({ key: null, documentKey: null, explicit: false });
        expect(defaultComparePair(noVersions)).toBeNull();
    });

    it('offers the two most recent versions as the default comparison pair', () => {
        expect(defaultComparePair(versioned())).toEqual({
            from: 'zowe.apiml.rest v1.0.0',
            to: 'zowe.apiml.rest v2.0.0',
        });
        expect(defaultComparePair(versioned({ apiVersions: ['a v1'], apis: { 'a v1': api() } }))).toBeNull();
    });

    it('resolves a valid distinct comparison pair and flags a URL that lacks the pair', () => {
        const resolved = resolveCompareSelection(versioned(), 'zowe.apiml.ws v1.0.0', 'zowe.apiml.rest v2.0.0');
        expect(resolved).toMatchObject({
            status: 'ready',
            pair: { from: 'zowe.apiml.ws v1.0.0', to: 'zowe.apiml.rest v2.0.0' },
            shouldNormalize: false,
        });

        const fallback = resolveCompareSelection(versioned(), null, null);
        expect(fallback).toMatchObject({
            status: 'ready',
            from: 'zowe.apiml.rest v1.0.0',
            to: 'zowe.apiml.rest v2.0.0',
            shouldNormalize: true,
        });
    });

    it('flags equal comparison selections without producing a pair, keeping the explicit URL values', () => {
        const same = resolveCompareSelection(versioned(), 'zowe.apiml.rest v1.0.0', 'zowe.apiml.rest v1.0.0');
        expect(same).toMatchObject({
            status: 'same',
            from: 'zowe.apiml.rest v1.0.0',
            to: 'zowe.apiml.rest v1.0.0',
            pair: null,
            shouldNormalize: false,
        });
    });

    it('picks a distinct partner when only one side of the comparison is provided', () => {
        const onlyFrom = resolveCompareSelection(versioned(), 'zowe.apiml.rest v2.0.0', null);
        expect(onlyFrom.pair).toEqual({ from: 'zowe.apiml.rest v2.0.0', to: 'zowe.apiml.rest v1.0.0' });
        expect(onlyFrom.shouldNormalize).toBe(true);

        const onlyTo = resolveCompareSelection(versioned(), null, 'zowe.apiml.rest v1.0.0');
        expect(onlyTo.pair).toEqual({ from: 'zowe.apiml.rest v2.0.0', to: 'zowe.apiml.rest v1.0.0' });
        expect(onlyTo.shouldNormalize).toBe(true);

        const unknown = resolveCompareSelection(versioned(), 'missing v9', 'zowe.apiml.ws v1.0.0');
        expect(unknown.pair).toEqual({ from: 'zowe.apiml.rest v1.0.0', to: 'zowe.apiml.ws v1.0.0' });
        expect(unknown.shouldNormalize).toBe(true);
    });

    it('reports services with fewer than two versions as not comparable', () => {
        expect(
            resolveCompareSelection(
                versioned({ apiVersions: ['a v1'], defaultApiVersion: 'a v1', apis: { 'a v1': api() } }),
                null,
                null
            )
        ).toMatchObject({ status: 'single', pair: null });
        expect(
            resolveCompareSelection(versioned({ apiVersions: [], defaultApiVersion: null, apis: {} }), null, null)
        ).toMatchObject({ status: 'none', pair: null });
    });
});
