/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { SEARCH_FAILED, SEARCH_REQUEST, SEARCH_SUCCESS } from '../constants/search-constants';

const searchReducerDefaultState = {
    query: '',
    results: [],
    searching: false,
};

/**
 * What the API Catalog answered about the endpoints, which the browser cannot search for itself.
 */
const searchReducer = (state = searchReducerDefaultState, action = {}) => {
    switch (action.type) {
        case SEARCH_REQUEST:
            return { ...state, searching: true };
        case SEARCH_SUCCESS:
            return { query: action.payload.query, results: action.payload.results, searching: false };
        case SEARCH_FAILED:
            // What the browser found by itself is still on screen: the answer about the endpoints is simply
            // missing, which is better than an error in the way of a dashboard that works.
            return { ...state, results: [], searching: false };
        default:
            return state;
    }
};

export default searchReducer;
