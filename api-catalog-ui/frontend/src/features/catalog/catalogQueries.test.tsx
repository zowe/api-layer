/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { act, renderHook, waitFor } from '@testing-library/react';
import type { ReactNode } from 'react';
import { AppProviders } from '../../app/AppProviders';
import { createTestQueryClient } from '../../app/test-utils';
import { ApiClient } from '../../api/http';
import { ApiError } from '../../api/errors';
import type { PollingConfig } from './polling';
import {
    catalogKeys,
    containersQueryOptions,
    effectiveGateway,
    findCachedContainers,
    serviceQueryOptions,
    useCachedContainerTiles,
    useCatalogDocLink,
    useContainers,
    useServiceDetails,
} from './catalogQueries';

const SETTINGS: PollingConfig = { period: 1000, debounce: 100, maxRetries: 2, scalingDuration: 50 };
const FAST = { ...SETTINGS, debounce: 0 };

function jsonResponse(body: unknown, status = 200): Response {
    return {
        ok: status >= 200 && status < 300,
        status,
        statusText: '',
        headers: { get: () => 'application/json' },
        text: () => Promise.resolve(body === undefined ? '' : JSON.stringify(body)),
    } as unknown as Response;
}

function deferredResponse() {
    let resolve: (response: Response) => void = () => {};
    const promise = new Promise<Response>((done) => {
        resolve = done;
    });
    return { promise, resolve };
}

function containersPayload() {
    return [
        {
            id: 'static',
            title: 'Static API Services',
            services: [
                { serviceId: 'zosmf', title: 'z/OSMF', status: 'UP' },
                { serviceId: 'apicatalog', title: 'API Catalog', status: 'DOWN' },
            ],
        },
    ];
}

function servicePayload(serviceId: string) {
    return { serviceId, title: `Service ${serviceId}`, status: 'UP', apis: {} };
}

function apiErrorBody(messageNumber: string, messageContent = 'error') {
    return { messages: [{ messageNumber, messageContent, messageType: 'ERROR' }] };
}

interface Harness {
    fetchImpl: jest.Mock;
    client: ApiClient;
    calls: string[];
}

function harness(handler: (call: number, url: string, init: RequestInit) => Promise<Response>): Harness {
    const calls: string[] = [];
    const fetchImpl = jest.fn((url: string, init: RequestInit) => {
        calls.push(`${init.method ?? 'GET'} ${url}`);
        return handler(calls.length, url, init);
    });
    return {
        fetchImpl,
        client: new ApiClient({ fetchImpl: fetchImpl as unknown as typeof fetch, baseUrl: () => 'https://gw/api' }),
        calls,
    };
}

function wrapper({ children }: { children: ReactNode }) {
    return <AppProviders client={createTestQueryClient()}>{children}</AppProviders>;
}

async function flush(ms = 0): Promise<void> {
    await act(async () => {
        await jest.advanceTimersByTimeAsync(ms);
    });
}

describe('catalog query keys', () => {
    it('scopes keys by session generation, gateway and resource id', () => {
        expect(catalogKeys.containers(3, 'https://gw.example')).toEqual([3, 'https://gw.example', 'containers']);
        expect(catalogKeys.service(3, 'https://gw.example', 'apicatalog')).toEqual([
            3,
            'https://gw.example',
            'service',
            'apicatalog',
        ]);
        expect(catalogKeys.service(4, 'https://gw.example', 'apicatalog')).not.toEqual(
            catalogKeys.service(3, 'https://gw.example', 'apicatalog')
        );
    });

    it('resolves the effective gateway from the build environment, otherwise from the page origin', () => {
        const original = import.meta.env.VITE_GATEWAY_URL;
        try {
            import.meta.env.VITE_GATEWAY_URL = 'https://gw.example';
            expect(effectiveGateway()).toEqual('https://gw.example');
            import.meta.env.VITE_GATEWAY_URL = '';
            expect(effectiveGateway()).toEqual(window.location.origin);
        } finally {
            import.meta.env.VITE_GATEWAY_URL = original;
        }
    });
});

describe('catalog query options', () => {
    const polling = { period: 30000, debounce: 300, maxRetries: 10, scalingDuration: 1000 };

    it('polls every configured period and never in a background tab', () => {
        const options = containersQueryOptions({ generation: 1, gateway: 'gw', polling });
        expect(options.queryKey).toEqual([1, 'gw', 'containers']);
        expect(options.refetchIntervalInBackground).toBe(false);
        expect(typeof options.refetchInterval).toBe('function');
        const interval = options.refetchInterval as (query: { state: { status: string } }) => number | false;
        expect(interval({ state: { status: 'success' } })).toEqual(30000);
        expect(interval({ state: { status: 'pending' } })).toEqual(30000);
        // Once an error surfaces the poll stops instead of hammering the server.
        expect(interval({ state: { status: 'error' } })).toBe(false);
    });

    it('carries the retry ceiling and the linear delay on both catalog queries', () => {
        const containers = containersQueryOptions({ generation: 1, gateway: 'gw', polling });
        const service = serviceQueryOptions('apicatalog', { generation: 1, gateway: 'gw', polling });
        expect((containers.retryDelay as (attempt: number) => number)(0)).toEqual(1000);
        expect((containers.retryDelay as (attempt: number) => number)(2)).toEqual(3000);
        expect((service.retryDelay as (attempt: number) => number)(1)).toEqual(2000);
        expect(service.queryKey).toEqual([1, 'gw', 'service', 'apicatalog']);
    });
});

describe('containers polling with fake timers', () => {
    beforeEach(() => {
        jest.useFakeTimers({ doNotFake: ['performance'] });
    });

    afterEach(() => {
        jest.useRealTimers();
    });

    it('waits for the debounce window before the first request', async () => {
        const response = deferredResponse();
        const { client, fetchImpl } = harness(() => response.promise);
        const { result } = renderHook(
            () => useContainers({ generation: 1, gateway: 'gw', polling: SETTINGS, client }),
            {
                wrapper,
            }
        );

        expect(result.current.isPending).toBe(true);
        await flush(99);
        expect(fetchImpl).not.toHaveBeenCalled();

        await flush(1);
        expect(fetchImpl).toHaveBeenCalledTimes(1);
        expect(fetchImpl.mock.calls[0][0]).toEqual('https://gw/api/containers');
    });

    it('polls again only after the configured period once the data arrived', async () => {
        const { client, fetchImpl } = harness(() => Promise.resolve(jsonResponse(containersPayload())));
        const { result } = renderHook(
            () => useContainers({ generation: 1, gateway: 'gw', polling: SETTINGS, client, onRetry: jest.fn() }),
            { wrapper }
        );

        await flush(100);
        expect(fetchImpl).toHaveBeenCalledTimes(1);
        await flush(0);
        expect(result.current.data).toHaveLength(1);

        await flush(999);
        expect(fetchImpl).toHaveBeenCalledTimes(1);
        await flush(1);
        expect(fetchImpl).toHaveBeenCalledTimes(2);
    });

    it('never overlaps polls while a request is still in flight', async () => {
        const first = deferredResponse();
        const second = deferredResponse();
        let call = 0;
        const { client, fetchImpl } = harness(() => {
            call += 1;
            return call === 1 ? first.promise : second.promise;
        });
        const { result } = renderHook(
            () => useContainers({ generation: 1, gateway: 'gw', polling: SETTINGS, client, onRetry: jest.fn() }),
            { wrapper }
        );

        await flush(100);
        expect(fetchImpl).toHaveBeenCalledTimes(1);
        // Several periods pass while the first request is unanswered: no second request starts.
        await flush(5000);
        expect(fetchImpl).toHaveBeenCalledTimes(1);

        await act(async () => {
            first.resolve(jsonResponse(containersPayload()));
            await jest.advanceTimersByTimeAsync(0);
        });
        await flush(0);
        expect(result.current.data).toHaveLength(1);
        expect(fetchImpl).toHaveBeenCalledTimes(1);

        await flush(1000);
        expect(fetchImpl).toHaveBeenCalledTimes(2);
    });

    it('stops polling when the screen unmounts', async () => {
        const { client, fetchImpl } = harness(() => Promise.resolve(jsonResponse(containersPayload())));
        const { unmount } = renderHook(
            () => useContainers({ generation: 1, gateway: 'gw', polling: SETTINGS, client, onRetry: jest.fn() }),
            { wrapper }
        );

        await flush(100);
        await flush(0);
        expect(fetchImpl).toHaveBeenCalledTimes(1);
        unmount();
        await flush(10000);
        expect(fetchImpl).toHaveBeenCalledTimes(1);
    });

    it.each([
        [401, apiErrorBody('ZWEAS101E', 'Unauthorized')],
        [403, apiErrorBody('ZWEAS102E', 'Forbidden')],
        [500, apiErrorBody('ZWEAM101E', 'Server error')],
    ])('stops polling without retrying on a %s response', async (status, body) => {
        const onRetry = jest.fn();
        const { client, fetchImpl } = harness(() => Promise.resolve(jsonResponse(body, status)));
        const { result } = renderHook(
            () => useContainers({ generation: 1, gateway: 'gw', polling: SETTINGS, client, onRetry }),
            { wrapper }
        );

        await flush(100);
        await flush(0);
        expect(fetchImpl).toHaveBeenCalledTimes(1);
        expect(onRetry).not.toHaveBeenCalled();
        expect(result.current.isError).toBe(true);
        expect((result.current.error as ApiError).status).toEqual(status);

        await flush(5000);
        expect(fetchImpl).toHaveBeenCalledTimes(1);
    });

    it('retries the ZWEAM104 message even on a 500 and follows the linear delay', async () => {
        const onRetry = jest.fn();
        const { client, fetchImpl } = harness(() =>
            Promise.resolve(jsonResponse(apiErrorBody('ZWEAM104', 'The service registry is updating'), 500))
        );
        const { result } = renderHook(
            () => useContainers({ generation: 1, gateway: 'gw', polling: SETTINGS, client, onRetry }),
            { wrapper }
        );

        await flush(100);
        await flush(0);
        expect(fetchImpl).toHaveBeenCalledTimes(1);

        await flush(49);
        expect(fetchImpl).toHaveBeenCalledTimes(1);
        await flush(1);
        expect(fetchImpl).toHaveBeenCalledTimes(2);

        await flush(99);
        expect(fetchImpl).toHaveBeenCalledTimes(2);
        await flush(1);
        expect(fetchImpl).toHaveBeenCalledTimes(3);

        await flush(0);
        await flush(200);
        expect(result.current.isError).toBe(true);
        expect((result.current.error as ApiError).messageNumber).toEqual('ZWEAM104');

        // The retry ceiling is reached: the poll stops.
        await flush(10000);
        expect(fetchImpl).toHaveBeenCalledTimes(3);
        expect(onRetry.mock.calls).toEqual([
            [1, 2],
            [2, 2],
        ]);
    });

    it('gives up after the retry ceiling on a transient failure and stops polling', async () => {
        const onRetry = jest.fn();
        const polling = { ...SETTINGS, maxRetries: 1 };
        const { client, fetchImpl } = harness(() => Promise.resolve(jsonResponse(apiErrorBody('ZWEAM101E'), 503)));
        const { result } = renderHook(() => useContainers({ generation: 1, gateway: 'gw', polling, client, onRetry }), {
            wrapper,
        });

        await flush(100);
        await flush(0);
        expect(fetchImpl).toHaveBeenCalledTimes(1);
        await flush(50);
        expect(fetchImpl).toHaveBeenCalledTimes(2);
        expect(onRetry).toHaveBeenCalledWith(1, 1);

        await flush(0);
        await flush(200);
        expect(result.current.isError).toBe(true);
        expect((result.current.error as ApiError).status).toEqual(503);

        await flush(10000);
        expect(fetchImpl).toHaveBeenCalledTimes(2);
    });

    it('keeps the cached list of a failed background refresh and stops the poll', async () => {
        let call = 0;
        const { client, fetchImpl } = harness(() => {
            call += 1;
            return call === 1
                ? Promise.resolve(jsonResponse(containersPayload()))
                : Promise.resolve(jsonResponse(apiErrorBody('ZWEAS102E'), 403));
        });
        const { result } = renderHook(
            () => useContainers({ generation: 1, gateway: 'gw', polling: SETTINGS, client, onRetry: jest.fn() }),
            { wrapper }
        );

        await flush(100);
        await flush(0);
        expect(result.current.data).toHaveLength(1);

        await flush(1000);
        await flush(0);
        await flush(200);
        expect(result.current.isError).toBe(true);
        expect(result.current.data).toHaveLength(1);

        await flush(10000);
        expect(fetchImpl).toHaveBeenCalledTimes(2);
    });

    it('loads again when the session generation changes', async () => {
        const { client, fetchImpl } = harness(() => Promise.resolve(jsonResponse(containersPayload())));
        const { rerender, result } = renderHook(
            ({ generation }: { generation: number }) =>
                useContainers({ generation, gateway: 'gw', polling: FAST, client, onRetry: jest.fn() }),
            { wrapper, initialProps: { generation: 1 } }
        );

        await flush(0);
        await flush(0);
        expect(fetchImpl).toHaveBeenCalledTimes(1);
        expect(result.current.data).toHaveLength(1);

        rerender({ generation: 2 });
        await flush(0);
        await flush(0);
        expect(fetchImpl).toHaveBeenCalledTimes(2);
    });
});

describe('service details query with fake timers', () => {
    beforeEach(() => {
        jest.useFakeTimers({ doNotFake: ['performance'] });
    });

    afterEach(() => {
        jest.useRealTimers();
    });

    it('polls the service and stops on a 404 without retrying', async () => {
        const onRetry = jest.fn();
        const { client, fetchImpl } = harness(() => Promise.resolve(jsonResponse({ messages: [] }, 404)));
        const { result } = renderHook(
            () => useServiceDetails('missing', { generation: 1, gateway: 'gw', polling: SETTINGS, client, onRetry }),
            { wrapper }
        );

        await flush(100);
        await flush(0);
        expect(fetchImpl).toHaveBeenCalledTimes(1);
        expect(fetchImpl.mock.calls[0][0]).toEqual('https://gw/api/services/missing');
        expect(result.current.isError).toBe(true);
        expect((result.current.error as ApiError).status).toEqual(404);
        expect(onRetry).not.toHaveBeenCalled();

        await flush(5000);
        expect(fetchImpl).toHaveBeenCalledTimes(1);
    });

    it('polls loaded details every period', async () => {
        const { client, fetchImpl } = harness(() => Promise.resolve(jsonResponse(servicePayload('apicatalog'))));
        const { result } = renderHook(
            () =>
                useServiceDetails('apicatalog', {
                    generation: 1,
                    gateway: 'gw',
                    polling: SETTINGS,
                    client,
                    onRetry: jest.fn(),
                }),
            { wrapper }
        );

        await flush(100);
        await flush(0);
        expect(result.current.data?.serviceId).toEqual('apicatalog');
        expect(fetchImpl).toHaveBeenCalledTimes(1);

        await flush(1000);
        expect(fetchImpl).toHaveBeenCalledTimes(2);
    });

    it('aborts the request of the previous service on switch and ignores its late result', async () => {
        const first = deferredResponse();
        const second = deferredResponse();
        const signals: AbortSignal[] = [];
        const { client, fetchImpl } = harness((_call, url, init) => {
            signals.push(init.signal as AbortSignal);
            return url.endsWith('/alpha') ? first.promise : second.promise;
        });
        const { rerender, result } = renderHook(
            ({ serviceId }: { serviceId: string }) =>
                useServiceDetails(serviceId, {
                    generation: 1,
                    gateway: 'gw',
                    polling: FAST,
                    client,
                    onRetry: jest.fn(),
                }),
            { wrapper, initialProps: { serviceId: 'alpha' } }
        );

        await flush(0);
        await flush(0);
        expect(fetchImpl).toHaveBeenCalledTimes(1);

        rerender({ serviceId: 'beta' });
        await flush(0);
        await flush(0);
        expect(fetchImpl).toHaveBeenCalledTimes(2);
        expect(signals[0].aborted).toBe(true);
        expect(signals[1].aborted).toBe(false);

        await act(async () => {
            second.resolve(jsonResponse(servicePayload('beta')));
            await jest.advanceTimersByTimeAsync(0);
        });
        await flush(0);
        expect(result.current.data?.serviceId).toEqual('beta');

        // The slow answer of the previous service arrives late and must not replace the new one.
        await act(async () => {
            first.resolve(jsonResponse(servicePayload('alpha')));
            await jest.advanceTimersByTimeAsync(0);
        });
        await flush(0);
        expect(result.current.data?.serviceId).toEqual('beta');
    });

    it('cancels an in-flight request when the details page unmounts', async () => {
        const pending = deferredResponse();
        const signals: AbortSignal[] = [];
        const { client } = harness((_call, _url, init) => {
            signals.push(init.signal as AbortSignal);
            return pending.promise;
        });
        const { unmount } = renderHook(
            () =>
                useServiceDetails('apicatalog', {
                    generation: 1,
                    gateway: 'gw',
                    polling: FAST,
                    client,
                    onRetry: jest.fn(),
                }),
            { wrapper }
        );

        await flush(0);
        await flush(0);
        expect(signals[0].aborted).toBe(false);
        unmount();
        expect(signals[0].aborted).toBe(true);
        await act(async () => {
            pending.resolve(jsonResponse(servicePayload('apicatalog')));
            await jest.advanceTimersByTimeAsync(0);
        });
    });
});

describe('cached catalog configuration', () => {
    it('finds the container tiles cached by any session generation', () => {
        const client = createTestQueryClient();
        expect(findCachedContainers(client)).toBeNull();
        client.setQueryData([2, 'gw', 'containers'], containersPayload());
        expect(findCachedContainers(client)).toHaveLength(1);
        client.setQueryData([2, 'gw', 'service', 'apicatalog'], servicePayload('apicatalog'));
        expect(findCachedContainers(client)).toEqual(containersPayload());
    });

    it('exposes the configured documentation link from the cached tiles, without any request', () => {
        const client = createTestQueryClient();
        const fetchSpy = jest.fn();
        global.fetch = fetchSpy as unknown as typeof fetch;
        client.setQueryData(
            [1, 'gw', 'containers'],
            [
                {
                    id: 'static',
                    title: 'Static',
                    services: [],
                    customStyleConfig: { docLink: 'Internal Docs|https://docs.internal.example/guide' },
                },
            ]
        );

        const { result } = renderHook(() => useCatalogDocLink(), {
            wrapper: ({ children }: { children: ReactNode }) => <AppProviders client={client}>{children}</AppProviders>,
        });

        expect(result.current).toEqual(['Internal Docs', 'https://docs.internal.example/guide']);
        expect(fetchSpy).not.toHaveBeenCalled();
    });

    it('returns no documentation link when the configuration is absent or malformed', () => {
        const client = createTestQueryClient();
        const view = renderHook(() => useCatalogDocLink(), {
            wrapper: ({ children }: { children: ReactNode }) => <AppProviders client={client}>{children}</AppProviders>,
        });
        expect(view.result.current).toBeNull();

        act(() => {
            client.setQueryData(
                [1, 'gw', 'containers'],
                [{ id: 'static', title: 'Static', services: [], customStyleConfig: { docLink: 'no-separator' } }]
            );
        });
        expect(view.result.current).toBeNull();
    });

    it('gives the wizard the cached tiles or an empty list', () => {
        const client = createTestQueryClient();
        const view = renderHook(() => useCachedContainerTiles(), {
            wrapper: ({ children }: { children: ReactNode }) => <AppProviders client={client}>{children}</AppProviders>,
        });
        expect(view.result.current).toEqual([]);

        act(() => {
            client.setQueryData([1, 'gw', 'containers'], containersPayload());
        });
        expect(view.result.current).toHaveLength(1);
    });
});

describe('waiting for data', () => {
    it('resolves the containers without fake timers using the configured debounce', async () => {
        const { client } = harness(() => Promise.resolve(jsonResponse(containersPayload())));
        const { result } = renderHook(
            () => useContainers({ generation: 1, gateway: 'gw', polling: SETTINGS, client, onRetry: jest.fn() }),
            { wrapper }
        );
        await waitFor(() => expect(result.current.data).toHaveLength(1));
    });
});
