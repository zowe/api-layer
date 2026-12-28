/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import { of, throwError, Observable, Subject } from 'rxjs';
import { ofType } from 'redux-observable';
// eslint-disable-next-line import/no-extraneous-dependencies
import { TestScheduler } from 'rxjs/testing';
import { searchEpic } from './search';
import { searchCatalog, searchFailed, searchSuccess } from '../actions/search-actions';
import userConstants from '../constants/user-constants';

class ActionsObservable extends Observable {
    constructor(actionsSubject) {
        super();
        this.source = actionsSubject;
    }

    lift(operator) {
        const observable = new ActionsObservable(this);
        observable.operator = operator;
        return observable;
    }

    ofType(...keys) {
        return ofType(...keys)(this);
    }
}

describe('>>> the search epic', () => {
    const debounce = Number(import.meta.env.VITE_STATUS_UPDATE_DEBOUNCE);
    const found = [{ serviceId: 'security', title: 'Security Service', operations: [] }];

    /**
     * Runs the epic over a virtual clock, dispatching the given actions at the given frames and returning what the
     * epic answered and the ajax it asked.
     */
    const run = (answer, actions) => {
        const ts = new TestScheduler((actual, expected) => expect(actual).toEqual(expected));
        ts.maxFrames = debounce * 10;
        const dependencies = { ajax: jest.fn(() => answer), scheduler: ts };
        const subject = new Subject();
        const emitted = [];
        actions.forEach((action) => ts.schedule(() => subject.next(action), action.frame));
        searchEpic(new ActionsObservable(subject), null, dependencies).subscribe((action) => emitted.push(action));
        ts.flush();
        return { emitted, ajax: dependencies.ajax };
    };

    it('asks the Catalog once the typing settles, and only about what was typed last', () => {
        const { emitted, ajax } = run(of({ response: found }), [
            { frame: 0, ...searchCatalog('cert') },
            { frame: 50, ...searchCatalog('certificates') },
        ]);

        expect(ajax).toHaveBeenCalledTimes(1);
        expect(ajax.mock.calls[0][0].url).toContain('/search?query=certificates');
        expect(emitted).toEqual([searchSuccess('certificates', found)]);
    });

    it('does not ask the Catalog before the typing settles', () => {
        const ts = new TestScheduler(() => {});
        ts.maxFrames = debounce - 1;
        const ajax = jest.fn(() => of({ response: found }));
        const subject = new Subject();
        const emitted = [];
        searchEpic(new ActionsObservable(subject), null, { ajax, scheduler: ts }).subscribe((a) => emitted.push(a));
        ts.schedule(() => subject.next(searchCatalog('certificates')), 0);

        ts.flush();

        expect(ajax).not.toHaveBeenCalled();
        expect(emitted).toEqual([]);
    });

    it('does not ask the Catalog about nothing', () => {
        const { emitted, ajax } = run(of({ response: [] }), [{ frame: 0, ...searchCatalog('   ') }]);

        expect(ajax).not.toHaveBeenCalled();
        expect(emitted).toEqual([]);
    });

    it('treats an expired session as a session failure, not a search failure', () => {
        const expired = Object.assign(new Error('Unauthorized'), {
            status: 401,
            xhr: { getResponseHeader: jest.fn(() => null) },
        });
        const { emitted } = run(throwError(() => expired), [{ frame: 0, ...searchCatalog('certificates') }]);

        expect(emitted).toHaveLength(1);
        const dispatched = [];
        emitted[0]((action) => dispatched.push(action));
        expect(dispatched).toEqual([{ type: userConstants.AUTHENTICATION_FAILURE, error: expired }]);
    });

    it('says the endpoint search failed when the Catalog cannot be reached', () => {
        const { emitted } = run(throwError(() => new Error('Catalog unavailable')), [
            { frame: 0, ...searchCatalog('certificates') },
        ]);

        expect(emitted).toEqual([searchFailed('certificates')]);
    });

    it('treats an answer that is not a list as a failure', () => {
        const { emitted } = run(of({ response: 'not a list' }), [{ frame: 0, ...searchCatalog('certificates') }]);

        expect(emitted).toEqual([searchFailed('certificates')]);
    });
});
