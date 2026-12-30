/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { useCallback, useContext, useRef } from 'react';
import { ReactReduxContext } from 'react-redux';
import userConstants from '../constants/user-constants';

/**
 * Temporary adapter between the session context (the owner of the signed-in user) and the Redux
 * screens that are still mounted during the migration (the onboarding wizard and its dialogs). It
 * exists only until those screens move to Query and Redux is removed in the cutover milestone.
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
