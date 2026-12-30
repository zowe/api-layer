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
import type { UseQueryResult } from '@tanstack/react-query';
import { fetchOverview } from '../../api/overview';
import type { CatalogOverview } from '../../api/overview';

/**
 * Query key of the public overview. The overview is not user-scoped: it is the same public reading for
 * every session, so neither the session generation nor a user id belongs in the key. No retry here —
 * the failure state is shown with an explicit refresh action instead of hidden behind retries.
 */
export const overviewQueryKey = ['overview'] as const;

export function useOverview(): UseQueryResult<CatalogOverview> {
    return useQuery<CatalogOverview>({
        queryKey: overviewQueryKey,
        queryFn: ({ signal }) => fetchOverview(undefined, signal),
        staleTime: 0,
    });
}
