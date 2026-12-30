/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { createRoot } from 'react-dom/client';
import { HashRouter } from 'react-router';
import { AppProviders } from './AppProviders';
import { AppShell } from './AppShell';
import { clearLegacyCatalogPersistence } from './legacyPersistence';

/**
 * Starts the application in `container`: anything the retired Redux store persisted in this tab is
 * removed first, then the shell renders inside the query provider and the hash router.
 */
export function startApp(container: HTMLElement): void {
    clearLegacyCatalogPersistence();
    createRoot(container).render(
        <AppProviders>
            <HashRouter>
                <AppShell />
            </HashRouter>
        </AppProviders>
    );
}
