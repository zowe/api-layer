/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import {
    FETCH_TILES_FAILED,
    FETCH_TILES_REQUEST,
    FETCH_TILES_RETRY,
    FETCH_TILES_STOP,
    FETCH_TILES_SUCCESS,
    FETCH_NEW_SERVICE_REQUEST,
    FETCH_NEW_SERVICE_SUCCESS,
    FETCH_SERVICE_STOP,
    FETCH_SERVICE_FAILED
} from '../constants/catalog-tile-constants';

const tilesReducerDefaultState = {
    tile: {},
    tiles: [],
    services: [],
    service: {},
    id: '',
    tilesLoading: false,
    error: null,
};

/**
 * Finds a service in the catalog the dashboard has already fetched.
 *
 * @param tiles     the tiles in the store, each holding the services it groups
 * @param serviceId the service that was asked for
 * @returns the service, or undefined where the catalog does not hold it
 */
const serviceFromTiles = (tiles, serviceId) =>
    (tiles ?? []).flatMap((tile) => tile?.services ?? []).find((service) => service?.serviceId === serviceId);

const tilesReducer = (state = tilesReducerDefaultState, action = {}) => {
    switch (action.type) {
        case FETCH_TILES_SUCCESS:
            return {
                ...state,
                services: state.services,
                tiles: [...action.payload],
                tilesLoading: false,
                error: null,
            };
        case FETCH_NEW_SERVICE_SUCCESS:
            return {
                ...state,
                service: action.payload,
                error: null,
                serviceLoading: false,
                serviceFetching: false,
            };
        case FETCH_TILES_FAILED:
            return {
                tiles: state.tiles,
                services: state.services,
                id: '',
                error: action.payload,
            };
        case FETCH_SERVICE_FAILED:
            return {
                ...state,
                id: '',
                error: action.payload,
                serviceFetching: false,
            };
        case FETCH_TILES_REQUEST:
            // The service on screen is not the catalog poll's to drop: clearing it here took the
            // service the detail page had just shown out from under the page on every mount.
            return {
                ...state,
                tiles: [],
                id: action.payload,
                tilesLoading: true,
                error: null,
            };
        case FETCH_NEW_SERVICE_REQUEST: {
            // The catalog that the dashboard polls carries every service, so the one being opened is almost
            // always already here. Showing it at once and letting the request replace it when it answers means
            // moving between services no longer blanks the page behind a spinner for data that was in hand.
            const alreadyKnown = serviceFromTiles(state.tiles, action.payload);
            return {
                ...state,
                id: action.payload,
                service: alreadyKnown ?? state.service,
                serviceLoading: alreadyKnown === undefined,
                // Shown at once out of the catalog, but its own answer is still on its way: what is on screen
                // has no API document yet, and that is not the same as a document that could not be retrieved.
                serviceFetching: true,
                error: null,
            };
        }
        case FETCH_TILES_RETRY:
            return state;
        case FETCH_TILES_STOP:
            return state;
        case FETCH_SERVICE_STOP:
            return state;
        default:
            return state;
    }
};

export default tilesReducer;
