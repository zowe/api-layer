/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { screen } from '@testing-library/react';
import '@testing-library/jest-dom';
import type { CatalogService } from '../../api/catalog';
import { renderWithQueryClient } from '../../app/test-utils';
import SwaggerView from './SwaggerView';

function jsonResponse(body: unknown): Response {
    return {
        ok: true,
        status: 200,
        statusText: '',
        headers: { get: () => 'application/json' },
        text: () => Promise.resolve(JSON.stringify(body)),
    } as unknown as Response;
}

const service: CatalogService = {
    serviceId: 'gateway',
    title: 'API Gateway',
    description: '',
    tileDescription: '',
    status: 'UP',
    secured: true,
    baseUrl: 'https://host:10010/',
    homePageUrl: '',
    basePath: '/',
    apiDoc: null,
    defaultApiVersion: 'zowe.apiml.gateway v1.0.0',
    apiDocErrorMessage: null,
    apiVersions: ['zowe.apiml.gateway v1.0.0'],
    sso: false,
    ssoAllInstances: false,
    apis: {
        'zowe.apiml.gateway v1.0.0': {
            apiId: 'zowe.apiml.gateway',
            gatewayUrl: 'gateway/api/v1',
            version: '1.0.0',
            swaggerUrl: null,
            graphqlUrl: null,
            documentationUrl: null,
            codeSnippet: [],
            defaultApi: true,
        },
    },
    instances: [],
};

describe('SwaggerView with the real Swagger UI', () => {
    it('renders the transformed document in Swagger UI', async () => {
        global.fetch = jest.fn(() =>
            Promise.resolve(
                jsonResponse({
                    openapi: '3.0.0',
                    info: { title: 'API Gateway', version: '1.0.0' },
                    servers: [{ url: 'https://bad.com/gateway/api/v1' }],
                    paths: {},
                })
            )
        ) as unknown as typeof fetch;

        renderWithQueryClient(
            <SwaggerView
                service={service}
                tiles={[]}
                apiKey="zowe.apiml.gateway v1.0.0"
                documentKey={null}
                generation={1}
            />
        );

        expect(await screen.findByText(/Servers/, {}, { timeout: 5000 })).toBeInTheDocument();
        expect(
            await screen.findByText(/http:\/\/localhost\/gateway\/api\/v1/, {}, { timeout: 5000 })
        ).toBeInTheDocument();
    });
});
