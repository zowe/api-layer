/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import persistWithoutApiDocuments, { withoutApiDocuments } from './persist-without-api-docs';

describe('>>> persist without API documents', () => {
    const catalog = {
        tiles: [
            {
                id: 'apimediationlayer',
                title: 'API Mediation Layer',
                services: [
                    { serviceId: 'gateway', title: 'Gateway', apiDoc: '{"openapi":"3.0.0"}' },
                    { serviceId: 'catalog', title: 'Catalog', apiDoc: null },
                ],
            },
        ],
    };

    it('should keep everything but the documents', () => {
        const persisted = withoutApiDocuments(catalog);

        expect(persisted.tiles[0].title).toEqual('API Mediation Layer');
        expect(persisted.tiles[0].services.map((s) => s.serviceId)).toEqual(['gateway', 'catalog']);
        expect(persisted.tiles[0].services[0]).not.toHaveProperty('apiDoc');
        expect(persisted.tiles[0].services[1]).not.toHaveProperty('apiDoc');
    });

    it('should leave the state it was given alone', () => {
        withoutApiDocuments(catalog);

        expect(catalog.tiles[0].services[0].apiDoc).toEqual('{"openapi":"3.0.0"}');
    });

    it('should carry values that are not objects through untouched', () => {
        expect(withoutApiDocuments(null)).toBeNull();
        expect(withoutApiDocuments('a string')).toEqual('a string');
        expect(withoutApiDocuments(7)).toEqual(7);
    });

    it('should strip on the way in and not on the way out', () => {
        const inbound = persistWithoutApiDocuments.in(catalog, 'tilesReducer');
        const outbound = persistWithoutApiDocuments.out({ kept: true }, 'tilesReducer');

        expect(inbound.tiles[0].services[0]).not.toHaveProperty('apiDoc');
        expect(outbound).toEqual({ kept: true });
    });
});
