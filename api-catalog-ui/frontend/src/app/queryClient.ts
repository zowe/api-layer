/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { QueryClient } from '@tanstack/react-query';

/**
 * Create the application query client (TanStack Query, brief §4 "State and lifecycle").
 *
 * Defaults are deliberately conservative while Redux still owns the existing screens:
 * - no automatic retry: the polling rules (30 s, retry ceiling, 401/403/500 stop rules,
 *   ZWEAM104 exception) belong to each query's explicit options, not to a global guess;
 * - no refetch on window focus or reconnect: no duplicate background refetches;
 * - staleTime 0: server data is revalidated whenever a query mounts or becomes active.
 *
 * A fresh instance is created per app mount and per test (never shared between tests),
 * so cached server data and request state cannot leak from one test to the next.
 */
export function createQueryClient(): QueryClient {
    return new QueryClient({
        defaultOptions: {
            queries: {
                staleTime: 0,
                retry: false,
                refetchOnWindowFocus: false,
                refetchOnReconnect: false,
            },
            mutations: {
                retry: false,
            },
        },
    });
}
