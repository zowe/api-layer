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
import { of } from 'rxjs';
import { catchError, debounceTime, map, switchMap } from 'rxjs/operators';
import { SEARCH_REQUEST } from '../constants/search-constants';
import { searchFailed, searchSuccess } from '../actions/search-actions';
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
        debounceTime(getDebounce(), scheduler),
        switchMap((action) => {
            const query = (action.payload ?? '').trim();
            if (query.length === 0) {
                return of(searchSuccess('', []));
            }
            return ajax({
                url: `${getBaseUrl()}/search?query=${encodeURIComponent(query)}`,
                method: 'GET',
                credentials: 'include',
                headers: {
                    'Content-Type': 'application/json',
                    'X-Requested-With': 'XMLHttpRequest',
                },
            }).pipe(
                map((response) => searchSuccess(query, response.response ?? [])),
                // The dashboard still shows what it found by itself, so a search that could not be answered
                // leaves the user with less rather than with an error in their way.
                catchError((error) => of(searchFailed(error)))
            );
        })
    );

export default searchEpic;
