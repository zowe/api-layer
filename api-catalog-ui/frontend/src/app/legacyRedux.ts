/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { useCallback, useContext, useRef, useSyncExternalStore } from 'react';
import { ReactReduxContext } from 'react-redux';
import userConstants from '../constants/user-constants';

/**
 * Temporary adapters between the session context (the owner of the signed-in user) and the Redux
 * screens that are still mounted during the migration (Dashboard, DetailPage). They exist only until
 * those screens move to Query and the session context in M3; remove them with the Redux store.
 */

type LegacySync = (userId: string | null, options?: { showUpdatePassSuccess?: boolean }) => void;

/**
 * Keep the legacy `authenticationReducer` readable for the Redux-owned screens: the Dashboard checks
 * `authentication.user` before rendering and shows the password-change toast from
 * `authentication.showUpdatePassSuccess`. Works with or without a Redux provider (tests of the shell
 * alone need no store); dispatching is skipped when no store is mounted.
 */
export function useLegacyAuthSync(): LegacySync {
    const redux = useContext(ReactReduxContext);
    const store = redux?.store;
    const lastUserRef = useRef<string | null | undefined>(undefined);

    return useCallback<LegacySync>(
        (userId, options) => {
            if (!store) {
                return;
            }
            const showUpdatePassSuccess = Boolean(options?.showUpdatePassSuccess);
            if (lastUserRef.current === userId && !showUpdatePassSuccess) {
                return;
            }
            lastUserRef.current = userId;
            if (userId === null) {
                store.dispatch({ type: userConstants.USERS_LOGOUT_SUCCESS });
            } else {
                store.dispatch({ type: userConstants.USERS_LOGIN_SUCCESS, user: userId, showUpdatePassSuccess });
            }
        },
        [store]
    );
}

export function readDocLink(state: unknown): [string, string] | null {
    const tiles = (state as { tilesReducer?: { tiles?: unknown } } | undefined)?.tilesReducer?.tiles;
    if (!Array.isArray(tiles) || tiles.length === 0) {
        return null;
    }
    const raw = (tiles[0] as { customStyleConfig?: { docLink?: unknown } } | undefined)?.customStyleConfig?.docLink;
    if (typeof raw !== 'string') {
        return null;
    }
    const parts = raw.split('|');
    if (parts.length !== 2 || parts[0] === '' || parts[1] === '') {
        return null;
    }
    return [parts[0], parts[1]];
}

function noopSubscribe(): () => void {
    return () => {};
}

/**
 * The configured custom documentation link (`customStyleConfig.docLink`, label|url) as the Catalog
 * header showed it. It is still produced by the Redux catalog configuration until M3 owns that
 * configuration in Query; reading it here keeps the header unchanged for users.
 */
export function useLegacyDocLink(): [string, string] | null {
    const redux = useContext(ReactReduxContext);
    const store = redux?.store;
    const getSnapshot = useCallback(() => {
        const link = readDocLink(store?.getState());
        return link === null ? null : link.join('|');
    }, [store]);
    const snapshot = useSyncExternalStore(store ? store.subscribe : noopSubscribe, getSnapshot, getSnapshot);
    if (snapshot === null) {
        return null;
    }
    const [label, url] = snapshot.split('|');
    return [label, url];
}

/**
 * True once the Redux-owned catalog requests reported a refused (401) session. The tile polling epic
 * still dispatches `AUTHENTICATION_FAILURE`; the shell reads that flag so the session context expires
 * once for those requests too, until the polling moves to Query in M3.
 */
export function useLegacySessionExpired(): boolean {
    const redux = useContext(ReactReduxContext);
    const store = redux?.store;
    const getSnapshot = useCallback(
        () =>
            Boolean(
                (store?.getState() as { authenticationReducer?: { authenticationFailed?: boolean } } | undefined)
                    ?.authenticationReducer?.authenticationFailed
            ),
        [store]
    );
    return useSyncExternalStore(store ? store.subscribe : noopSubscribe, getSnapshot, getSnapshot);
}
