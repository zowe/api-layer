/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import * as log from 'loglevel';
import { fromEvent, merge, of, throwError, timer } from 'rxjs';
import { ofType } from 'redux-observable';
import { catchError, debounceTime, exhaustMap, filter, map, mergeMap, retryWhen, switchMap, takeUntil } from 'rxjs/operators';
import {
    FETCH_TILES_REQUEST,
    FETCH_TILES_STOP,
    FETCH_NEW_SERVICE_REQUEST,
    FETCH_SERVICE_STOP
} from '../constants/catalog-tile-constants';
import {
    fetchTilesFailed,
    fetchTilesRetry,
    fetchTilesSuccess,
    fetchNewServiceSuccess,
    fetchServiceFailed,
} from '../actions/catalog-tile-actions';
import { userActions } from '../actions/user-actions';
import getBaseUrl from '../helpers/urls';

function getUpdatePeriod() { return Number(import.meta.env.VITE_STATUS_UPDATE_PERIOD); }
function getDebounce() { return Number(import.meta.env.VITE_STATUS_UPDATE_DEBOUNCE); }
function getScalingDuration() { return Number(import.meta.env.VITE_STATUS_UPDATE_SCALING_DURATION); }

// terminate the epic if you get any of the following Ajax error codes
const terminatingStatusCodes = [500, 401, 403];
// override the termination if any of these APIM message codes are in the response
const excludedMessageCodes = ['ZWEAM104'];

function checkOrigin() {
    // only allow the gateway url to authenticate the user
    let allowOrigin = import.meta.env.VITE_GATEWAY_URL;
    if (
        import.meta.env.VITE_GATEWAY_URL === null ||
        import.meta.env.VITE_GATEWAY_URL === undefined ||
        import.meta.env.VITE_GATEWAY_URL === ''
    ) {
        allowOrigin = window.location.origin;
    }
    if (allowOrigin === null || allowOrigin === undefined) {
        throw new Error('Allow Origin is not set for Login/Logout process');
    }
    return allowOrigin;
}

/**
 * Construct the URL to fetch container data from the service
 * @param action the payload will contain a container Id
 * @returns the URL to call
 */
function getUrl(action) {
    let url = `${getBaseUrl()}${import.meta.env.VITE_CATALOG_UPDATE}`;
    if (action.payload !== undefined) {
        url += `/${action.payload}`;
    }
    return url;
}

/**
 * Construct the URL to fetch container data from the service
 * @param action the payload will contain a container Id
 * @returns the URL to call
 */
function getServiceUrl(action) {
    let url = `${getBaseUrl()}${import.meta.env.VITE_CATALOG_UPDATE_SERVICE}`;
    if (action.payload !== undefined) {
        url += `/${action.payload}`;
    }
    return url;
}

/**
 * Check the error to see if we should terminate or retry the fetch
 * @param error the error thrown
 * @returns {boolean} true if terminate
 */
function shouldTerminate(error) {
    let terminate = terminatingStatusCodes.find((e) => e === error.status);
    if (terminate) {
        if (error.response?.messages !== undefined) {
            const apiError = error.response.messages[0];
            if (apiError !== null && apiError !== undefined && apiError.messageNumber !== undefined) {
                // if this APIM message number is in the response, then override the terminate flag
                if (excludedMessageCodes.find((e) => e === apiError.messageNumber)) {
                    terminate = false;
                }
            }
        }
    }
    return terminate;
}

export const retryMechanism =
    (scheduler) =>
    ({ maxRetries = Number(import.meta.env.VITE_STATUS_UPDATE_MAX_RETRIES) } = {}) =>
    (attempts) =>
        attempts.pipe(
            mergeMap((error, i) => {
                const retryAttempt = i + 1;
                if (shouldTerminate(error)) {
                    return throwError(() => error);
                }
                // used for display Toast retry notification
                fetchTilesRetry(retryAttempt, maxRetries);
                if (retryAttempt > maxRetries) {
                    const message = `Could not retrieve tile info after ${maxRetries} attempts. Stopping fetch process.`;
                    log.error(message);
                    const err = new Error(message);
                    return throwError(() => err);
                }
                const duration = getScalingDuration();
                const msg = `Attempt ${retryAttempt}: retrying in ${duration * retryAttempt}s`;
                log.warn(msg);
                return timer(duration * retryAttempt, scheduler);
            })
        );

/**
 * Ticks every poll period, but only while the browser tab is being looked at, and once more as
 * soon as it is looked at again.
 * <p>
 * A dashboard left open in a background tab polled the gateway all day for a screen nobody could
 * see: a tab forgotten overnight is thousands of requests against every onboarded service, since
 * the Catalog fetches the API document of each one. Returning to the tab refreshes it at once,
 * so what the user comes back to is not a screen that waits up to thirty seconds to be true.
 */
const isVisible = () => typeof document === 'undefined' || !document.hidden;

const pollWhileVisible = (scheduler) =>
    merge(
        timer(0, getUpdatePeriod(), scheduler),
        typeof document === 'undefined' ? of() : fromEvent(document, 'visibilitychange')
    ).pipe(filter(isVisible));

const createFetchTilesEpic =
    (fetchActionType, fetchSuccessAction, fetchFailedAction, fetchStopAction, url, origin, retry) =>
    (action$, _store, { ajax, scheduler }) =>
        action$.pipe(
            ofType(fetchActionType),
            debounceTime(getDebounce(), scheduler),
            switchMap((action) =>
                pollWhileVisible(scheduler).pipe(
                    exhaustMap(() =>
                        ajax({
                            url: url(action),
                            method: 'GET',
                            credentials: 'include',
                            headers: {
                                'Content-Type': 'application/json',
                                'Access-Control-Allow-Origin': origin(),
                                'X-Requested-With': 'XMLHttpRequest',
                            },
                        }).pipe(
                            map((ajaxResponse) => {
                                const { response } = ajaxResponse;
                                if (response === null || response.length === 0) {
                                    // The gateway answers 204 with no body when nothing is onboarded: an empty
                                    // catalog is an answer, not a failure. Only a lookup for one named service
                                    // that came back empty is one.
                                    if (action.payload?.length > 0) {
                                        return fetchFailedAction(
                                            new Error(`Could not retrieve details for ID: ${action.payload}`)
                                        );
                                    }
                                    return fetchSuccessAction([]);
                                }
                                return fetchSuccessAction(response);
                            }),
                            retryWhen(retry(scheduler)())
                        )
                    ),
                    takeUntil(action$.pipe(ofType(fetchStopAction))),
                    catchError((error) => {
                        if (error.status === 401 || error.status === 403) {
                            return of(userActions.authenticationFailure(error));
                        }
                        return of(fetchFailedAction(error));
                    })
                )
            )
        );

/**
 * Epic used to schedule call to fetch tiles from the containers endpoint
 * @param action$ redux action
 * @param _store redux store
 * @param ajax ajax call
 * @param scheduler scheduler
 */
export const fetchTilesPollingEpic = createFetchTilesEpic(
    FETCH_TILES_REQUEST,
    fetchTilesSuccess,
    fetchTilesFailed,
    FETCH_TILES_STOP,
    getUrl,
    checkOrigin,
    retryMechanism
);


/**
 * Epic used to schedule call to fetch tiles from the containers endpoint. This is required to dynamically
 * populate the navigation side bar in the detail page and refresh it based on the scheduled period
 * @param action$ redux action
 * @param _store redux store
 * @param ajax ajax call
 * @param scheduler scheduler
 */
export const fetchServicePollingEpic = createFetchTilesEpic(
    FETCH_NEW_SERVICE_REQUEST,
    fetchNewServiceSuccess,
    fetchServiceFailed,
    FETCH_SERVICE_STOP,
    getServiceUrl,
    checkOrigin,
    retryMechanism
);
