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
        const pending = searchReducer(undefined, { type: SEARCH_REQUEST, payload: 'certificate' });
        const state = searchReducer(pending, {
            type: SEARCH_SUCCESS,
            payload: { query: 'certificate', results },
        });

        expect(state).toEqual({ query: 'certificate', results, searching: false, failed: false });
    });

    it('should say that it is asking', () => {
        expect(searchReducer(undefined, { type: SEARCH_REQUEST, payload: 'cert' }).searching).toEqual(true);
    });

    it('should mark a failure only for the current query', () => {
        const pending = searchReducer(undefined, { type: SEARCH_REQUEST, payload: 'cert' });
        const earlierFailure = { type: SEARCH_FAILED, payload: { query: 'cer' } };
        expect(searchReducer(pending, earlierFailure)).toBe(pending);

        const state = searchReducer(pending, { type: SEARCH_FAILED, payload: { query: 'cert' } });
        expect(state).toEqual({ query: 'cert', results: [], searching: false, failed: true });
    });

    it('should start with nothing', () => {
        expect(searchReducer(undefined, {})).toEqual({ query: '', results: [], searching: false, failed: false });
    });
});
