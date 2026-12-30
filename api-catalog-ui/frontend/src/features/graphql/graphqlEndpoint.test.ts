/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import type { CatalogService } from '../../api/catalog';
import { graphqlUrl } from '../catalog/catalogFilters';
import { graphqlEndpointUrl } from './graphqlEndpoint';

const LOCATION = { protocol: 'https:', host: 'gateway.example.com:10010' };

describe('GraphQL endpoint construction', () => {
    it('replaces the registered host and port with the Catalog origin', () => {
        expect(graphqlEndpointUrl('https://localhost:10040/graphqlclient/api/v3/graphql', LOCATION)).toEqual(
            'https://gateway.example.com:10010/graphqlclient/api/v3/graphql'
        );
    });

    it('keeps the registered apiml2 gateway prefix in the path', () => {
        expect(graphqlEndpointUrl('https://localhost:10010/apiml2/graphqlclient/api/v3/graphql', LOCATION)).toEqual(
            'https://gateway.example.com:10010/apiml2/graphqlclient/api/v3/graphql'
        );
    });

    it('reads a relative metadata value as a path below the origin', () => {
        expect(graphqlEndpointUrl('graphql', LOCATION)).toEqual('https://gateway.example.com:10010/graphql');
        expect(graphqlEndpointUrl('graphql/v1', LOCATION)).toEqual('https://gateway.example.com:10010/graphql/v1');
        expect(graphqlEndpointUrl('/graphqlclient/api/v3/graphql', LOCATION)).toEqual(
            'https://gateway.example.com:10010/graphqlclient/api/v3/graphql'
        );
    });

    it('drops query and fragment so no metadata secret travels in the request URL', () => {
        expect(graphqlEndpointUrl('https://localhost:10040/graphqlclient/graphql?token=abc#frag', LOCATION)).toEqual(
            'https://gateway.example.com:10010/graphqlclient/graphql'
        );
    });

    it('refuses a blank, missing or non-http value', () => {
        expect(graphqlEndpointUrl('', LOCATION)).toBeNull();
        expect(graphqlEndpointUrl('   ', LOCATION)).toBeNull();
        expect(graphqlEndpointUrl(null, LOCATION)).toBeNull();
        expect(graphqlEndpointUrl(undefined, LOCATION)).toBeNull();
        expect(graphqlEndpointUrl('ftp://localhost/graphql', LOCATION)).toBeNull();
        expect(graphqlEndpointUrl('data:text/plain,graphql', LOCATION)).toBeNull();
    });

    it('refuses a value that resolves to the origin root', () => {
        expect(graphqlEndpointUrl('https://localhost:10040', LOCATION)).toBeNull();
        expect(graphqlEndpointUrl('/', LOCATION)).toBeNull();
    });

    it('defaults to the current page origin', () => {
        expect(window.location.protocol).toMatch(/^http/);
        expect(graphqlEndpointUrl('http://localhost:4000/discoverableclient/api/v3/graphql')).toEqual(
            `${window.location.protocol}//${window.location.host}/discoverableclient/api/v3/graphql`
        );
    });

    it('resolves the graphqlUrl advertised for graphqlclient in the docker static definition', () => {
        // config/docker/api-defs/staticclient.yml:127 - the value the Catalog serves and the
        // GraphiQL page therefore posts to.
        const advertised = 'https://discoverable-client:10012/discoverableclient/api/v3/graphql';
        const resolved = graphqlEndpointUrl(advertised, LOCATION);

        expect(resolved).toEqual('https://gateway.example.com:10010/discoverableclient/api/v3/graphql');
        expect(resolved).not.toContain('/graphqlclient/');
    });
});

function serviceWithApis(apis: CatalogService['apis']): Pick<CatalogService, 'apis'> {
    return { apis };
}

/** Detection (`graphqlUrl`) and the same-origin construction as the service page composes them. */
function endpointOf(service: Pick<CatalogService, 'apis'> | null | undefined): string | null {
    if (service === null || service === undefined) {
        return null;
    }
    return graphqlEndpointUrl(graphqlUrl(service as CatalogService), LOCATION);
}

describe('GraphQL service detection from metadata', () => {
    it('detects a service that advertises a graphqlUrl on any of its APIs', () => {
        const service = serviceWithApis({
            'zowe.apiml.rest v1.0.0': {
                apiId: 'zowe.apiml.rest',
                gatewayUrl: 'api/v1',
                version: '1.0.0',
                swaggerUrl: null,
                graphqlUrl: null,
                documentationUrl: null,
                codeSnippet: [],
                defaultApi: true,
            },
            'zowe.apiml.graphql v1.0.0': {
                apiId: 'zowe.apiml.graphql',
                gatewayUrl: 'graphql/v1',
                version: '1.0.0',
                swaggerUrl: null,
                graphqlUrl: 'https://localhost:10010/apiml2/graphqlclient/api/v3/graphql',
                documentationUrl: null,
                codeSnippet: [],
                defaultApi: false,
            },
        });

        expect(endpointOf(service)).toEqual('https://gateway.example.com:10010/apiml2/graphqlclient/api/v3/graphql');
    });

    it('reports no endpoint for a service without GraphQL metadata', () => {
        const service = serviceWithApis({
            'zowe.apiml.rest v1.0.0': {
                apiId: 'zowe.apiml.rest',
                gatewayUrl: 'api/v1',
                version: '1.0.0',
                swaggerUrl: 'https://localhost:10010/gateway/v3/api-docs',
                graphqlUrl: null,
                documentationUrl: null,
                codeSnippet: [],
                defaultApi: true,
            },
        });

        expect(endpointOf(service)).toBeNull();
        expect(endpointOf(serviceWithApis({}))).toBeNull();
        expect(endpointOf(null)).toBeNull();
        expect(endpointOf(undefined)).toBeNull();
    });

    it('builds the same-origin endpoint from the graphqlclient metadata the Catalog serves', () => {
        const service = serviceWithApis({
            'zowe.apiml.discoverableclient v1.0.0': {
                apiId: 'zowe.apiml.discoverableclient',
                gatewayUrl: 'api/v3',
                version: '1.0.0',
                swaggerUrl: null,
                graphqlUrl: 'https://discoverable-client:10012/discoverableclient/api/v3/graphql',
                documentationUrl: null,
                codeSnippet: [],
                defaultApi: true,
            },
        });

        expect(endpointOf(service)).toEqual('https://gateway.example.com:10010/discoverableclient/api/v3/graphql');
    });

    it('reports no endpoint when the advertised value is not a usable URL', () => {
        expect(
            endpointOf(
                serviceWithApis({
                    default: {
                        apiId: 'zowe.apiml.graphql',
                        gatewayUrl: 'graphql',
                        version: null,
                        swaggerUrl: null,
                        graphqlUrl: '   ',
                        documentationUrl: null,
                        codeSnippet: [],
                        defaultApi: true,
                    },
                })
            )
        ).toBeNull();
    });
});
