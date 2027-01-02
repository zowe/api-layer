/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

/** Document title suffix shared by every route (prototype: "<page> · API ML"). */
export const PAGE_TITLE_SUFFIX = 'API Catalog';

/** Accessible page name for a route pathname; unknown paths name the not-found page. */
export function routeTitle(pathname: string): string {
    if (pathname === '/' || pathname === '') {
        return 'Overview';
    }
    if (pathname === '/login') {
        return 'Sign in';
    }
    if (pathname === '/catalog' || pathname === '/dashboard') {
        return 'API Catalog';
    }
    if (pathname.startsWith('/service/')) {
        return pathname.endsWith('/compare') ? 'Compare API versions' : 'Service details';
    }
    if (pathname === '/onboarding') {
        return 'Onboard a new API';
    }
    return 'Page not found';
}

export function documentTitle(pathname: string): string {
    return `${routeTitle(pathname)} · ${PAGE_TITLE_SUFFIX}`;
}
