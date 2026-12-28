/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import { extendFilter, documentMatches } from './filterApis';

describe('>>> Filter APIs', () => {
    const system = {
        Im: {
            fromJS: (obj) => obj,
        },
    };

    const spec = {
        'API Catalog': {
            tagDetails: {
                name: 'API Catalog',
                description: 'Api Catalog Controller',
            },
            operations: [
                {
                    path: '/containers',
                    method: 'get',
                    operation: {
                        tags: ['API Catalog'],
                        summary: 'Lists catalog dashboard tiles',
                        description: 'Returns a list of tiles including status and tile description',
                        operationId: 'getAllAPIContainersUsingGET',
                    },
                    id: 'get-/containers',
                },
                {
                    path: '/containers/{id}',
                    method: 'get',
                    operation: {
                        tags: ['API Catalog'],
                        summary: 'Retrieves a specific dashboard tile information',
                        description: 'Returns information for a specific tile {id}',
                        operationId: 'getAPIContainerByIdUsingGET',
                    },
                    id: 'get-/containers/{id}',
                },
            ],
        },
    };

    it('should filter the operation', () => {
        const filteredApi = extendFilter('Lists catalog', spec, system);
        expect(filteredApi['API Catalog'].operations[0].operation.summary).toEqual('Lists catalog dashboard tiles');
        expect(filteredApi['API Catalog'].operations).toHaveLength(1);
    });

    it('should keep an operation whose words the search matched in any order', () => {
        const filteredApi = extendFilter('tiles dashboard', spec, system);

        expect(filteredApi['API Catalog'].operations).toHaveLength(1);
        expect(filteredApi['API Catalog'].operations[0].path).toEqual('/containers');
    });

    it('should keep an operation found by its operationId', () => {
        const filteredApi = extendFilter('getAPIContainerByIdUsingGET', spec, system);

        expect(filteredApi['API Catalog'].operations).toHaveLength(1);
        expect(filteredApi['API Catalog'].operations[0].path).toEqual('/containers/{id}');
    });

    it('should keep an operation found by what it is tagged with', () => {
        const filteredApi = extendFilter('api containers/ id', spec, system);

        expect(filteredApi['API Catalog'].operations).toHaveLength(1);
        expect(filteredApi['API Catalog'].operations[0].path).toEqual('/containers/{id}');
    });

    it('should drop an operation that says only some of the words, even with no description to read', () => {
        const withoutDescription = {
            'API Catalog': {
                operations: [
                    {
                        path: '/containers',
                        method: 'get',
                        operation: { summary: 'Lists catalog dashboard tiles' },
                    },
                ],
            },
        };

        const filteredApi = extendFilter('certificates', withoutDescription, system);

        expect(filteredApi['API Catalog']).toBeUndefined();
    });

    it('should keep every operation when nothing is typed', () => {
        const filteredApi = extendFilter('', spec, system);

        expect(filteredApi['API Catalog'].operations).toHaveLength(2);
    });

    describe('whether a document answers to what was typed', () => {
        const document = JSON.stringify({
            openapi: '3.0.0',
            info: { title: 'APIML test API', description: 'Sample API' },
            paths: {
                '/containers': {
                    get: { summary: 'Lists catalog dashboard tiles', operationId: 'getAllAPIContainersUsingGET' },
                },
                '/containers/{id}': {
                    get: { summary: 'Retrieves a specific dashboard tile', tags: ['API Catalog'] },
                },
            },
        });

        it('answers for a word its operations carry', () => {
            expect(documentMatches('tiles dashboard', document)).toEqual(true);
            expect(documentMatches('getAllAPIContainersUsingGET', document)).toEqual(true);
        });

        it('does not answer for a word only the service title carries', () => {
            // The words a service is found by often name the service rather than its endpoints; seeding the
            // filter of Swagger UI with them would empty the document.
            expect(documentMatches('apiml', document)).toEqual(false);
        });

        it('does not answer for a word that is not in the document at all', () => {
            expect(documentMatches('certificates', document)).toEqual(false);
        });

        it('does not answer for a document that cannot be read', () => {
            expect(documentMatches('tiles', '<html>not a document</html>')).toEqual(false);
            expect(documentMatches('tiles', '')).toEqual(false);
        });
    });
});
