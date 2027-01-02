/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { catalogPath } from '../../app/routes';

/**
 * Where a sign-in lands when it did not start from a protected page: the Catalog.
 */
export const DEFAULT_DESTINATION = catalogPath();

/**
 * Session-storage key holding the internal destination across a full-page round trip (OIDC through the
 * Gateway, which loses the in-memory router location). Only an already validated internal path is stored.
 */
export const DESTINATION_STORAGE_KEY = 'apiml.session.destination';

/**
 * Protected route prefixes a sign-in may return to. An allowlist, not a shape check: a destination is
 * only restored when it names a page of this application, so a link such as
 * `/#/login?from=https://evil.example` or a crafted history state can never redirect off-site.
 */
const ALLOWED_DESTINATIONS: readonly string[] = ['/catalog', '/service/', '/onboarding'];

function isAllowedPath(path: string): boolean {
    return ALLOWED_DESTINATIONS.some((allowed) =>
        allowed.endsWith('/') ? path.startsWith(allowed) && path.length > allowed.length : path === allowed
    );
}

/**
 * True for a path that is an internal protected destination: starts with a single `/`, contains no
 * protocol, backslash or whitespace, and points inside the allowlisted protected routes. Query values
 * are allowed; fragments are not (the fragment is the router location).
 */
export function isInternalDestination(value: unknown): value is string {
    if (typeof value !== 'string') {
        return false;
    }
    if (value.length === 0 || value.length > 2048) {
        return false;
    }
    if (!value.startsWith('/') || value.startsWith('//')) {
        return false;
    }
    if (/[\s\\#]/.test(value)) {
        return false;
    }
    const [path] = value.split('?', 1);
    return isAllowedPath(path);
}

function storage(): Storage | null {
    try {
        return window.sessionStorage;
    } catch {
        return null;
    }
}

/**
 * Remember the destination across a full-page redirect. Idempotent: safe to call in render paths and
 * repeated calls with the same destination store the same value.
 */
export function rememberDestination(destination: unknown): void {
    if (!isInternalDestination(destination)) {
        return;
    }
    try {
        storage()?.setItem(DESTINATION_STORAGE_KEY, destination);
    } catch {
        // Storage unavailable (private mode, quota): the in-memory router state still carries the destination.
    }
}

/** Read the remembered destination, leaving it for the navigation that lands on it (null when there is none or it is not internal). */
export function peekDestination(): string | null {
    let value: string | null = null;
    try {
        value = storage()?.getItem(DESTINATION_STORAGE_KEY) ?? null;
    } catch {
        value = null;
    }
    if (!isInternalDestination(value)) {
        return null;
    }
    return value;
}

export function clearDestination(): void {
    try {
        storage()?.removeItem(DESTINATION_STORAGE_KEY);
    } catch {
        // storage unavailable: nothing was stored
    }
}

/**
 * Forget the remembered destination once the visitor has arrived at it, so a later visit to Overview
 * does not redirect again. Reading a destination is not arriving: a page load that only decided to
 * navigate (a login page replaced before the visitor signed in, a navigation superseded by another
 * page load) leaves the entry for the page load that lands on it.
 */
export function clearDestinationAt(location: string): void {
    if (peekDestination() !== location) {
        return;
    }
    clearDestination();
}

/**
 * Destination of a sign-in from the login page. The protected route that sent the visitor to the login
 * page is the newest intent and wins; a remembered destination it supersedes is forgotten instead of
 * being left behind for a later visit to the Overview.
 */
export function signInDestination(from: unknown): string {
    if (isInternalDestination(from)) {
        clearDestination();
        return from;
    }
    return peekDestination() ?? DEFAULT_DESTINATION;
}
