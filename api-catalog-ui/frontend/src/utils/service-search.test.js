/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import { forgetIndexedServices, searchableText, serviceMatches } from './service-search';

describe('>>> service search', () => {
    const service = {
        serviceId: 'dcbypass',
        title: 'Bypass Service',
        description: 'A service that bypasses the Discovery Service',
        apiDoc: JSON.stringify({
            paths: {
                '/api/v1/greeting': {
                    get: { summary: 'Returns a greeting', operationId: 'getGreeting', tags: ['Greetings'] },
                },
                '/api/v1/certificates': { post: { summary: 'Uploads a certificate' } },
            },
        }),
    };

    beforeEach(() => forgetIndexedServices());

    it('should find a service by the id it is registered under', () => {
        // The search read the title alone, so this one could not be found by typing its own name.
        expect(serviceMatches('dcbypass', service)).toEqual(true);
    });

    it('should find a service by its title and by its description', () => {
        expect(serviceMatches('bypass service', service)).toEqual(true);
        expect(serviceMatches('discovery', service)).toEqual(true);
    });

    it('should find a service by an endpoint it offers', () => {
        // What someone hunting for an API knows is the path, or what the operation does.
        expect(serviceMatches('/api/v1/certificates', service)).toEqual(true);
        expect(serviceMatches('greeting', service)).toEqual(true);
        expect(serviceMatches('uploads a certificate', service)).toEqual(true);
        expect(serviceMatches('getGreeting', service)).toEqual(true);
        expect(serviceMatches('Greetings', service)).toEqual(true);
    });

    it('should require every word, in any order', () => {
        expect(serviceMatches('certificate uploads', service)).toEqual(true);
        expect(serviceMatches('greeting zosmf', service)).toEqual(false);
    });

    it('should answer for everything when nothing was typed', () => {
        expect(serviceMatches('', service)).toEqual(true);
        expect(serviceMatches('   ', service)).toEqual(true);
        expect(serviceMatches(undefined, service)).toEqual(true);
    });

    it('should keep a service searchable when its document cannot be read', () => {
        const broken = { ...service, apiDoc: '<html>not a document</html>' };

        expect(serviceMatches('bypass', broken)).toEqual(true);
        expect(serviceMatches('greeting', broken)).toEqual(false);
    });

    it('should read the document again once it changes', () => {
        searchableText(service);
        const withAnotherDocument = {
            ...service,
            apiDoc: JSON.stringify({ paths: { '/api/v2/transactions': { get: { summary: 'Lists transactions' } } } }),
        };

        expect(serviceMatches('transactions', withAnotherDocument)).toEqual(true);
    });

    it('should find an operation by what its description says, in the document the Catalog really serves', () => {
        // Taken from the document of the API Catalog itself rather than from a fixture written here: a search
        // that works against made-up data and not against the real thing is the failure this test is for.
        // eslint-disable-next-line global-require
        const apiDoc = require('fs').readFileSync(
            `${__dirname}/../../mocked-backend/assets/apidoc/apicatalog.json`,
            'utf8'
        );
        const apicatalog = { serviceId: 'apicatalog', title: 'API Catalog', apiDoc };

        // 'Returns information for a specific tile' is the description of an operation and appears in no
        // summary, so this passes only while descriptions are searched.
        expect(serviceMatches('Returns information for a specific tile', apicatalog)).toEqual(true);
        expect(serviceMatches('dashboard tiles', apicatalog)).toEqual(true);
        expect(serviceMatches('/apicatalog/api/v1/apidoc/{serviceId}', apicatalog)).toEqual(true);
    });
});
