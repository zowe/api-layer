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
    failed: false,
};

/**
 * What the API Catalog answered about the endpoints, which the browser cannot search for itself.
 */
const searchReducer = (state = searchReducerDefaultState, action = {}) => {
    switch (action.type) {
        case SEARCH_REQUEST: {
            const query = (action.payload ?? '').trim();
            return { ...searchReducerDefaultState, query, searching: query.length > 0 };
        }
        case SEARCH_SUCCESS:
            if (action.payload.query !== state.query) return state;
            return { ...state, results: action.payload.results, searching: false, failed: false };
        case SEARCH_FAILED:
            if (action.payload.query !== state.query) return state;
            return { ...state, results: [], searching: false, failed: true };
        default:
            return state;
    }
};

export default searchReducer;
