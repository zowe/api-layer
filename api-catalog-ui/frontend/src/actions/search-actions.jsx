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

/**
 * Asks the API Catalog what answers to this, including in the API documents of the services, which the browser
 * does not hold.
 */
export function searchCatalog(query = '') {
    return {
        type: SEARCH_REQUEST,
        payload: query,
    };
}

export function searchSuccess(query, results) {
    return {
        type: SEARCH_SUCCESS,
        payload: { query, results },
    };
}

export function searchFailed(query) {
    return {
        type: SEARCH_FAILED,
        payload: { query },
    };
}
