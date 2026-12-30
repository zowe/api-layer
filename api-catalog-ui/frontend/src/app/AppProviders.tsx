/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { QueryClientProvider } from '@tanstack/react-query';
import type { QueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import type { ReactNode } from 'react';
import { createQueryClient } from './queryClient';

export interface AppProvidersProps {
    /** Injected client; a fresh application client is created when omitted. */
    client?: QueryClient;
    children: ReactNode;
}

/**
 * Application-level data providers. During the migration this wraps the existing Redux
 * provider (see `src/index.jsx`); the legacy providers stay alive until their consumers
 * are migrated to TanStack Query.
 */
export function AppProviders({ client, children }: AppProvidersProps) {
    const [fallbackClient] = useState(createQueryClient);
    return <QueryClientProvider client={client ?? fallbackClient}>{children}</QueryClientProvider>;
}
