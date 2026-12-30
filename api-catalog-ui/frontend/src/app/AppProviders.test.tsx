/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { act, screen, waitFor } from '@testing-library/react';
import { useQuery } from '@tanstack/react-query';
import { createQueryClient } from './queryClient';
import { renderWithQueryClient } from './test-utils';

interface TilesPayload {
    containers: { id: string }[];
}

function Tiles({ queryFn }: { queryFn: () => Promise<TilesPayload> }) {
    const query = useQuery<TilesPayload>({ queryKey: ['catalog', 'containers'], queryFn });
    if (query.isError) {
        return <span data-testid="state">error</span>;
    }
    if (!query.data) {
        return <span data-testid="state">loading</span>;
    }
    return <span data-testid="state">{query.data.containers.map((c) => c.id).join(',')}</span>;
}

describe('AppProviders', () => {
    it('provides a query client so children can load server data', async () => {
        const queryFn = jest.fn(() => Promise.resolve({ containers: [{ id: 'c1' }, { id: 'c2' }] }));

        renderWithQueryClient(<Tiles queryFn={queryFn} />);

        expect(await screen.findByText('c1,c2')).toBeTruthy();
        expect(queryFn).toHaveBeenCalledTimes(1);
    });

    it('uses the injected client, including its already cached data', async () => {
        const client = createQueryClient();
        client.setQueryDefaults(['catalog', 'containers'], { staleTime: Infinity });
        client.setQueryData(['catalog', 'containers'], { containers: [{ id: 'from-cache' }] });
        const queryFn = jest.fn(() => Promise.resolve({ containers: [{ id: 'from-network' }] }));

        renderWithQueryClient(<Tiles queryFn={queryFn} />, { client });

        expect(await screen.findByText('from-cache')).toBeTruthy();
        expect(queryFn).not.toHaveBeenCalled();
    });

    it('creates a fresh client per test helper call so cached data never leaks between tests', async () => {
        const first = jest.fn(() => Promise.resolve({ containers: [{ id: 'first' }] }));
        const second = jest.fn(() => Promise.resolve({ containers: [{ id: 'second' }] }));

        const firstRender = renderWithQueryClient(<Tiles queryFn={first} />);
        await screen.findByText('first');
        firstRender.unmount();

        const secondRender = renderWithQueryClient(<Tiles queryFn={second} />);
        expect(await screen.findByText('second')).toBeTruthy();

        expect(first).toHaveBeenCalledTimes(1);
        expect(second).toHaveBeenCalledTimes(1);
        expect(firstRender.client).not.toBe(secondRender.client);
        expect(secondRender.client.getQueryData(['catalog', 'containers'])).toEqual({ containers: [{ id: 'second' }] });
        expect(firstRender.client.getQueryData(['catalog', 'containers'])).toEqual({ containers: [{ id: 'first' }] });
    });

    it('does not retry a failed query automatically', async () => {
        const queryFn = jest.fn(() => Promise.reject(new Error('gateway unavailable')));

        renderWithQueryClient(<Tiles queryFn={queryFn} />);

        await waitFor(() => expect(screen.getByTestId('state').textContent).toEqual('error'));
        expect(queryFn).toHaveBeenCalledTimes(1);
    });

    it('does not refetch when the page becomes visible again', async () => {
        const queryFn = jest.fn(() => Promise.resolve({ containers: [{ id: 'c1' }] }));
        renderWithQueryClient(<Tiles queryFn={queryFn} />);
        await screen.findByText('c1');

        try {
            Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'hidden' });
            await act(async () => {
                window.dispatchEvent(new Event('visibilitychange'));
                await new Promise((resolve) => {
                    setTimeout(resolve, 20);
                });
            });
            Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'visible' });
            await act(async () => {
                window.dispatchEvent(new Event('visibilitychange'));
                await new Promise((resolve) => {
                    setTimeout(resolve, 50);
                });
            });
        } finally {
            Reflect.deleteProperty(document, 'visibilityState');
        }

        expect(queryFn).toHaveBeenCalledTimes(1);
    });
});
