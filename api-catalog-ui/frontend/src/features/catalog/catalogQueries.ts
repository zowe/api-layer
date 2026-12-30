/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { useCallback, useEffect, useMemo, useState, useSyncExternalStore } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import type { QueryClient, QueryFunctionContext, QueryKey, UseQueryResult } from '@tanstack/react-query';
import { fetchContainers, fetchService } from '../../api/catalog';
import type { CatalogContainer, CatalogService } from '../../api/catalog';
import { apiClient } from '../../api/http';
import type { ApiClient } from '../../api/http';
import { createRetryPolicy, dismissRetryToast, notifyRetryToast, readPollingConfig } from './polling';
import type { PollingConfig, RetryListener } from './polling';

/**
 * Effective gateway origin of this page load: the configured gateway URL, otherwise the origin
 * the Catalog is served from. Query keys carry it so two deployments in the same browser never
 * share catalog answers.
 */
export function effectiveGateway(): string {
    const configured = import.meta.env.VITE_GATEWAY_URL as string | undefined;
    if (configured !== undefined && configured !== null && configured !== '') {
        return configured;
    }
    return typeof window === 'undefined' ? '' : window.location.origin;
}

/**
 * Query keys (brief §4 "State and lifecycle"): `[sessionGeneration, gateway, resource, ...]`.
 * The session generation isolates one account from the next; the gateway isolates deployments;
 * the resource and its ids scope the answer.
 */
export const catalogKeys = {
    containers: (generation: number, gateway: string): QueryKey => [generation, gateway, 'containers'],
    service: (generation: number, gateway: string, serviceId: string): QueryKey => [
        generation,
        gateway,
        'service',
        serviceId,
    ],
};

export interface CatalogQuerySettings {
    /** Session generation from the session context; a new value means a new account session. */
    generation: number;
    gateway?: string;
    polling?: PollingConfig;
    client?: ApiClient;
    /** Called for every scheduled retry; defaults to the legacy retry toast. */
    onRetry?: RetryListener;
}

function pollInterval(config: PollingConfig) {
    return (query: { state: { status: string } }): number | false =>
        query.state.status === 'error' ? false : config.period;
}

/**
 * Options of the catalog tile query. Everything is explicit: the retry policy (terminal status
 * codes, ZWEAM104 exception, retry ceiling and linear delay) and the poll interval, which stops
 * once an error surfaces and never polls in a background tab.
 */
export function containersQueryOptions({
    generation,
    gateway = effectiveGateway(),
    polling = readPollingConfig(),
    client = apiClient,
    onRetry = notifyRetryToast,
}: CatalogQuerySettings) {
    const policy = createRetryPolicy(polling, onRetry);
    return {
        queryKey: catalogKeys.containers(generation, gateway),
        queryFn: ({ signal }: QueryFunctionContext) => fetchContainers(client, signal),
        retry: policy.retry,
        retryDelay: policy.retryDelay,
        refetchInterval: pollInterval(polling),
        refetchIntervalInBackground: false,
    };
}

/** Options of the service details query; the same polling rules as the tile query. */
export function serviceQueryOptions(
    serviceId: string,
    {
        generation,
        gateway = effectiveGateway(),
        polling = readPollingConfig(),
        client = apiClient,
        onRetry = notifyRetryToast,
    }: CatalogQuerySettings
) {
    const policy = createRetryPolicy(polling, onRetry);
    return {
        queryKey: catalogKeys.service(generation, gateway, serviceId),
        queryFn: ({ signal }: QueryFunctionContext) => fetchService(serviceId, client, signal),
        retry: policy.retry,
        retryDelay: policy.retryDelay,
        refetchInterval: pollInterval(polling),
        refetchIntervalInBackground: false,
    };
}

/**
 * Coalescing window before a screen starts its requests (the legacy 300 ms debounce). A screen
 * that mounts and unmounts inside the window never starts a request.
 */
export function useDebouncedReady(debounceMs: number): boolean {
    const [ready, setReady] = useState(debounceMs <= 0);
    useEffect(() => {
        if (debounceMs <= 0) {
            setReady(true);
            return undefined;
        }
        setReady(false);
        const timer = setTimeout(() => setReady(true), debounceMs);
        return () => clearTimeout(timer);
    }, [debounceMs]);
    return ready;
}

function useRetryNotice(settled: boolean, stamp: number): void {
    useEffect(() => {
        if (settled) {
            dismissRetryToast();
        }
    }, [settled, stamp]);
}

/** The catalog tiles of the signed-in session, polled with the configured period. */
export function useContainers(settings: CatalogQuerySettings): UseQueryResult<CatalogContainer[], Error> {
    const polling = settings.polling ?? readPollingConfig();
    const ready = useDebouncedReady(polling.debounce);
    const query = useQuery<CatalogContainer[], Error>({
        ...containersQueryOptions({ ...settings, polling }),
        enabled: ready,
    });
    useRetryNotice(query.isSuccess || query.isError, query.dataUpdatedAt);
    return query;
}

/**
 * One service by id, polled while its page is open. Switching to another service (or leaving
 * the page) cancels the in-flight request of the previous id through its abort signal, and the
 * result of a slow response stays under the old key so it can never overwrite the new service.
 */
export function useServiceDetails(
    serviceId: string,
    settings: CatalogQuerySettings
): UseQueryResult<CatalogService, Error> {
    const polling = settings.polling ?? readPollingConfig();
    const gateway = settings.gateway ?? effectiveGateway();
    const ready = useDebouncedReady(polling.debounce);
    const queryClient = useQueryClient();
    const key = useMemo(
        () => catalogKeys.service(settings.generation, gateway, serviceId),
        [settings.generation, gateway, serviceId]
    );

    useEffect(
        () => () => {
            queryClient.cancelQueries({ queryKey: key, exact: true }).catch(() => {});
        },
        [queryClient, key]
    );

    const query = useQuery<CatalogService, Error>({
        ...serviceQueryOptions(serviceId, { ...settings, gateway, polling }),
        enabled: ready && serviceId !== '',
    });
    useRetryNotice(query.isSuccess || query.isError, query.dataUpdatedAt);
    return query;
}

function isContainersKey(key: QueryKey): boolean {
    return key.length === 3 && key[2] === 'containers';
}

/** The most recently updated cached tile list of any session, or null when nothing is cached. */
export function findCachedContainers(queryClient: QueryClient): CatalogContainer[] | null {
    let best: CatalogContainer[] | null = null;
    let bestStamp = -1;
    queryClient
        .getQueryCache()
        .findAll({ predicate: (query) => isContainersKey(query.queryKey) })
        .forEach((query) => {
            const { data } = query.state;
            if (Array.isArray(data) && query.state.dataUpdatedAt > bestStamp) {
                best = data as CatalogContainer[];
                bestStamp = query.state.dataUpdatedAt;
            }
        });
    return best;
}

function docLinkOf(containers: CatalogContainer[] | null): string | null {
    const raw = containers?.[0]?.customStyleConfig?.docLink;
    if (typeof raw !== 'string') {
        return null;
    }
    const parts = raw.split('|');
    return parts.length === 2 && parts[0] !== '' && parts[1] !== '' ? raw : null;
}

function useCachedContainersSnapshot<T>(select: (containers: CatalogContainer[] | null) => T, fallback: T): T {
    const queryClient = useQueryClient();
    const subscribe = useCallback(
        (onChange: () => void) => queryClient.getQueryCache().subscribe(() => onChange()),
        [queryClient]
    );
    const getSnapshot = useCallback(() => {
        const containers = findCachedContainers(queryClient);
        return containers === null ? fallback : select(containers);
    }, [queryClient, select, fallback]);
    return useSyncExternalStore(subscribe, getSnapshot, getSnapshot);
}

function selectDocLink(containers: CatalogContainer[] | null): string | null {
    return docLinkOf(containers);
}

/**
 * The configured custom documentation link (`customStyleConfig.docLink`, `label|url`) as the
 * catalog header shows it. It is read from the cached catalog tiles of the signed-in session —
 * no request is started here, so an anonymous page load never fetches protected data.
 */
export function useCatalogDocLink(): [string, string] | null {
    const snapshot = useCachedContainersSnapshot<string | null>(selectDocLink, null);
    if (snapshot === null) {
        return null;
    }
    const [label, url] = snapshot.split('|');
    return [label, url];
}

const NO_CONTAINERS: CatalogContainer[] = [];

function selectContainers(containers: CatalogContainer[] | null): CatalogContainer[] {
    return containers ?? NO_CONTAINERS;
}

/**
 * Cached catalog tiles for screens that only read the configuration (the onboarding wizard's
 * tile choices). It never starts a request; an empty list means "nothing loaded yet".
 */
export function useCachedContainerTiles(): CatalogContainer[] {
    return useCachedContainersSnapshot<CatalogContainer[]>(selectContainers, NO_CONTAINERS);
}
