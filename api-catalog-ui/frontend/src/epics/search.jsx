/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { ofType } from 'redux-observable';
import { EMPTY, of, timer } from 'rxjs';
import { catchError, map, switchMap } from 'rxjs/operators';
import { SEARCH_REQUEST } from '../constants/search-constants';
import { searchFailed, searchSuccess } from '../actions/search-actions';
import { userActions } from '../actions/user-actions';
import getBaseUrl from '../helpers/urls';

function getDebounce() {
    return Number(import.meta.env.VITE_STATUS_UPDATE_DEBOUNCE);
}

/**
 * Asks the API Catalog what answers to what is being typed.
 *
 * The browser searches what it holds by itself, which is what every service registered. The endpoints are in the
 * API documents, which it does not hold: this is the half that only the Catalog can answer, so it is asked once
 * the typing settles rather than on every keystroke, and a new question supersedes the one before it.
 */
export const searchEpic = (action$, _store, { ajax, scheduler }) =>
    action$.pipe(
        ofType(SEARCH_REQUEST),
        switchMap((action) => {
            const query = (action.payload ?? '').trim();
            if (query.length === 0) {
                return EMPTY;
            }
            return timer(getDebounce(), scheduler).pipe(
                switchMap(() => ajax({
                    url: `${getBaseUrl()}/search?query=${encodeURIComponent(query)}`,
                    method: 'GET',
                    withCredentials: true,
                    headers: {
                        'Content-Type': 'application/json',
                        'X-Requested-With': 'XMLHttpRequest',
                    },
                })),
                map(({ response }) => Array.isArray(response) ? searchSuccess(query, response) : searchFailed(query)),
                catchError((error) => {
                    // An expired session is not a search that failed: the tiles are fetched with the same session
                    // and log the user out on this answer, so the search must not claim it is unavailable while
                    // the user is being sent back to the login.
                    if (error.status === 401 || error.status === 403) {
                        return of(userActions.authenticationFailure(error));
                    }
                    return of(searchFailed(query));
                })
            );
        })
    );

export default searchEpic;
