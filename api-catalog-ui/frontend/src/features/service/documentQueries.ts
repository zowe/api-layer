/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { useQuery } from '@tanstack/react-query';
import type { QueryFunctionContext, QueryKey, UseQueryResult } from '@tanstack/react-query';
import { fetchApiDiff, fetchApiDocument } from '../../api/apidoc';
import { apiClient } from '../../api/http';
import type { ApiClient } from '../../api/http';
import { effectiveGateway } from '../catalog/catalogQueries';

/**
 * Query keys of the developer-tools contracts (brief §4 "State and lifecycle"):
 * `[sessionGeneration, gateway, resource, serviceId, ...]`. The API key is part of the key, so a
 * response for one selection can never be read as the answer for another one.
 */
export const documentKeys = {
    apiDoc: (generation: number, gateway: string, serviceId: string, apiKey: string | null): QueryKey => [
        generation,
        gateway,
        'apidoc',
        serviceId,
        apiKey ?? '',
    ],
    apiDiff: (generation: number, gateway: string, serviceId: string, fromKey: string, toKey: string): QueryKey => [
        generation,
        gateway,
        'diff',
        serviceId,
        fromKey,
        toKey,
    ],
};

export interface DocumentQuerySettings {
    /** Session generation from the session context; a new value means a new account session. */
    generation: number;
    gateway?: string;
    client?: ApiClient;
}

/**
 * Options of the API document query. One fetch owner per document: `apiKey` null asks the default
 * document endpoint; a key asks that exact API. No retry is hidden behind the error state; the
 * screen offers an explicit retry.
 */
export function apiDocumentQueryOptions(
    serviceId: string,
    apiKey: string | null,
    { generation, gateway = effectiveGateway(), client = apiClient }: DocumentQuerySettings
): {
    queryKey: QueryKey;
    queryFn: (context: QueryFunctionContext) => Promise<Record<string, unknown>>;
    retry: boolean;
} {
    return {
        queryKey: documentKeys.apiDoc(generation, gateway, serviceId, apiKey),
        queryFn: ({ signal }: QueryFunctionContext) => fetchApiDocument(serviceId, apiKey, client, signal),
        retry: false,
    };
}

export function useApiDocument(
    serviceId: string,
    apiKey: string | null,
    settings: DocumentQuerySettings
): UseQueryResult<Record<string, unknown>, Error> {
    return useQuery<Record<string, unknown>, Error>({
        ...apiDocumentQueryOptions(serviceId, apiKey, settings),
        enabled: serviceId !== '',
    });
}

/** Options of the version comparison query; `fromKey` and `toKey` are already validated keys. */
export function apiDiffQueryOptions(
    serviceId: string,
    fromKey: string,
    toKey: string,
    { generation, gateway = effectiveGateway(), client = apiClient }: DocumentQuerySettings
): {
    queryKey: QueryKey;
    queryFn: (context: QueryFunctionContext) => Promise<string>;
    retry: boolean;
} {
    return {
        queryKey: documentKeys.apiDiff(generation, gateway, serviceId, fromKey, toKey),
        queryFn: ({ signal }: QueryFunctionContext) => fetchApiDiff(serviceId, fromKey, toKey, client, signal),
        retry: false,
    };
}

export function useApiDiff(
    serviceId: string,
    fromKey: string | null,
    toKey: string | null,
    settings: DocumentQuerySettings
): UseQueryResult<string, Error> {
    const distinct = fromKey !== null && toKey !== null && fromKey !== toKey;
    return useQuery<string, Error>({
        ...apiDiffQueryOptions(serviceId, fromKey ?? '', toKey ?? '', settings),
        enabled: serviceId !== '' && distinct,
    });
}
