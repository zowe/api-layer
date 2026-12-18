/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import searchReducer from './search-reducer';
import { SEARCH_FAILED, SEARCH_REQUEST, SEARCH_SUCCESS } from '../constants/search-constants';

describe('>>> Search reducer tests', () => {
    const results = [{ serviceId: 'security', title: 'Security', operations: [] }];

    it('should answer with what the Catalog found', () => {
        const state = searchReducer(undefined, {
            type: SEARCH_SUCCESS,
            payload: { query: 'certificate', results },
        });

        expect(state).toEqual({ query: 'certificate', results, searching: false });
    });

    it('should say that it is asking', () => {
        expect(searchReducer(undefined, { type: SEARCH_REQUEST, payload: 'cert' }).searching).toEqual(true);
    });

    it('should drop what it had when the Catalog could not answer', () => {
        // The dashboard still shows what it found by itself: the half about the endpoints is missing, which is
        // better than keeping an answer that belongs to an older question.
        const state = searchReducer({ query: 'cert', results, searching: true }, { type: SEARCH_FAILED });

        expect(state).toEqual({ query: 'cert', results: [], searching: false });
    });

    it('should start with nothing', () => {
        expect(searchReducer(undefined, {})).toEqual({ query: '', results: [], searching: false });
    });
});
