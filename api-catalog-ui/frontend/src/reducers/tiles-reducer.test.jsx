/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import tilesReducer from './tiles-reducer';
import {
    FETCH_TILES_FAILED,
    FETCH_TILES_REQUEST,
    FETCH_TILES_STOP,
    FETCH_TILES_SUCCESS,
    FETCH_TILES_RETRY,
    FETCH_NEW_SERVICE_REQUEST, FETCH_NEW_SERVICE_SUCCESS,
} from '../constants/catalog-tile-constants';

describe('>>> Tile reducer tests', () => {
    const sampleTile = {
        version: '1.0.0',
        id: 'apicatalog',
        title: 'API Mediation Layer API',
        status: 'UP',
        description: 'lkajsdlkjaldskj',
        services: [
            {
                serviceId: 'apicatalog',
                title: 'API Catalog',
                description:
                    'API ML Microservice to locate and display API documentation for API ML discovered microservices',
                status: 'UP',
                secured: false,
                homePageUrl: '/ui/v1/apicatalog',
            },
        ],
        totalServices: 1,
        activeServices: 1,
        lastUpdatedTimestamp: '2018-08-22T08:32:03.110+0000',
        createdTimestamp: '2018-08-22T08:31:22.948+0000',
    };

    it('should handle FETCH_TILES_REQUEST', () => {
        const expectedState = {
            id: '',
            tiles: [],
            updates: [],
            polling: false,
            error: null,
            tilesLoading: true
        };

        expect(
            tilesReducer(
                {
                    id: '',
                    tiles: [],
                    updates: [],
                    polling: false,
                },
                {
                    type: FETCH_TILES_REQUEST,
                    payload: '',
                }
            )
        ).toEqual(expectedState);
    });

    it('should keep the service on screen when the catalog poll restarts', () => {
        // The detail page starts the catalog poll on mount; clearing the service there took the
        // service the page had just shown from the catalog out from under it, back behind a spinner.
        const catalogService = sampleTile.services[0];
        const state = tilesReducer(
            {
                tiles: [sampleTile],
                service: catalogService,
                serviceLoading: false,
                serviceFetching: true,
                error: null,
            },
            { type: FETCH_TILES_REQUEST, payload: '' }
        );

        expect(state.tiles).toEqual([]);
        expect(state.service).toEqual(catalogService);
        expect(state.serviceFetching).toBe(true);
    });

    it('should handle FETCH_TILES_STOP', () => {
        const expectedState = {
            id: 'apicatalog',
            tiles: [sampleTile],
            updates: [],
        };

        expect(
            tilesReducer(
                {
                    id: 'apicatalog',
                    tiles: [sampleTile],
                    updates: [],
                },
                {
                    type: FETCH_TILES_STOP,
                }
            )
        ).toEqual(expectedState);
    });

    it('should handle FETCH_TILES_SUCCESS', () => {
        const expectedState = {
            id: '',
            tiles: [sampleTile],
            services: [sampleTile],
            error: null,
            tilesLoading: false,
        };

        expect(
            tilesReducer(
                {
                    id: '',
                    tiles: [sampleTile],
                    services: [sampleTile],
                    error: null,
                },
                {
                    type: FETCH_TILES_SUCCESS,
                    payload: [sampleTile],
                }
            )
        ).toEqual(expectedState);
    });

    it('should handle FETCH_TILES_RETRY', () => {
        const expectedState = {
            id: 'apicatalog',
            tiles: [sampleTile],
        };

        expect(
            tilesReducer(
                {
                    id: 'apicatalog',
                    tiles: [sampleTile],
                },
                {
                    type: FETCH_TILES_RETRY,
                }
            )
        ).toEqual(expectedState);
    });

    it('should handle FETCH_TILES_FAILED', () => {
        const expectedState = {
            tiles: [sampleTile],
            id: '',
            error: 'test',
        };

        // NOTE: Updates might be redundant

        expect(
            tilesReducer(
                {
                    id: 'apicatalog',
                    tiles: [sampleTile],
                    error: null,
                },
                {
                    type: FETCH_TILES_FAILED,
                    payload: 'test',
                }
            )
        ).toEqual(expectedState);
    });

    it('should handle FETCH_NEW_SERVICE_SUCCESS', () => {
        const expectedState = {
            id: '',
            service: sampleTile.services[0],
            error: null,
            serviceLoading: false,
            serviceFetching: false,
        };

        expect(
            tilesReducer(
                {
                    id: '',
                    error: null,
                },
                {
                    type: FETCH_NEW_SERVICE_SUCCESS,
                    payload: sampleTile.services[0],
                }
            )
        ).toEqual(expectedState);
    });

    it('should show a service the catalog already holds instead of a spinner', () => {
        // Moving from one service to another blanked the page behind a spinner while a request was in flight
        // for data the dashboard had already fetched: the catalog it polls carries every service.
        const state = tilesReducer(
            { id: '', error: null, tiles: [sampleTile] },
            { type: FETCH_NEW_SERVICE_REQUEST, payload: sampleTile.services[0].serviceId }
        );

        expect(state.serviceLoading).toEqual(false);
        expect(state.service).toEqual(sampleTile.services[0]);
    });

    it('should wait behind a spinner for a service the catalog does not hold', () => {
        const state = tilesReducer(
            { id: '', error: null, tiles: [sampleTile] },
            { type: FETCH_NEW_SERVICE_REQUEST, payload: 'never-heard-of-it' }
        );

        expect(state.serviceLoading).toEqual(true);
    });

    it('should handle FETCH_NEW_SERVICE_REQUEST', () => {
        const expectedState = {
            tiles: [],
            id: '',
            error: null,
            services: [],
            serviceLoading: true,
            serviceFetching: true,
        };

        expect(
            tilesReducer(
                {
                    id: '',
                    tiles: [],
                    error: null,
                    services: [],
                },
                {
                    type: FETCH_NEW_SERVICE_REQUEST,
                    payload: '',
                }
            )
        ).toEqual(expectedState);
    });

    it('should handle DEFAULT', () => {
        const expectedState = {
            id: 'apicatalog',
            tiles: [sampleTile],
            updates: [],
        };

        expect(
            tilesReducer(
                {
                    id: 'apicatalog',
                    tiles: [sampleTile],
                    updates: [],
                },
                {
                    type: 'UNKNOWN',
                }
            )
        ).toEqual(expectedState);
    });
});
