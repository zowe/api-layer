/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import countDeprecatedOperations from './deprecation';

describe('>>> countDeprecatedOperations tests', () => {
    it('should count the deprecated operations among all operations', () => {
        const apiDoc = JSON.stringify({
            paths: {
                '/users': {
                    get: { deprecated: true },
                    post: {},
                },
                '/users/{id}': {
                    get: {},
                    delete: { deprecated: true },
                },
            },
        });

        expect(countDeprecatedOperations(apiDoc)).toEqual({ deprecated: 2, total: 4 });
    });

    it('should report no deprecation when no operation is deprecated', () => {
        const apiDoc = JSON.stringify({ paths: { '/users': { get: {}, post: {} } } });

        expect(countDeprecatedOperations(apiDoc)).toEqual({ deprecated: 0, total: 2 });
    });

    it('should not count the path item keys that are not operations', () => {
        const apiDoc = JSON.stringify({
            paths: {
                '/users': {
                    summary: 'Users',
                    description: 'The users of the service',
                    parameters: [{ name: 'id', in: 'query' }],
                    servers: [{ url: 'https://localhost' }],
                    get: { deprecated: true },
                },
            },
        });

        expect(countDeprecatedOperations(apiDoc)).toEqual({ deprecated: 1, total: 1 });
    });

    it('should count only the HTTP methods of a path item, not its extensions', () => {
        const apiDoc = JSON.stringify({
            paths: {
                '/users': {
                    'x-swagger-router-controller': 'users',
                    'x-handler': { deprecated: true },
                    get: {},
                },
            },
        });

        expect(countDeprecatedOperations(apiDoc)).toEqual({ deprecated: 0, total: 1 });
    });

    it('should treat a non-boolean deprecated value as not deprecated', () => {
        const apiDoc = JSON.stringify({ paths: { '/users': { get: { deprecated: 'yes' } } } });

        expect(countDeprecatedOperations(apiDoc)).toEqual({ deprecated: 0, total: 1 });
    });

    it.each([
        ['an undefined document', undefined],
        ['a null document', null],
        ['an empty document', ''],
        ['an unparsable document', '{ not json'],
        ['a document with no paths', JSON.stringify({ openapi: '3.0.0' })],
        ['a document whose paths are not an object', JSON.stringify({ paths: 'none' })],
        ['a document with no operations', JSON.stringify({ paths: { '/users': { summary: 'Users' } } })],
    ])('should return null for %s', (_, apiDoc) => {
        expect(countDeprecatedOperations(apiDoc)).toBeNull();
    });
});
