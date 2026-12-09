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
import { of, throwError, Observable } from 'rxjs';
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

test('it should keep only one poller when the request action is dispatched again', () => {
    // Regression: the epic used mergeMap, so every FETCH_TILES_REQUEST started another 30s
    // poller and only FETCH_TILES_STOP tore one down. Navigating dashboard -> detail -> dashboard
    // left pollers running for the life of the tab, multiplying the load on the gateway.
    // With switchMap a new request supersedes the previous poller, so one tick stays one fetch.
    const values = {
        a: fetchTilesStart(''),
        c: fetchTilesStop(),
    };

    const ts = createTestScheduler(deepEquals);
    const dependencies = {
        ajax: jest.fn(() => of(ajaxResponse)),
        scheduler: ts,
    };

    // Two requests 1ms apart (inside the 300ms debounce window the epic applies), then stop.
    const source = new ActionsObservable(ts.createColdObservable('ac|', values));
    const actual = fetchTilesPollingEpic(source, null, dependencies);
    actual.subscribe({ next: () => {} });
    ts.flush();

    // mergeMap would have left a second poller alive and kept fetching after the stop action.
    expect(dependencies.ajax).toHaveBeenCalledTimes(1);
});

test('it should not crash when the catalog is empty and no payload was given', () => {
    // Regression: the gateway answers 204 with an empty body when nothing is onboarded. The epic
    // read action.payload.length, but the dashboard dispatches fetchTilesStart() with no payload,
    // so this threw a TypeError above retryWhen and turned a legitimate empty catalog into a
    // 55-second retry storm followed by a generic failure.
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
    expect(emitted?.type).toBe(fetchTilesFailed(new Error('x')).type);
});
