/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { catalogPath } from './routes';

/**
 * Entry behaviour of the two HTML entry points (brief §3 "URL contract"):
 *
 * - The root URL (`/`) always opens the public Overview, with or without a hash fragment, so `/#/`
 *   and `/` show the same page.
 * - The legacy Catalog entry points (`/apicatalog/ui/v1`, trailing slash, `index.html`) keep their
 *   Catalog entry behaviour: with no hash (or a bare `#` / `#/`) they open the Catalog, or the login
 *   page when the visitor is not signed in — never the Overview. With a hash route they behave like
 *   any other hash entry.
 *
 * Returns the target to replace the current history entry with, or null when the hash route applies.
 */
export function legacyEntryRedirect(pathname: string, hash: string): string | null {
    if (pathname === '' || pathname === '/') {
        return null;
    }
    const fragment = hash.startsWith('#') ? hash.slice(1) : hash;
    if (fragment === '' || fragment === '/') {
        return catalogPath();
    }
    return null;
}
