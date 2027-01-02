/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { render } from '@testing-library/react';
import type { RenderOptions, RenderResult } from '@testing-library/react';
import type { QueryClient } from '@tanstack/react-query';
import type { ReactElement, ReactNode } from 'react';
import { AppProviders } from './AppProviders';
import { createQueryClient } from './queryClient';

/** Fresh query client with the application defaults; never share it between tests. */
export function createTestQueryClient(): QueryClient {
    return createQueryClient();
}

export interface RenderWithQueryClientResult extends RenderResult {
    client: QueryClient;
}

/**
 * Render `ui` inside the application providers with a fresh query client per call, so one
 * test's cached server data can never satisfy another test's query.
 */
export function renderWithQueryClient(
    ui: ReactElement,
    {
        client = createTestQueryClient(),
        ...renderOptions
    }: { client?: QueryClient } & Omit<RenderOptions, 'wrapper'> = {}
): RenderWithQueryClientResult {
    function QueryWrapper({ children }: { children: ReactNode }) {
        return <AppProviders client={client}>{children}</AppProviders>;
    }

    const result = render(ui, { wrapper: QueryWrapper, ...renderOptions });
    return { client, ...result };
}
