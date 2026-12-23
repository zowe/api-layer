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
import { of, throwError, Observable, Subject } from 'rxjs';
// eslint-disable-next-line import/no-extraneous-dependencies
import { TestScheduler } from 'rxjs/testing';
// eslint-disable-next-line import/no-extraneous-dependencies
import { AjaxError } from 'rxjs/ajax';
import { fetchTilesPollingEpic } from './fetch-tiles';
import { fetchTilesFailed, fetchTilesStart, fetchTilesStop, fetchTilesSuccess } from '../actions/catalog-tile-actions';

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

const mockResponse = [
    {
        version: '1.0.0',
        id: 'apicatalog',
        title: 'API Mediation Layer API',
        status: 'UP',
        description: 'The API Mediation Layer for z/OS internal API services.',
        services: [],
        totalServices: 0,
        activeServices: 0,
        lastUpdatedTimestamp: '2018-08-22T08:32:03.110+0000',
        createdTimestamp: '2018-08-22T08:31:22.948+0000',
    },
];

const ajaxResponse = {
    response: mockResponse,
};

const ajax500Error = new AjaxError(
    'API Error',
    {
        status: 500,
        response: { message: 'Fetch Failure' },
        responseType: 'json',
    },
    null
);

const retryError = {
    status: 501,
    response: { message: 'Fetch Failure retry' },
    responseType: 'json',
};

const deepEquals = (actual, expected) => expect(actual).toEqual(expected);

const createTestScheduler = (matcher) => new TestScheduler(matcher);

test('it should return a successful result then stop after one cycle', () => {
    const marbles1 = 'a-c|';
    const marbles2 = '---b-|';
    const values = {
        a: fetchTilesStart(''),
        b: fetchTilesSuccess(mockResponse),
        c: fetchTilesStop(),
    };

    const ts = createTestScheduler(deepEquals);
    const dependencies = {
        ajax: jest.fn(() => of(ajaxResponse)),
        scheduler: ts,
    };

    const source = new ActionsObservable(ts.createColdObservable(marbles1, values));
    const actual = fetchTilesPollingEpic(source, null, dependencies);
    ts.expectObservable(actual).toBe(marbles2, values);
    ts.flush();
    expect(dependencies.ajax).toHaveBeenCalledTimes(1);
});

test('it should return a successful result then stop after one cycle for a explicit container search', () => {
    const marbles1 = 'ac|';
    const marbles2 = '--b|';
    const values = {
        a: fetchTilesStart('apicatalog'),
        b: fetchTilesSuccess([mockResponse[0]]),
        c: fetchTilesStop(),
    };

    const ts = createTestScheduler(deepEquals);
    const dependencies = {
        ajax: jest.fn(() => of(ajaxResponse)),
        scheduler: ts,
    };

    const source = new ActionsObservable(ts.createColdObservable(marbles1, values));
    const actual = fetchTilesPollingEpic(source, null, dependencies);
    ts.expectObservable(actual).toBe(marbles2, values);
    ts.flush();
    expect(dependencies.ajax).toHaveBeenCalledTimes(1);
});

test('it should request, fail with a terminating FAILED action with an enclosed Ajax Error', () => {
    const marbles1 = '-ac';
    const marbles2 = '-------------------------------c';
    const values = {
        a: fetchTilesStart(''),
        c: fetchTilesFailed(ajax500Error),
    };

    const ts = createTestScheduler(deepEquals);
    const dependencies = {
        ajax: () => throwError(ajax500Error),
        scheduler: ts,
    };

    const source = new ActionsObservable(ts.createColdObservable(marbles1, values));
    const actual = fetchTilesPollingEpic(source, null, dependencies);
    ts.expectObservable(actual).toBe(marbles2, values);
    ts.flush();
});

test('it should fail when runs out of retry attempts', () => {
    const marbles1 = '-ac';
    const marbles2 = '-------------------------------c';
    const values = {
        a: fetchTilesStart(''),
        c: fetchTilesFailed(retryError),
    };

    import.meta.env.VITE_STATUS_UPDATE_MAX_RETRIES = '0';
    const ts = createTestScheduler((actualResult) =>
        expect(actualResult).toEqual(
            expect.arrayContaining([
                expect.objectContaining({
                    notification: expect.objectContaining({
                        value: {
                            payload: expect.anything(),
                            type: 'FETCH_TILES_FAILED',
                        },
                    }),
                }),
            ])
        )
    );
    const dependencies = {
        ajax: () => throwError(retryError),
        scheduler: ts,
    };

    const source = new ActionsObservable(ts.createColdObservable(marbles1, values));
    const actual = fetchTilesPollingEpic(source, null, dependencies);
    ts.expectObservable(actual).toBe(marbles2, values);
    ts.flush();
});

test('it when retries then no response', () => {
    const marbles1 = '-ac';
    const marbles2 = '-------------------------------c';
    const values = {
        a: fetchTilesStart(''),
        c: fetchTilesFailed(retryError),
    };

    import.meta.env.VITE_STATUS_UPDATE_MAX_RETRIES = '1';
    const ts = createTestScheduler((actualResult) => expect(actualResult).toEqual([]));
    const dependencies = {
        ajax: () => throwError(retryError),
        scheduler: ts,
    };

    const source = new ActionsObservable(ts.createColdObservable(marbles1, values));
    const actual = fetchTilesPollingEpic(source, null, dependencies);
    ts.expectObservable(actual).toBe(marbles2, values);
    ts.flush();
});

test('it should leave only one poller running when a later request supersedes an earlier one', () => {
    // Regression: the epic used mergeMap, so every FETCH_TILES_REQUEST added a poller that only a
    // FETCH_TILES_STOP could tear down - and no component dispatched one on unmount. Navigating
    // dashboard -> detail -> dashboard therefore left pollers running side by side for the life of
    // the tab, multiplying the requests against the gateway.
    //
    // Marbles are too coarse for this: the two requests have to be further apart than the 300ms
    // debounce, or they collapse into one and the operator never comes into it, and the pollers
    // need time to tick. The actions are scheduled on the virtual clock instead.
    const ts = createTestScheduler(deepEquals);
    ts.maxFrames = 200000; // the default stops the virtual clock at 750ms, before a poller can tick
    const dependencies = { ajax: jest.fn(() => of(ajaxResponse)), scheduler: ts };
    const actions = new Subject();

    ts.schedule(() => actions.next(fetchTilesStart('')), 0);
    ts.schedule(() => actions.next(fetchTilesStart('')), 4000);
    ts.schedule(() => actions.next(fetchTilesStop()), 70000);

    fetchTilesPollingEpic(new ActionsObservable(actions), null, dependencies).subscribe({ next: () => {} });
    ts.flush();

    // One poller over this window fetches 19 times. With mergeMap the first one keeps ticking
    // beside the second and the count rises to 35, which is the leak this test is here to catch.
    expect(dependencies.ajax.mock.calls.length).toBe(19);
});

test('it should not poll while the tab is hidden, and refresh as soon as it is looked at again', () => {
    // A dashboard left open in a background tab polled all day for a screen nobody could see, and
    // every poll fetches the API document of each onboarded service. Hidden, it stays quiet;
    // visible again, it refreshes at once rather than leaving a stale screen for up to a poll.
    const hidden = jest.spyOn(document, 'hidden', 'get').mockReturnValue(true);
    try {
        const ts = createTestScheduler(deepEquals);
        ts.maxFrames = 70000; // long enough for several polls, short enough to flush quickly
        const dependencies = { ajax: jest.fn(() => of(ajaxResponse)), scheduler: ts };
        const actions = new Subject();

        // No stop action here: the poller has to be still alive when the tab comes back.
        ts.schedule(() => actions.next(fetchTilesStart('')), 0);

        fetchTilesPollingEpic(new ActionsObservable(actions), null, dependencies).subscribe({ next: () => {} });
        ts.flush();

        expect(dependencies.ajax).not.toHaveBeenCalled();

        hidden.mockReturnValue(false);
        document.dispatchEvent(new Event('visibilitychange'));

        expect(dependencies.ajax).toHaveBeenCalledTimes(1);
    } finally {
        hidden.mockRestore();
    }
});

test('it should treat an empty catalog as an empty catalog, not as a failure', () => {
    // Regression: the gateway answers 204 with an empty body when nothing is onboarded. The epic read
    // action.payload.length, but the dashboard dispatches fetchTilesStart() with no payload, so this
    // threw a TypeError above retryWhen and turned a legitimate empty catalog into a 55-second retry
    // storm followed by a generic failure. It is now an answer with no tiles, which is what lets the
    // dashboard say that nothing is registered.
    const ts = createTestScheduler(deepEquals);
    const dependencies = {
        ajax: jest.fn(() => of({ response: [] })),
        scheduler: ts,
    };

    const source = new ActionsObservable(ts.createColdObservable('a|', { a: fetchTilesStart() }));
    const actual = fetchTilesPollingEpic(source, null, dependencies);

    let emitted = null;
    actual.subscribe({ next: (action) => { emitted = action; } });
    expect(() => ts.flush()).not.toThrow();
    expect(emitted?.type).toBe(fetchTilesSuccess([]).type);
    expect(emitted?.payload).toEqual([]);
});
